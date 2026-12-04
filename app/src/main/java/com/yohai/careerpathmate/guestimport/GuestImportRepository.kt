package com.yohai.careerpathmate.guestimport

import androidx.room.withTransaction
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.dao.GuestImportDao
import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.SyncDao
import com.yohai.careerpathmate.local.model.GuestImportItemEntity
import com.yohai.careerpathmate.local.model.GuestImportItemStatus
import com.yohai.careerpathmate.local.model.GuestImportSessionEntity
import com.yohai.careerpathmate.local.model.GuestImportStatus
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOutboxStatus
import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.sync.OfflineSyncScheduler
import com.yohai.careerpathmate.sync.SyncClock
import com.yohai.careerpathmate.sync.SyncIdGenerator
import com.yohai.careerpathmate.sync.SyncPayloadCodec
import com.yohai.careerpathmate.sync.TrackerWriter
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * Copies an explicitly confirmed guest snapshot into the active account.
 *
 * Guest rows are only read. Every snapshot item receives a stable target id before any
 * account write, so a guest UUID can never overwrite an existing account record. Complete
 * job/step groups are written through [TrackerWriter.importJobGroup] and therefore use the
 * normal durable, account-scoped outbox.
 */
@Singleton
class GuestImportRepository @Inject constructor(
    private val database: MainDatabase,
    private val importDao: GuestImportDao,
    private val jobsDao: JobsDao,
    private val syncDao: SyncDao,
    private val workspaceManager: WorkspaceManager,
    private val writer: TrackerWriter,
    private val scheduler: OfflineSyncScheduler,
    private val clock: SyncClock,
    private val ids: SyncIdGenerator
) : GuestImportService {

    private val mutex = Mutex()

    override suspend fun loadOverview(): GuestImportOverview = mutex.withLock {
        val guestJobs = jobsDao.getAll(Workspace.GUEST_ID).first()
        val guestSteps = syncDao.getSteps(Workspace.GUEST_ID)
        val workspace = workspaceManager.current().workspace
        val session = if (workspace.isGuest) {
            null
        } else {
            importDao.getLatestSession(workspace.id)?.let { existing ->
                refreshProgressLocked(existing.id)
                importDao.getSession(existing.id)
            }
        }

        GuestImportOverview(
            guestJobCount = guestJobs.size,
            guestStepCount = guestSteps.size,
            session = session
        )
    }

    override suspend fun startImport(): GuestImportStartResult = mutex.withLock {
        val workspace = workspaceManager.current().workspace
        if (workspace.isGuest) return GuestImportStartResult.NotSignedIn

        importDao.getLatestSession(workspace.id)?.let { existing ->
            return when (existing.status) {
                GuestImportStatus.Completed -> GuestImportStartResult.AlreadyCompleted
                GuestImportStatus.Queued,
                GuestImportStatus.InProgress,
                GuestImportStatus.Failed -> GuestImportStartResult.Existing(existing.id)
            }
        }

        try {
            snapshotGuestWorkspace(workspace)
        } catch (error: Exception) {
            Timber.w(error, "Could not snapshot guest records for import")
            GuestImportStartResult.Failed(error.message ?: "import_snapshot_failed")
        }
    }

    override suspend fun resumePendingImport(): GuestImportRunResult = mutex.withLock {
        val workspace = workspaceManager.current().workspace
        if (workspace.isGuest) {
            return GuestImportRunResult(null, "not_signed_in")
        }
        val session = importDao.getLatestSession(workspace.id)
            ?: return GuestImportRunResult(null, "no_import")
        if (session.status == GuestImportStatus.Completed) {
            return GuestImportRunResult(GuestImportStatus.Completed)
        }

        runPendingLocked(workspace, session)
    }

    override suspend fun retryImport(): GuestImportRunResult = mutex.withLock {
        val workspace = workspaceManager.current().workspace
        if (workspace.isGuest) {
            return GuestImportRunResult(null, "not_signed_in")
        }
        val session = importDao.getLatestSession(workspace.id)
            ?: return GuestImportRunResult(null, "no_import")
        if (session.status == GuestImportStatus.Completed) {
            return GuestImportRunResult(GuestImportStatus.Completed)
        }

        val now = clock.now()
        val items = importDao.getItems(session.id)
        val resetItems = items.map { item ->
            if (item.status == GuestImportItemStatus.Failed) {
                item.copy(
                    status = GuestImportItemStatus.Pending,
                    lastError = null,
                    updatedAt = now
                )
            } else {
                item
            }
        }
        database.withTransaction {
            resetItems.forEach { item ->
                syncDao.retryFailedOutbox(
                    workspaceId = workspace.id,
                    entityType = item.entityType,
                    entityId = item.targetId
                )
            }
            importDao.upsertItems(resetItems)
            importDao.upsertSession(
                session.copy(
                    status = GuestImportStatus.Queued,
                    lastError = null,
                    updatedAt = now
                )
            )
        }
        scheduler.trigger(workspace.id)
        runPendingLocked(
            workspace,
            importDao.getSession(session.id) ?: session
        )
    }

    private suspend fun snapshotGuestWorkspace(workspace: Workspace): GuestImportStartResult {
        var result: GuestImportStartResult = GuestImportStartResult.NoGuestData

        database.withTransaction {
            val guestJobs = jobsDao.getAll(Workspace.GUEST_ID).first()
            val guestSteps = syncDao.getSteps(Workspace.GUEST_ID)
            if (guestJobs.isEmpty()) {
                result = GuestImportStartResult.NoGuestData
                return@withTransaction
            }

            val now = clock.now()
            val sessionId = ids.newId()
            val canReuseIds = syncDao.getCursor(workspace.id)?.bootstrapCompleted == true
            val jobTargetIds = mutableMapOf<String, String>()
            val items = mutableListOf<GuestImportItemEntity>()

            guestJobs.forEachIndexed { index, job ->
                val targetId = targetIdFor(
                    workspaceId = workspace.id,
                    entityType = SyncEntityType.Job,
                    sourceId = job.id,
                    reuseIds = canReuseIds
                )
                jobTargetIds[job.id] = targetId
                items += GuestImportItemEntity(
                    sessionId = sessionId,
                    entityType = SyncEntityType.Job,
                    sourceId = job.id,
                    targetId = targetId,
                    payload = SyncPayloadCodec.encodeJob(job),
                    position = index.toLong(),
                    updatedAt = now
                )
            }

            guestSteps.forEachIndexed { index, step ->
                val parentTargetId = jobTargetIds[step.jobId]
                    ?: throw IllegalStateException("A guest step has no guest parent job")
                val targetId = targetIdFor(
                    workspaceId = workspace.id,
                    entityType = SyncEntityType.Step,
                    sourceId = step.id,
                    reuseIds = canReuseIds
                )
                items += GuestImportItemEntity(
                    sessionId = sessionId,
                    entityType = SyncEntityType.Step,
                    sourceId = step.id,
                    targetId = targetId,
                    parentSourceId = step.jobId,
                    parentTargetId = parentTargetId,
                    payload = SyncPayloadCodec.encodeStep(step),
                    position = (guestJobs.size + index).toLong(),
                    updatedAt = now
                )
            }

            importDao.upsertSession(
                GuestImportSessionEntity(
                    id = sessionId,
                    accountWorkspaceId = workspace.id,
                    sourceWorkspaceId = Workspace.GUEST_ID,
                    status = GuestImportStatus.Queued,
                    totalJobs = guestJobs.size,
                    totalSteps = guestSteps.size,
                    createdAt = now,
                    updatedAt = now
                )
            )
            importDao.upsertItems(items)
            result = GuestImportStartResult.Started(sessionId)
        }

        return result
    }

    /**
     * A known source id is reused only after a complete account bootstrap, when all server
     * ids are visible locally. Otherwise every target id is new, so an unknown cloud record
     * with the same guest UUID can never be overwritten.
     */
    private suspend fun targetIdFor(
        workspaceId: String,
        entityType: SyncEntityType,
        sourceId: String,
        reuseIds: Boolean
    ): String {
        if (reuseIds && !targetIdExists(workspaceId, entityType, sourceId)) {
            return sourceId
        }
        return ids.newId()
    }

    private suspend fun targetIdExists(
        workspaceId: String,
        entityType: SyncEntityType,
        id: String
    ): Boolean {
        val localExists = when (entityType) {
            SyncEntityType.Job -> jobsDao.countById(workspaceId, id) > 0
            SyncEntityType.Step -> syncDao.findStep(workspaceId, id) != null
        }
        return localExists ||
            syncDao.getRecord(workspaceId, entityType, id) != null ||
            syncDao.getTombstone(workspaceId, entityType, id) != null ||
            syncDao.countForEntity(workspaceId, entityType, id) > 0
    }

    private suspend fun runPendingLocked(
        workspace: Workspace,
        session: GuestImportSessionEntity
    ): GuestImportRunResult {
        val now = clock.now()
        importDao.upsertSession(
            session.copy(
                status = GuestImportStatus.InProgress,
                lastError = null,
                updatedAt = now
            )
        )

        val items = importDao.getItems(session.id)
        val pendingStepsByParent = items
            .filter { it.entityType == SyncEntityType.Step }
            .filter { it.status == GuestImportItemStatus.Pending }
            .groupBy { it.parentSourceId }

        items.filter { it.entityType == SyncEntityType.Job }.forEach { jobItem ->
            val pendingSteps = pendingStepsByParent[jobItem.parentSourceId ?: jobItem.sourceId]
                .orEmpty()
            if (jobItem.status == GuestImportItemStatus.Failed) {
                return@forEach
            }
            if (jobItem.status != GuestImportItemStatus.Pending && pendingSteps.isEmpty()) {
                return@forEach
            }

            try {
                val job = SyncPayloadCodec.decodeJob(jobItem.payload, workspace.id)
                    ?: throw IllegalStateException("invalid_job_snapshot")
                val accountJob = job.copy(id = jobItem.targetId, workspaceId = workspace.id)
                val steps = pendingSteps.map { stepItem ->
                    val step = SyncPayloadCodec.decodeStep(stepItem.payload, workspace.id)
                        ?: throw IllegalStateException("invalid_step_snapshot")
                    step.copy(
                        id = stepItem.targetId,
                        jobId = stepItem.parentTargetId
                            ?: throw IllegalStateException("missing_parent_mapping"),
                        workspaceId = workspace.id
                    )
                }

                writer.importJobGroup(
                    job = accountJob,
                    steps = steps,
                    token = workspaceManager.current()
                )
                markItems(
                    items = listOf(jobItem) + pendingSteps,
                    status = GuestImportItemStatus.Enqueued,
                    error = null,
                    now = now
                )
            } catch (error: Exception) {
                Timber.w(error, "Could not copy one guest import group")
                markItems(
                    items = listOf(jobItem) + pendingSteps,
                    status = GuestImportItemStatus.Failed,
                    error = error.message ?: "import_group_failed",
                    now = now
                )
            }
        }

        // A step whose job snapshot is missing can never be linked safely.
        val knownJobSources = items
            .filter { it.entityType == SyncEntityType.Job }
            .map { it.sourceId }
            .toSet()
        items.filter {
            it.entityType == SyncEntityType.Step &&
                it.status == GuestImportItemStatus.Pending &&
                it.parentSourceId !in knownJobSources
        }.let { orphans ->
            if (orphans.isNotEmpty()) {
                markItems(
                    items = orphans,
                    status = GuestImportItemStatus.Failed,
                    error = "missing_parent_mapping",
                    now = now
                )
            }
        }

        refreshProgressLocked(session.id)
        val updated = importDao.getSession(session.id)
        return GuestImportRunResult(updated?.status, updated?.lastError)
    }

    private suspend fun refreshProgressLocked(sessionId: String) {
        val session = importDao.getSession(sessionId) ?: return
        val workspaceId = session.accountWorkspaceId
        val now = clock.now()
        val items = importDao.getItems(sessionId)
        if (items.isEmpty()) return

        var failedError: String? = null
        val refreshed = items.map { item ->
            if (item.status == GuestImportItemStatus.Failed) {
                failedError = failedError ?: item.lastError ?: "import_group_failed"
                return@map item
            }

            val record = syncDao.getRecord(workspaceId, item.entityType, item.targetId)
            val outbox = syncDao.getOutboxForEntity(
                workspaceId,
                item.entityType,
                item.targetId
            )
            val failed = outbox.firstOrNull { it.status == SyncOutboxStatus.Failed }
            if (failed != null) {
                failedError = failedError ?: failed.lastError ?: "sync_rejected"
            }

            when {
                record != null && !record.deleted && failed == null ->
                    item.copy(
                        status = GuestImportItemStatus.Synced,
                        lastError = null,
                        updatedAt = now
                    )

                item.status == GuestImportItemStatus.Pending && outbox.isNotEmpty() ->
                    item.copy(
                        status = GuestImportItemStatus.Enqueued,
                        updatedAt = now
                    )

                else -> item
            }
        }

        val pending = refreshed.any { it.status == GuestImportItemStatus.Pending }
        val copiedJobs = refreshed.count {
            it.entityType == SyncEntityType.Job &&
                it.status in setOf(
                    GuestImportItemStatus.Enqueued,
                    GuestImportItemStatus.Synced
                )
        }
        val copiedSteps = refreshed.count {
            it.entityType == SyncEntityType.Step &&
                it.status in setOf(
                    GuestImportItemStatus.Enqueued,
                    GuestImportItemStatus.Synced
                )
        }
        val syncedJobs = refreshed.count {
            it.entityType == SyncEntityType.Job && it.status == GuestImportItemStatus.Synced
        }
        val syncedSteps = refreshed.count {
            it.entityType == SyncEntityType.Step && it.status == GuestImportItemStatus.Synced
        }
        val status = when {
            failedError != null -> GuestImportStatus.Failed
            refreshed.all { it.status == GuestImportItemStatus.Synced } ->
                GuestImportStatus.Completed

            pending && copiedJobs + copiedSteps == 0 -> GuestImportStatus.Queued
            else -> GuestImportStatus.InProgress
        }

        database.withTransaction {
            importDao.upsertItems(refreshed)
            importDao.upsertSession(
                session.copy(
                    status = status,
                    copiedJobs = copiedJobs,
                    copiedSteps = copiedSteps,
                    syncedJobs = syncedJobs,
                    syncedSteps = syncedSteps,
                    lastError = failedError,
                    updatedAt = now
                )
            )
        }
    }

    private suspend fun markItems(
        items: List<GuestImportItemEntity>,
        status: GuestImportItemStatus,
        error: String?,
        now: Long
    ) {
        if (items.isEmpty()) return
        importDao.upsertItems(
            items.map {
                it.copy(status = status, lastError = error, updatedAt = now)
            }
        )
    }
}
