package com.yohai.careerpathmate.sync

import androidx.room.withTransaction
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.dao.SyncDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.SyncConflictEntity
import com.yohai.careerpathmate.local.model.SyncCursorEntity
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOperation
import com.yohai.careerpathmate.local.model.SyncOutboxEntity
import com.yohai.careerpathmate.local.model.SyncOutboxStatus
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.json.JSONObject

/** The states a signed-in user can distinguish from the sync badge and status screen. */
enum class SyncOverallStatus {
    Hidden,
    NotSynced,
    Syncing,
    Synced,
    Pending,
    Failed,
    Conflict,
    NeedsReauthentication
}

data class SyncQueueItem(
    val entityType: SyncEntityType,
    val entityId: String,
    val parentId: String?,
    val label: String,
    val failureCode: String? = null
)

data class SyncConflictSummary(
    val entityType: SyncEntityType,
    val entityId: String,
    val parentId: String?,
    val label: String,
    val fieldCount: Int,
    val serverDeleted: Boolean,
    val serverRevision: Long,
    val updatedAt: Long
)

data class SyncStatusUiState(
    val overall: SyncOverallStatus = SyncOverallStatus.Hidden,
    val lastSuccessAt: Long? = null,
    val pending: List<SyncQueueItem> = emptyList(),
    val failures: List<SyncQueueItem> = emptyList(),
    val conflicts: List<SyncConflictSummary> = emptyList(),
    val reauthenticationRequired: Boolean = false,
    val lastError: String? = null
) {
    val visible: Boolean
        get() = overall != SyncOverallStatus.Hidden

    val pendingCount: Int
        get() = pending.size

    val failureCount: Int
        get() = failures.size

    val conflictCount: Int
        get() = conflicts.size
}

data class SyncConflictField(
    val key: String,
    val localValue: String,
    val cloudValue: String
)

data class SyncConflictDetail(
    val entityType: SyncEntityType,
    val entityId: String,
    val parentId: String?,
    val label: String,
    val serverRevision: Long,
    val serverDeleted: Boolean,
    val fields: List<SyncConflictField>
)

enum class SyncUserMessage {
    SyncSucceeded,
    SyncFailed,
    ReauthenticationRequired,
    NotSignedIn,
    ConflictApplied,
    ConflictNeedsReview,
    ConflictMissingChoices,
    ConflictGone,
    ConflictInvalid,
    RestoredAsNew,
    RestoreUnavailable,
    Discarded
}

enum class ConflictResolutionResult {
    Applied,
    NeedsReview,
    EditVsDelete,
    MissingChoices,
    Gone,
    Invalid,
    RestoredAsNew,
    RestoreUnavailable,
    Discarded
}

interface SyncStatusRepository {
    fun observeStatus(): Flow<SyncStatusUiState>

    fun observeConflict(
        entityType: SyncEntityType,
        entityId: String
    ): Flow<SyncConflictDetail?>

    suspend fun syncNow(): SyncUserMessage

    suspend fun resolveConflict(
        entityType: SyncEntityType,
        entityId: String,
        expectedRevision: Long,
        choices: Map<String, SyncConflictChoice>
    ): ConflictResolutionResult

    suspend fun discardConflict(
        entityType: SyncEntityType,
        entityId: String
    ): ConflictResolutionResult

    suspend fun restoreAsNew(
        entityType: SyncEntityType,
        entityId: String
    ): ConflictResolutionResult
}

