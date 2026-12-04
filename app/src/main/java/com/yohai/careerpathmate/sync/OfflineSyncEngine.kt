package com.yohai.careerpathmate.sync

import androidx.room.withTransaction
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.dao.SyncDao
import com.yohai.careerpathmate.local.model.SyncConflictEntity
import com.yohai.careerpathmate.local.model.SyncCursorEntity
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOperation
import com.yohai.careerpathmate.local.model.SyncOutboxEntity
import com.yohai.careerpathmate.local.model.SyncOutboxStatus
import com.yohai.careerpathmate.local.model.SyncRecordEntity
import com.yohai.careerpathmate.local.model.SyncTombstoneEntity
import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * Pushes the durable outbox and applies server-ordered change pages for the active account.
 *
 * Work is serialized per workspace in-process (WorkManager also uses one unique work name
 * per account). A page and its cursor advance commit in one Room transaction, and local
 * pending edits are never overwritten by a pull.
 */
class OfflineSyncEngine @Inject constructor(
    private val database: MainDatabase,
    private val jobsDao: JobsDao,
    private val stepsDao: StepsDao,
    private val syncDao: SyncDao,
    private val workspaceManager: WorkspaceManager,
    private val remote: SyncRemote,
    private val sessionProvider: SyncSessionProvider,
    private val clock: SyncClock,
    private val ids: SyncIdGenerator
) {
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val conflictRetries = ConcurrentHashMap<String, Int>()

    suspend fun syncActiveAccount(): SyncRunResult {
        val token = workspaceManager.current()
        val workspace = token.workspace
        if (workspace.isGuest) return SyncRunResult.NoAccount
        val accountId = workspace.accountId
            ?: return SyncRunResult.NeedsReauthentication("Not an account workspace")

        val lock = locks.getOrPut(workspace.id) { Mutex() }
        return lock.withLock {
            if (!workspaceManager.isActive(token)) {
                return@withLock SyncRunResult.NoAccount
            }
            syncLocked(workspace, accountId)
        }
    }

    private suspend fun syncLocked(
        workspace: Workspace,
        expectedAccountId: String
    ): SyncRunResult {
        val session = try {
            sessionProvider.session()
        } catch (error: SyncAuthExpiredException) {
            markNeedsReauthentication(workspace.id, error.message)
            return SyncRunResult.NeedsReauthentication(error.message)
        } catch (error: Exception) {
            return SyncRunResult.RetryableFailure(error)
        }

        if (session.accountId != expectedAccountId || session.accessToken.isBlank()) {
            val message = "The active account does not match the verified session"
            markNeedsReauthentication(workspace.id, message)
            return SyncRunResult.NeedsReauthentication(message)
        }

        var pushed = 0
        var failed = 0
        for (index in 0 until MAX_OPERATIONS_PER_RUN) {
            val pending = syncDao.getOutbox(workspace.id, SyncOutboxStatus.Pending)
            if (pending.isEmpty()) break
            val operation = order(pending).first()
            val outcome = try {
                pushOperation(workspace, session, operation)
            } catch (error: SyncAuthExpiredException) {
                markNeedsReauthentication(workspace.id, error.message)
                return SyncRunResult.NeedsReauthentication(error.message)
            } catch (error: Exception) {
                return SyncRunResult.RetryableFailure(error)
            }
            when (outcome) {
                PushOutcome.Advanced -> pushed += 1
                is PushOutcome.Failed -> failed += 1
                is PushOutcome.Retry -> return SyncRunResult.RetryableFailure(outcome.cause)
                is PushOutcome.Authentication -> {
                    markNeedsReauthentication(workspace.id, outcome.message)
                    return SyncRunResult.NeedsReauthentication(outcome.message)
                }
            }
        }

        val pulled = try {
            pullPages(workspace.id, session, sinceSeq = null)
        } catch (error: SyncAuthExpiredException) {
            markNeedsReauthentication(workspace.id, error.message)
            return SyncRunResult.NeedsReauthentication(error.message)
        } catch (error: SyncTransientException) {
            return SyncRunResult.RetryableFailure(error)
        } catch (error: Exception) {
            return SyncRunResult.RetryableFailure(error)
        }

        val now = clock.now()
        val cursor = cursor(workspace.id)
        syncDao.upsertCursor(
            cursor.copy(
                bootstrapCompleted = true,
                needsReauthentication = false,
                lastError = null,
                lastSuccessAt = now,
                updatedAt = now
            )
        )
        return SyncRunResult.Success(pushed = pushed, pulled = pulled, failed = failed)
    }

    private suspend fun pushOperation(
        workspace: Workspace,
        session: SyncSession,
        queued: SyncOutboxEntity
    ): PushOutcome {
        val workspaceId = workspace.id
        val record = syncDao.getRecord(workspaceId, queued.entityType, queued.entityId)
        val tombstone = syncDao.getTombstone(
            workspaceId,
            queued.entityType,
            queued.entityId
        )

        if (tombstone != null && queued.operation != SyncOperation.Delete) {
            // Deletion wins even if a stale local edit is still queued.
            syncDao.deleteOutboxForEntity(
                workspaceId,
                queued.entityType,
                queued.entityId
            )
            return PushOutcome.Advanced
        }

        // Re-read and claim in one transaction. Once attempts > 0 a concurrent local edit
        // creates a new operation instead of mutating the snapshot already being uploaded.
        val operation = database.withTransaction {
            val current = syncDao.getOutbox(queued.mutationId)
            if (current != null) syncDao.markAttemptStarted(current.mutationId)
            current
        } ?: return PushOutcome.Advanced

        if (operation.operation != SyncOperation.Delete &&
            operation.entityType == SyncEntityType.Step &&
            SyncPayloadCodec.stepDateOrNull(operation.payload) == null
        ) {
            markFailed(operation, "invalid_step_date")
            return PushOutcome.Failed("invalid_step_date")
        }

        val baseRevision = resolveBaseRevision(operation, record)
        if (operation.operation != SyncOperation.Create && baseRevision == null) {
            if (record?.deleted == true) {
                applyServerDeletion(
                    workspaceId,
                    operation.entityType,
                    operation.entityId,
                    record.serverRevision
                )
                syncDao.deleteOutboxForEntity(
                    workspaceId,
                    operation.entityType,
                    operation.entityId
                )
                return PushOutcome.Advanced
            }

            if (operation.operation == SyncOperation.Delete) {
                // A delete of a record that never reached the server is a local cleanup.
                syncDao.deleteOutbox(operation.mutationId)
                return PushOutcome.Advanced
            }

            val pendingCreate = syncDao.findOutbox(
                workspaceId,
                operation.entityType,
                operation.entityId,
                SyncOperation.Create
            )
            val code = if (pendingCreate != null) "dependency_not_applied" else "missing_base_revision"
            markFailed(operation, code)
            return PushOutcome.Failed(code)
        }

        val mutation = SyncMutation(
            mutationId = operation.mutationId,
            entityType = operation.entityType,
            entityId = operation.entityId,
            parentId = operation.parentId,
            operation = operation.operation,
            payload = if (operation.operation == SyncOperation.Delete) null else operation.payload,
            baseRevision = baseRevision
        )

        return try {
            val result = remote.push(session, mutation)
            applyPushSuccess(workspaceId, operation, result)
            conflictRetries.remove(operation.mutationId)
            PushOutcome.Advanced
        } catch (error: SyncAuthExpiredException) {
            PushOutcome.Authentication(error.message)
        } catch (error: SyncTransientException) {
            PushOutcome.Retry(error)
        } catch (error: SyncConflictException) {
            handleConflict(workspace, session, operation, error, record)
        } catch (_: SyncRecordExistsException) {
            handleAlreadyExists(workspace, session, operation)
        } catch (error: SyncPermanentException) {
            when (error.code) {
                "record_deleted", "parent_deleted", "record_not_found" -> {
                    refresh(workspace.id, session)
                    val deleted = syncDao.getTombstone(
                        workspaceId,
                        operation.entityType,
                        operation.entityId
                    ) != null || syncDao.getRecord(
                        workspaceId,
                        operation.entityType,
                        operation.entityId
                    )?.deleted == true
                    if (deleted || error.code == "record_not_found") {
                        if (error.code == "record_not_found" &&
                            operation.operation == SyncOperation.Delete
                        ) {
                            syncDao.deleteOutbox(operation.mutationId)
                            PushOutcome.Advanced
                        } else {
                            val latest = syncDao.getRecord(
                                workspaceId,
                                operation.entityType,
                                operation.entityId
                            )
                            if (operation.operation == SyncOperation.Delete) {
                                applyServerDeletion(
                                    workspaceId,
                                    operation.entityType,
                                    operation.entityId,
                                    latest?.serverRevision ?: 0
                                )
                            } else {
                                // The record was deleted remotely while this edit was
                                // queued. Deletion wins, but keep the draft for a review.
                                syncDao.deleteOutboxForEntity(
                                    workspaceId,
                                    operation.entityType,
                                    operation.entityId
                                )
                                applyServerDeletion(
                                    workspaceId,
                                    operation.entityType,
                                    operation.entityId,
                                    latest?.serverRevision ?: 0
                                )
                                retainConflict(
                                    workspaceId = workspaceId,
                                    operation = operation,
                                    baseRecord = record,
                                    latest = latest,
                                    error = SyncConflictException(
                                        latest?.serverRevision ?: 0
                                    ),
                                    forceServerDeleted = true
                                )
                            }
                            PushOutcome.Advanced
                        }
                    } else {
                        markFailed(operation, error.code)
                        PushOutcome.Failed(error.code)
                    }
                }

                else -> {
                    markFailed(operation, error.code)
                    PushOutcome.Failed(error.code)
                }
            }
        } catch (error: Exception) {
            PushOutcome.Retry(error)
        }
    }

    private suspend fun resolveBaseRevision(
        operation: SyncOutboxEntity,
        record: SyncRecordEntity?
    ): Long? {
        if (operation.operation == SyncOperation.Create) return null
        operation.baseRevision?.let { return it }
        return record?.takeUnless { it.deleted }?.serverRevision
    }

    private suspend fun handleConflict(
        workspace: Workspace,
        session: SyncSession,
        operation: SyncOutboxEntity,
        error: SyncConflictException,
        baseRecord: SyncRecordEntity?
    ): PushOutcome {
        val retries = conflictRetries.getOrDefault(operation.mutationId, 0)
        if (retries >= MAX_CONFLICT_RETRIES) {
            // Repeated server races are still reviewable rather than an endless retry.
            refresh(workspace.id, session)
            val latest = syncDao.getRecord(
                workspace.id,
                operation.entityType,
                operation.entityId
            )
            retainConflict(workspace.id, operation, baseRecord, latest, error)
            return PushOutcome.Advanced
        }
        conflictRetries[operation.mutationId] = retries + 1

        refresh(workspace.id, session)
        val current = syncDao.getRecord(
            workspace.id,
            operation.entityType,
            operation.entityId
        )
        if (current == null || current.deleted) {
            val revision = maxOf(
                current?.serverRevision ?: 0,
                error.currentRevision ?: 0
            )
            // Deletion remains effective, but the local draft is retained so the user can
            // deliberately discard it or restore it as a new record.
            syncDao.deleteOutboxForEntity(
                workspace.id,
                operation.entityType,
                operation.entityId
            )
            applyServerDeletion(
                workspace.id,
                operation.entityType,
                operation.entityId,
                revision
            )
            retainConflict(
                workspaceId = workspace.id,
                operation = operation,
                baseRecord = baseRecord,
                latest = current,
                error = error,
                forceServerDeleted = true
            )
            return PushOutcome.Advanced
        }

        val conflictFields = SyncPayloadMerger.conflictingFields(
            operation.entityType,
            baseRecord?.payload,
            operation.payload,
            current.payload
        )
        if (conflictFields.isEmpty()) {
            val merged = SyncPayloadMerger.merge(
                operation.entityType,
                baseRecord?.payload,
                operation.payload,
                current.payload
            )
            val mergedEntity = when (operation.entityType) {
                SyncEntityType.Job -> SyncPayloadCodec.decodeJob(merged, workspace.id)
                SyncEntityType.Step -> SyncPayloadCodec.decodeStep(merged, workspace.id)
            }
            if (mergedEntity != null) {
                database.withTransaction {
                    when (mergedEntity) {
                        is com.yohai.careerpathmate.local.model.JobEntity ->
                            jobsDao.upsert(mergedEntity)

                        is com.yohai.careerpathmate.local.model.JobStepEntity ->
                            stepsDao.upsert(mergedEntity)
                    }
                    // Same mutation id, new base: the earlier request failed, so the server
                    // ledger has not stored a result for it.
                    syncDao.updateOutboxPayload(
                        operation.mutationId,
                        merged,
                        current.serverRevision
                    )
                }
                return PushOutcome.Advanced
            }
        }

        retainConflict(workspace.id, operation, baseRecord, current, error)
        return PushOutcome.Advanced
    }

    private suspend fun retainConflict(
        workspaceId: String,
        operation: SyncOutboxEntity,
        baseRecord: SyncRecordEntity?,
        latest: SyncRecordEntity?,
        error: SyncConflictException,
        forceServerDeleted: Boolean = false
    ) {
        val now = clock.now()
        val serverDeleted = forceServerDeleted || latest == null || latest.deleted
        val existing = syncDao.getConflict(
            workspaceId,
            operation.entityType,
            operation.entityId
        )
        syncDao.upsertConflict(
            SyncConflictEntity(
                workspaceId = workspaceId,
                entityType = operation.entityType,
                entityId = operation.entityId,
                parentId = operation.parentId,
                localPayload = operation.payload,
                serverPayload = if (serverDeleted) null else latest?.payload,
                basePayload = baseRecord?.payload ?: existing?.basePayload,
                serverRevision = maxOf(
                    latest?.serverRevision ?: 0,
                    error.currentRevision ?: 0,
                    existing?.serverRevision ?: 0
                ),
                serverDeleted = serverDeleted,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now
            )
        )
        // Conflicts are surfaced by the status screen, not retried as a pending mutation.
        syncDao.deleteOutboxForEntity(workspaceId, operation.entityType, operation.entityId)
    }

    private suspend fun handleAlreadyExists(
        workspace: Workspace,
        session: SyncSession,
        operation: SyncOutboxEntity
    ): PushOutcome {
        refresh(workspace.id, session)
        val record = syncDao.getRecord(
            workspace.id,
            operation.entityType,
            operation.entityId
        )
        if (record == null || record.deleted) {
            markFailed(operation, "record_already_exists")
            return PushOutcome.Failed("record_already_exists")
        }

        // A previous create may have committed but its response was lost. Keep the local
        // snapshot and turn this mutation into an update against the discovered revision.
        syncDao.replaceOutboxMutation(
            sequence = operation.sequence,
            mutationId = ids.newId(),
            operation = SyncOperation.Update,
            baseRevision = record.serverRevision
        )
        return PushOutcome.Advanced
    }

    private suspend fun applyPushSuccess(
        workspaceId: String,
        operation: SyncOutboxEntity,
        result: SyncPushResult
    ) {
        database.withTransaction {
            val now = clock.now()
            if (operation.operation == SyncOperation.Delete || result.deleted) {
                applyServerDeletion(
                    workspaceId,
                    operation.entityType,
                    operation.entityId,
                    result.revision
                )
                result.deletedSteps.forEach { step ->
                    syncDao.upsertRecord(
                        SyncRecordEntity(
                            workspaceId = workspaceId,
                            entityType = SyncEntityType.Step,
                            entityId = step.id,
                            serverRevision = step.revision,
                            deleted = true,
                            payload = null,
                            updatedAt = now
                        )
                    )
                    syncDao.upsertTombstone(
                        SyncTombstoneEntity(
                            workspaceId = workspaceId,
                            entityType = SyncEntityType.Step,
                            entityId = step.id,
                            revision = step.revision,
                            deletedAt = now
                        )
                    )
                    syncDao.deleteStep(workspaceId, step.id)
                    syncDao.deleteOutboxForEntity(
                        workspaceId,
                        SyncEntityType.Step,
                        step.id
                    )
                }
            } else {
                syncDao.upsertRecord(
                    SyncRecordEntity(
                        workspaceId = workspaceId,
                        entityType = operation.entityType,
                        entityId = operation.entityId,
                        serverRevision = result.revision,
                        deleted = false,
                        payload = operation.payload,
                        updatedAt = now
                    )
                )
            }
            syncDao.deleteOutbox(operation.mutationId)
        }
    }

    private suspend fun applyServerDeletion(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String,
        revision: Long
    ) {
        val now = clock.now()
        syncDao.upsertTombstone(
            SyncTombstoneEntity(
                workspaceId = workspaceId,
                entityType = entityType,
                entityId = entityId,
                revision = revision,
                deletedAt = now
            )
        )
        syncDao.upsertRecord(
            SyncRecordEntity(
                workspaceId = workspaceId,
                entityType = entityType,
                entityId = entityId,
                serverRevision = revision,
                deleted = true,
                payload = null,
                updatedAt = now
            )
        )

        if (entityType == SyncEntityType.Job) {
            val childSteps = syncDao.getStepsForJob(workspaceId, entityId)
            childSteps.forEach { step ->
                val existing = syncDao.getTombstone(
                    workspaceId,
                    SyncEntityType.Step,
                    step.id
                )
                val stepRecord = syncDao.getRecord(
                    workspaceId,
                    SyncEntityType.Step,
                    step.id
                )
                syncDao.upsertTombstone(
                    SyncTombstoneEntity(
                        workspaceId = workspaceId,
                        entityType = SyncEntityType.Step,
                        entityId = step.id,
                        revision = maxOf(
                            existing?.revision ?: 0,
                            stepRecord?.serverRevision ?: 0,
                            revision
                        ),
                        deletedAt = now
                    )
                )
            }
            syncDao.deleteOutboxForParent(workspaceId, SyncEntityType.Step, entityId)
            jobsDao.deleteById(workspaceId, entityId)
        } else {
            syncDao.deleteStep(workspaceId, entityId)
        }
        syncDao.deleteOutboxForEntity(workspaceId, entityType, entityId)
    }

    private suspend fun markFailed(operation: SyncOutboxEntity, error: String) {
        syncDao.markOutboxFailed(operation.mutationId, error)
        conflictRetries.remove(operation.mutationId)
    }

    private suspend fun pullPages(
        workspaceId: String,
        session: SyncSession,
        sinceSeq: Long?
    ): Int {
        var cursor = sinceSeq ?: cursor(workspaceId).cursor
        var applied = 0
        var pages = 0
        while (pages++ < MAX_PULL_PAGES) {
            val page = remote.pull(session, cursor, PAGE_SIZE)
            val nextCursor = page.lastOrNull()?.seq ?: cursor
            if (page.isNotEmpty() && nextCursor <= cursor) {
                throw SyncTransientException("Server returned a non-advancing cursor")
            }

            database.withTransaction {
                page.sortedBy { it.seq }.forEach { change ->
                    applyChangeLocked(workspaceId, change)
                }
                val existing = syncDao.getCursor(workspaceId)
                    ?: SyncCursorEntity(workspaceId = workspaceId, updatedAt = clock.now())
                syncDao.upsertCursor(
                    existing.copy(
                        cursor = nextCursor,
                        bootstrapCompleted = existing.bootstrapCompleted || page.isEmpty(),
                        needsReauthentication = false,
                        lastError = null,
                        updatedAt = clock.now()
                    )
                )
            }
            applied += page.size
            cursor = nextCursor
            if (page.isEmpty()) return applied
        }
        throw SyncTransientException("Too many pull pages in one sync run")
    }

    private suspend fun applyChangeLocked(workspaceId: String, change: SyncChange) {
        val now = clock.now()
        val tombstone = syncDao.getTombstone(
            workspaceId,
            change.entityType,
            change.recordId
        )

        if (change.deleted) {
            val revision = maxOf(tombstone?.revision ?: 0, change.revision)
            val conflict = syncDao.getConflict(
                workspaceId,
                change.entityType,
                change.recordId
            )
            if (conflict != null) {
                syncDao.updateConflictServerSnapshot(
                    workspaceId = workspaceId,
                    entityType = change.entityType,
                    entityId = change.recordId,
                    serverPayload = null,
                    serverRevision = revision,
                    serverDeleted = true,
                    updatedAt = now
                )
            }
            applyServerDeletion(
                workspaceId,
                change.entityType,
                change.recordId,
                revision
            )
            return
        }

        val conflict = syncDao.getConflict(
            workspaceId,
            change.entityType,
            change.recordId
        )
        if (conflict != null) {
            // A newer cloud snapshot may require a fresh review. Keep the local draft.
            syncDao.updateConflictServerSnapshot(
                workspaceId = workspaceId,
                entityType = change.entityType,
                entityId = change.recordId,
                serverPayload = change.payload,
                serverRevision = change.revision,
                serverDeleted = false,
                updatedAt = now
            )
        }

        if (tombstone != null) {
            // Deletion wins over a stale live change. Keep the server snapshot for diagnosis,
            // but never let it resurrect a local or server-deleted row.
            syncDao.upsertRecord(
                SyncRecordEntity(
                    workspaceId = workspaceId,
                    entityType = change.entityType,
                    entityId = change.recordId,
                    serverRevision = maxOf(tombstone.revision, change.revision),
                    deleted = false,
                    payload = change.payload,
                    updatedAt = now
                )
            )
            return
        }

        val hasLocalWork = conflict != null || syncDao.countForEntity(
            workspaceId,
            change.entityType,
            change.recordId
        ) > 0

        when (change.entityType) {
            SyncEntityType.Job -> {
                val job = SyncPayloadCodec.decodeJob(change.payload, workspaceId) ?: return
                if (!hasLocalWork) jobsDao.upsert(job)
            }

            SyncEntityType.Step -> {
                val step = SyncPayloadCodec.decodeStep(change.payload, workspaceId) ?: return
                val parent = syncDao.findJob(workspaceId, step.jobId)
                val parentTombstone = syncDao.getTombstone(
                    workspaceId,
                    SyncEntityType.Job,
                    step.jobId
                )
                if (parent == null || parentTombstone != null) {
                    // A child can never be applied under a missing or deleted parent.
                    if (!hasLocalWork) syncDao.deleteStep(workspaceId, step.id)
                } else if (!hasLocalWork) {
                    stepsDao.upsert(step)
                }
            }
        }

        syncDao.upsertRecord(
            SyncRecordEntity(
                workspaceId = workspaceId,
                entityType = change.entityType,
                entityId = change.recordId,
                serverRevision = change.revision,
                deleted = false,
                payload = change.payload,
                updatedAt = now
            )
        )
    }

    private suspend fun refresh(workspaceId: String, session: SyncSession) {
        try {
            pullPages(workspaceId, session, sinceSeq = 0)
        } catch (error: SyncAuthExpiredException) {
            throw error
        } catch (error: SyncTransientException) {
            throw error
        }
    }

    private suspend fun cursor(workspaceId: String): SyncCursorEntity =
        syncDao.getCursor(workspaceId)
            ?: SyncCursorEntity(workspaceId = workspaceId, updatedAt = clock.now())

    private suspend fun markNeedsReauthentication(workspaceId: String, message: String?) {
        val current = cursor(workspaceId)
        syncDao.upsertCursor(
            current.copy(
                needsReauthentication = true,
                lastError = message,
                updatedAt = clock.now()
            )
        )
        Timber.w("Sync paused until the account is reauthenticated")
    }

    private fun order(operations: List<SyncOutboxEntity>): List<SyncOutboxEntity> =
        operations.sortedWith(
            compareBy(
                { operationPhase(it.operation) },
                { entityPhase(it) },
                { it.sequence }
            )
        )

    private fun operationPhase(operation: SyncOperation): Int = when (operation) {
        SyncOperation.Create -> 0
        SyncOperation.Update -> 1
        SyncOperation.Delete -> 2
    }

    private fun entityPhase(operation: SyncOutboxEntity): Int = when {
        operation.operation == SyncOperation.Delete &&
            operation.entityType == SyncEntityType.Step -> 0

        operation.entityType == SyncEntityType.Job -> 0
        else -> 1
    }

    private sealed interface PushOutcome {
        data object Advanced : PushOutcome
        data class Failed(val code: String) : PushOutcome
        data class Retry(val cause: Throwable) : PushOutcome
        data class Authentication(val message: String?) : PushOutcome
    }

    private companion object {
        const val PAGE_SIZE = 500
        const val MAX_PULL_PAGES = 10_000
        const val MAX_OPERATIONS_PER_RUN = 10_000
        const val MAX_CONFLICT_RETRIES = 2
    }
}