@Singleton
class RoomSyncStatusRepository @Inject constructor(
    private val database: MainDatabase,
    private val syncDao: SyncDao,
    private val jobsDao: JobsDao,
    private val stepsDao: StepsDao,
    private val workspaceManager: WorkspaceManager,
    private val engine: OfflineSyncEngine,
    private val trigger: SyncMutationTrigger,
    private val clock: SyncClock,
    private val ids: SyncIdGenerator
) : SyncStatusRepository {

    private val syncing = MutableStateFlow(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeStatus(): Flow<SyncStatusUiState> =
        workspaceManager.active.flatMapLatest { token ->
            val workspace = token.workspace
            if (workspace.isGuest) {
                flowOf(SyncStatusUiState())
            } else {
                combine(
                    syncDao.observeCursor(workspace.id),
                    syncDao.observeOutbox(workspace.id),
                    syncDao.observeConflicts(workspace.id),
                    syncing
                ) { cursor, outbox, conflicts, isSyncing ->
                    state(cursor, outbox, conflicts, isSyncing)
                }
            }
        }

    override fun observeConflict(
        entityType: SyncEntityType,
        entityId: String
    ): Flow<SyncConflictDetail?> {
        val workspace = workspaceManager.current().workspace
        if (workspace.isGuest) return flowOf(null)
        return syncDao.observeConflict(workspace.id, entityType, entityId)
            .map { conflict -> conflict?.let { detail(it) } }
    }

    override suspend fun syncNow(): SyncUserMessage {
        if (workspaceManager.current().workspace.isGuest) {
            return SyncUserMessage.NotSignedIn
        }
        syncing.value = true
        return try {
            when (val result = engine.syncActiveAccount()) {
                is SyncRunResult.Success -> SyncUserMessage.SyncSucceeded
                SyncRunResult.NoAccount -> SyncUserMessage.NotSignedIn
                is SyncRunResult.NeedsReauthentication -> {
                    SyncUserMessage.ReauthenticationRequired
                }

                is SyncRunResult.RetryableFailure -> SyncUserMessage.SyncFailed
            }
        } catch (_: Exception) {
            SyncUserMessage.SyncFailed
        } finally {
            syncing.value = false
        }
    }

    override suspend fun resolveConflict(
        entityType: SyncEntityType,
        entityId: String,
        expectedRevision: Long,
        choices: Map<String, SyncConflictChoice>
    ): ConflictResolutionResult {
        val token = workspaceManager.current()
        val workspace = token.workspace
        if (workspace.isGuest) return ConflictResolutionResult.Gone
        val conflict = syncDao.getConflict(workspace.id, entityType, entityId)
            ?: return ConflictResolutionResult.Gone
        if (conflict.serverDeleted) return ConflictResolutionResult.EditVsDelete

        val record = syncDao.getRecord(workspace.id, entityType, entityId)
        if (record == null || record.deleted) {
            syncDao.updateConflictServerSnapshot(
                workspace.id,
                entityType,
                entityId,
                serverPayload = null,
                serverRevision = maxOf(
                    conflict.serverRevision,
                    record?.serverRevision ?: 0
                ),
                serverDeleted = true,
                updatedAt = clock.now()
            )
            return ConflictResolutionResult.NeedsReview
        }

        val latestRevision = record.serverRevision
        if (conflict.serverRevision != expectedRevision || latestRevision != expectedRevision) {
            syncDao.updateConflictServerSnapshot(
                workspace.id,
                entityType,
                entityId,
                serverPayload = record.payload,
                serverRevision = latestRevision,
                serverDeleted = false,
                updatedAt = clock.now()
            )
            return ConflictResolutionResult.NeedsReview
        }

        val conflictFields = SyncPayloadMerger.conflictingFields(
            entityType,
            conflict.basePayload,
            conflict.localPayload,
            conflict.serverPayload
        )
        if (conflictFields.any { choices[it] == null }) {
            return ConflictResolutionResult.MissingChoices
        }

        val resolvedPayload = SyncPayloadMerger.applyChoices(
            entityType,
            conflict.basePayload,
            conflict.localPayload,
            conflict.serverPayload,
            choices
        ) ?: return ConflictResolutionResult.Invalid
        val entity = when (entityType) {
            SyncEntityType.Job -> SyncPayloadCodec.decodeJob(resolvedPayload, workspace.id)
            SyncEntityType.Step -> SyncPayloadCodec.decodeStep(resolvedPayload, workspace.id)
        } ?: return ConflictResolutionResult.Invalid

        database.withTransaction {
            when (entity) {
                is JobEntity -> jobsDao.upsert(entity)
                is JobStepEntity -> stepsDao.upsert(entity)
            }
            syncDao.deleteConflict(workspace.id, entityType, entityId)
            syncDao.deleteOutboxForEntity(workspace.id, entityType, entityId)
            syncDao.upsertOutbox(
                SyncOutboxEntity(
                    mutationId = ids.newId(),
                    workspaceId = workspace.id,
                    entityType = entityType,
                    entityId = entityId,
                    parentId = conflict.parentId,
                    operation = SyncOperation.Update,
                    payload = resolvedPayload,
                    baseRevision = latestRevision,
                    createdAt = clock.now()
                )
            )
        }
        trigger.onLocalMutation(workspace.id)
        return ConflictResolutionResult.Applied
    }

    override suspend fun discardConflict(
        entityType: SyncEntityType,
        entityId: String
    ): ConflictResolutionResult {
        val workspace = workspaceManager.current().workspace
        if (workspace.isGuest) return ConflictResolutionResult.Gone
        val conflict = syncDao.getConflict(workspace.id, entityType, entityId)
            ?: return ConflictResolutionResult.Gone
        if (!conflict.serverDeleted) return ConflictResolutionResult.Invalid
        database.withTransaction {
            syncDao.deleteConflict(workspace.id, entityType, entityId)
            syncDao.deleteOutboxForEntity(workspace.id, entityType, entityId)
        }
        return ConflictResolutionResult.Discarded
    }

    override suspend fun restoreAsNew(
        entityType: SyncEntityType,
        entityId: String
    ): ConflictResolutionResult {
        val workspace = workspaceManager.current().workspace
        if (workspace.isGuest) return ConflictResolutionResult.Gone
        val conflict = syncDao.getConflict(workspace.id, entityType, entityId)
            ?: return ConflictResolutionResult.Gone
        if (!conflict.serverDeleted) return ConflictResolutionResult.Invalid

        val newId = ids.newId()
        val newPayload: String
        val newEntity: Any
        when (entityType) {
            SyncEntityType.Job -> {
                val job = SyncPayloadCodec.decodeJob(conflict.localPayload, workspace.id)
                    ?: return ConflictResolutionResult.RestoreUnavailable
                val restored = job.copy(id = newId)
                newEntity = restored
                newPayload = SyncPayloadCodec.encodeJob(restored)
            }

            SyncEntityType.Step -> {
                val step = SyncPayloadCodec.decodeStep(conflict.localPayload, workspace.id)
                    ?: return ConflictResolutionResult.RestoreUnavailable
                val parent = syncDao.findJob(workspace.id, step.jobId)
                    ?: return ConflictResolutionResult.RestoreUnavailable
                val parentTombstone = syncDao.getTombstone(
                    workspace.id,
                    SyncEntityType.Job,
                    parent.id
                )
                if (parentTombstone != null) {
                    return ConflictResolutionResult.RestoreUnavailable
                }
                val restored = step.copy(id = newId)
                newEntity = restored
                newPayload = SyncPayloadCodec.encodeStep(restored)
            }
        }

        database.withTransaction {
            when (newEntity) {
                is JobEntity -> jobsDao.upsert(newEntity)
                is JobStepEntity -> stepsDao.upsert(newEntity)
            }
            syncDao.deleteConflict(workspace.id, entityType, entityId)
            syncDao.upsertOutbox(
                SyncOutboxEntity(
                    mutationId = ids.newId(),
                    workspaceId = workspace.id,
                    entityType = entityType,
                    entityId = newId,
                    parentId = if (newEntity is JobStepEntity) newEntity.jobId else null,
                    operation = SyncOperation.Create,
                    payload = newPayload,
                    baseRevision = null,
                    createdAt = clock.now()
                )
            )
        }
        trigger.onLocalMutation(workspace.id)
        return ConflictResolutionResult.RestoredAsNew
    }

    private fun state(
        cursor: SyncCursorEntity?,
        outbox: List<SyncOutboxEntity>,
        conflicts: List<SyncConflictEntity>,
        isSyncing: Boolean
    ): SyncStatusUiState {
        val pending = outbox.filter { it.status == SyncOutboxStatus.Pending }
        val failures = outbox.filter { it.status == SyncOutboxStatus.Failed }
        val summaries = conflicts.map(::summary)
        val reauth = cursor?.needsReauthentication == true
        val overall = when {
            reauth -> SyncOverallStatus.NeedsReauthentication
            isSyncing -> SyncOverallStatus.Syncing
            summaries.isNotEmpty() -> SyncOverallStatus.Conflict
            failures.isNotEmpty() -> SyncOverallStatus.Failed
            pending.isNotEmpty() -> SyncOverallStatus.Pending
            cursor?.lastSuccessAt != null -> SyncOverallStatus.Synced
            else -> SyncOverallStatus.NotSynced
        }
        return SyncStatusUiState(
            overall = overall,
            lastSuccessAt = cursor?.lastSuccessAt,
            pending = pending.map(::queueItem),
            failures = failures.map(::queueItem),
            conflicts = summaries,
            reauthenticationRequired = reauth,
            lastError = cursor?.lastError
        )
    }

    private fun queueItem(item: SyncOutboxEntity) = SyncQueueItem(
        entityType = item.entityType,
        entityId = item.entityId,
        parentId = item.parentId,
        label = label(item.entityType, item.payload) ?: item.entityId,
        failureCode = item.lastError
    )

    private fun summary(conflict: SyncConflictEntity): SyncConflictSummary {
        val fields = if (conflict.serverDeleted) {
            emptyList()
        } else {
            SyncPayloadMerger.conflictingFields(
                conflict.entityType,
                conflict.basePayload,
                conflict.localPayload,
                conflict.serverPayload
            )
        }
        return SyncConflictSummary(
            entityType = conflict.entityType,
            entityId = conflict.entityId,
            parentId = conflict.parentId,
            label = label(conflict.entityType, conflict.localPayload) ?: conflict.entityId,
            fieldCount = fields.size,
            serverDeleted = conflict.serverDeleted,
            serverRevision = conflict.serverRevision,
            updatedAt = conflict.updatedAt
        )
    }

    private fun detail(conflict: SyncConflictEntity): SyncConflictDetail {
        val fields = if (conflict.serverDeleted) {
            emptyList()
        } else {
            SyncPayloadMerger.conflictingFields(
                conflict.entityType,
                conflict.basePayload,
                conflict.localPayload,
                conflict.serverPayload
            ).map { field ->
                SyncConflictField(
                    key = field,
                    localValue = SyncPayloadMerger.value(conflict.localPayload, field),
                    cloudValue = SyncPayloadMerger.value(conflict.serverPayload, field)
                )
            }
        }
        return SyncConflictDetail(
            entityType = conflict.entityType,
            entityId = conflict.entityId,
            parentId = conflict.parentId,
            label = label(conflict.entityType, conflict.localPayload) ?: conflict.entityId,
            serverRevision = conflict.serverRevision,
            serverDeleted = conflict.serverDeleted,
            fields = fields
        )
    }

    private fun label(entityType: SyncEntityType, payload: String?): String? {
        if (payload.isNullOrBlank()) return null
        val json = runCatching { JSONObject(payload) }.getOrNull() ?: return null
        return when (entityType) {
            SyncEntityType.Job -> json.optString("company_name").takeIf { it.isNotBlank() }
            SyncEntityType.Step -> json.optString("name").takeIf { it.isNotBlank() }
        }
    }
}
