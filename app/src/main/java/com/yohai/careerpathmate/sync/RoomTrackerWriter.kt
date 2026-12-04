package com.yohai.careerpathmate.sync

import androidx.room.withTransaction
import com.yohai.careerpathmate.backup.LocalBackupCollisionChecker
import com.yohai.careerpathmate.backup.LocalBackupCollisionException
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.dao.SyncDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.local.model.SyncCursorEntity
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOperation
import com.yohai.careerpathmate.local.model.SyncOutboxEntity
import com.yohai.careerpathmate.local.model.SyncOutboxStatus
import com.yohai.careerpathmate.local.model.SyncTombstoneEntity
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.local.workspace.WorkspaceToken
import javax.inject.Inject

/**
 * The single write path for tracker records.
 *
 * A signed-in write updates the Room row and inserts its outbox operation in one Room
 * transaction, so a process death can never leave a committed local change without its
 * durable upload. Guest writes bypass the outbox entirely.
 */
interface TrackerWriter {
    suspend fun saveJob(job: JobEntity, token: WorkspaceToken)

    suspend fun createStep(step: JobStepEntity, token: WorkspaceToken)

    suspend fun updateJobStatus(
        id: String,
        newStatus: JobStatus,
        token: WorkspaceToken
    ): Boolean

    suspend fun updateStepStatus(
        id: String,
        newStatus: StepStatus,
        token: WorkspaceToken
    ): Boolean

    suspend fun deleteJobs(ids: List<String>, token: WorkspaceToken)

    suspend fun deleteStep(id: String, token: WorkspaceToken)

    /**
     * Copies one complete guest job group into an account workspace and enqueues its creates.
     *
     * The whole group commits in one transaction. The method is idempotent for a retried
     * import: a record that already has a local row, outbox mutation or server snapshot is
     * left untouched, so a process death between the copy and progress bookkeeping cannot
     * duplicate or overwrite it. It never writes guest rows.
     */
    suspend fun importJobGroup(
        job: JobEntity,
        steps: List<JobStepEntity>,
        token: WorkspaceToken
    )

    /**
     * Restores validated tracker rows into the active workspace in one transaction.
     *
     * Every job and step id is preserved. If any id already exists anywhere in the database,
     * or its sync metadata, the transaction aborts without changing a row.
     */
    suspend fun restoreBackup(
        jobs: List<JobEntity>,
        steps: List<JobStepEntity>,
        token: WorkspaceToken
    )
}

/**
 * Small compatibility implementation used by direct repository tests and callers that have
 * only DAOs. Production Hilt injection always uses [RoomTrackerWriter].
 */
class DirectTrackerWriter(
    private val jobsDao: JobsDao? = null,
    private val stepsDao: StepsDao? = null,
    private val workspaceManager: WorkspaceManager
) : TrackerWriter {
    override suspend fun saveJob(job: JobEntity, token: WorkspaceToken) {
        workspaceManager.requireActive(token)
        jobsDao?.upsert(job.copy(workspaceId = token.workspace.id))
    }

    override suspend fun createStep(step: JobStepEntity, token: WorkspaceToken) {
        workspaceManager.requireActive(token)
        val workspaceId = token.workspace.id
        if (jobsDao?.countById(workspaceId, step.jobId) == 0) {
            throw IllegalArgumentException("The parent job does not belong to the active workspace")
        }
        stepsDao?.upsert(step.copy(workspaceId = workspaceId))
    }

    override suspend fun updateJobStatus(
        id: String,
        newStatus: JobStatus,
        token: WorkspaceToken
    ): Boolean {
        workspaceManager.requireActive(token)
        jobsDao?.updateStatus(token.workspace.id, id, newStatus)
        return true
    }

    override suspend fun updateStepStatus(
        id: String,
        newStatus: StepStatus,
        token: WorkspaceToken
    ): Boolean {
        workspaceManager.requireActive(token)
        stepsDao?.updateStatus(token.workspace.id, id, newStatus)
        return true
    }

    override suspend fun deleteJobs(ids: List<String>, token: WorkspaceToken) {
        workspaceManager.requireActive(token)
        ids.forEach { jobsDao?.deleteById(token.workspace.id, it) }
    }

    override suspend fun deleteStep(id: String, token: WorkspaceToken) {
        workspaceManager.requireActive(token)
        stepsDao?.deleteById(token.workspace.id, id)
    }

    override suspend fun importJobGroup(
        job: JobEntity,
        steps: List<JobStepEntity>,
        token: WorkspaceToken
    ) {
        workspaceManager.requireActive(token)
        val workspaceId = token.workspace.id
        if (jobsDao?.countById(workspaceId, job.id) == 0) {
            jobsDao?.upsert(job.copy(workspaceId = workspaceId))
        }
        steps.forEach { step ->
            stepsDao?.upsert(step.copy(workspaceId = workspaceId))
        }
    }

    override suspend fun restoreBackup(
        jobs: List<JobEntity>,
        steps: List<JobStepEntity>,
        token: WorkspaceToken
    ) {
        workspaceManager.requireActive(token)
        val workspaceId = token.workspace.id
        val jobIds = jobs.map { it.id }
        val stepIds = steps.map { it.id }
        val localJobConflict = jobIds.isNotEmpty() &&
            jobsDao?.findExistingIdsAnywhere(jobIds).orEmpty().isNotEmpty()
        val localStepConflict = stepIds.isNotEmpty() &&
            stepsDao?.findExistingIdsAnywhere(stepIds).orEmpty().isNotEmpty()
        if (localJobConflict || localStepConflict) {
            throw IllegalArgumentException("A backup id is already in use")
        }
        jobs.forEach { job ->
            jobsDao?.upsert(job.copy(workspaceId = workspaceId))
        }
        steps.forEach { step ->
            stepsDao?.upsert(step.copy(workspaceId = workspaceId))
        }
    }
}

class RoomTrackerWriter @Inject constructor(
    private val database: MainDatabase,
    private val jobsDao: JobsDao,
    private val stepsDao: StepsDao,
    private val syncDao: SyncDao,
    private val workspaceManager: WorkspaceManager,
    private val trigger: SyncMutationTrigger,
    private val clock: SyncClock,
    private val ids: SyncIdGenerator,
    private val collisionChecker: LocalBackupCollisionChecker
) : TrackerWriter {

    override suspend fun saveJob(job: JobEntity, token: WorkspaceToken) {
        workspaceManager.requireActive(token)
        val workspace = token.workspace
        val entity = job.copy(workspaceId = workspace.id)

        database.withTransaction {
            if (!workspace.isGuest) {
                val tombstone = syncDao.getTombstone(workspace.id, SyncEntityType.Job, entity.id)
                if (tombstone != null) {
                    throw IllegalArgumentException("A deleted job cannot be recreated")
                }
            }
            jobsDao.upsert(entity)
            if (!workspace.isGuest) {
                enqueueUpsert(
                    workspaceId = workspace.id,
                    entityType = SyncEntityType.Job,
                    entityId = entity.id,
                    parentId = null,
                    payload = SyncPayloadCodec.encodeJob(entity)
                )
            }
        }
        if (!workspace.isGuest) trigger.onLocalMutation(workspace.id)
    }

    override suspend fun createStep(step: JobStepEntity, token: WorkspaceToken) {
        workspaceManager.requireActive(token)
        val workspace = token.workspace
        val entity = step.copy(workspaceId = workspace.id)

        database.withTransaction {
            val parent = syncDao.findJob(workspace.id, entity.jobId)
                ?: throw IllegalArgumentException(
                    "The parent job does not belong to the active workspace"
                )
            if (!workspace.isGuest) {
                val tombstone =
                    syncDao.getTombstone(workspace.id, SyncEntityType.Job, parent.id)
                if (tombstone != null) {
                    throw IllegalArgumentException("A step cannot be added under a deleted job")
                }
                val stepTombstone =
                    syncDao.getTombstone(workspace.id, SyncEntityType.Step, entity.id)
                if (stepTombstone != null) {
                    throw IllegalArgumentException("A deleted step cannot be recreated")
                }
            }
            stepsDao.upsert(entity)
            if (!workspace.isGuest) {
                enqueueUpsert(
                    workspaceId = workspace.id,
                    entityType = SyncEntityType.Step,
                    entityId = entity.id,
                    parentId = parent.id,
                    payload = SyncPayloadCodec.encodeStep(entity)
                )
            }
        }
        if (!workspace.isGuest) trigger.onLocalMutation(workspace.id)
    }

    override suspend fun updateJobStatus(
        id: String,
        newStatus: JobStatus,
        token: WorkspaceToken
    ): Boolean {
        workspaceManager.requireActive(token)
        val workspace = token.workspace
        var changed = false
        database.withTransaction {
            jobsDao.updateStatus(workspace.id, id, newStatus)
            val entity = syncDao.findJob(workspace.id, id) ?: return@withTransaction
            changed = true
            if (!workspace.isGuest) {
                enqueueUpsert(
                    workspaceId = workspace.id,
                    entityType = SyncEntityType.Job,
                    entityId = entity.id,
                    parentId = null,
                    payload = SyncPayloadCodec.encodeJob(entity)
                )
            }
        }
        if (changed && !workspace.isGuest) trigger.onLocalMutation(workspace.id)
        return changed
    }

    override suspend fun updateStepStatus(
        id: String,
        newStatus: StepStatus,
        token: WorkspaceToken
    ): Boolean {
        workspaceManager.requireActive(token)
        val workspace = token.workspace
        var changed = false
        database.withTransaction {
            stepsDao.updateStatus(workspace.id, id, newStatus)
            val entity = syncDao.findStep(workspace.id, id) ?: return@withTransaction
            changed = true
            if (!workspace.isGuest) {
                enqueueUpsert(
                    workspaceId = workspace.id,
                    entityType = SyncEntityType.Step,
                    entityId = entity.id,
                    parentId = entity.jobId,
                    payload = SyncPayloadCodec.encodeStep(entity)
                )
            }
        }
        if (changed && !workspace.isGuest) trigger.onLocalMutation(workspace.id)
        return changed
    }

    override suspend fun deleteJobs(ids: List<String>, token: WorkspaceToken) {
        workspaceManager.requireActive(token)
        val workspace = token.workspace
        database.withTransaction {
            ids.forEach { id -> deleteJobLocked(workspace.id, workspace.isGuest, id) }
        }
        if (!workspace.isGuest && ids.isNotEmpty()) trigger.onLocalMutation(workspace.id)
    }

    override suspend fun deleteStep(id: String, token: WorkspaceToken) {
        workspaceManager.requireActive(token)
        val workspace = token.workspace
        database.withTransaction {
            deleteStepLocked(workspace.id, workspace.isGuest, id)
        }
        if (!workspace.isGuest) trigger.onLocalMutation(workspace.id)
    }

    override suspend fun importJobGroup(
        job: JobEntity,
        steps: List<JobStepEntity>,
        token: WorkspaceToken
    ) {
        workspaceManager.requireActive(token)
        val workspace = token.workspace
        require(!workspace.isGuest) { "Guest import requires an account workspace" }
        val workspaceId = workspace.id
        val entity = job.copy(workspaceId = workspaceId)
        var wrote = false

        database.withTransaction {
            if (isKnownRecord(workspaceId, SyncEntityType.Job, entity.id)) {
                val tombstone = syncDao.getTombstone(workspaceId, SyncEntityType.Job, entity.id)
                if (tombstone != null) {
                    throw IllegalArgumentException("A deleted job cannot be imported")
                }
                if (!isAlreadyCopied(workspaceId, SyncEntityType.Job, entity.id)) {
                    throw IllegalArgumentException("The target job id is already in use")
                }
            } else {
                jobsDao.upsert(entity)
                enqueueUpsert(
                    workspaceId = workspaceId,
                    entityType = SyncEntityType.Job,
                    entityId = entity.id,
                    parentId = null,
                    payload = SyncPayloadCodec.encodeJob(entity)
                )
                wrote = true
            }

            steps.forEach { step ->
                val stepEntity = step.copy(workspaceId = workspaceId)
                val parent = syncDao.findJob(workspaceId, stepEntity.jobId)
                    ?: throw IllegalArgumentException(
                        "A step requires its imported parent job in the account workspace"
                    )
                if (isKnownRecord(workspaceId, SyncEntityType.Step, stepEntity.id)) {
                    val tombstone = syncDao.getTombstone(
                        workspaceId,
                        SyncEntityType.Step,
                        stepEntity.id
                    )
                    if (tombstone != null) {
                        throw IllegalArgumentException("A deleted step cannot be imported")
                    }
                    if (!isAlreadyCopied(workspaceId, SyncEntityType.Step, stepEntity.id)) {
                        throw IllegalArgumentException("The target step id is already in use")
                    }
                } else {
                    stepsDao.upsert(stepEntity)
                    enqueueUpsert(
                        workspaceId = workspaceId,
                        entityType = SyncEntityType.Step,
                        entityId = stepEntity.id,
                        parentId = parent.id,
                        payload = SyncPayloadCodec.encodeStep(stepEntity)
                    )
                    wrote = true
                }
            }
        }

        if (wrote) trigger.onLocalMutation(workspaceId)
    }

    override suspend fun restoreBackup(
        jobs: List<JobEntity>,
        steps: List<JobStepEntity>,
        token: WorkspaceToken
    ) {
        workspaceManager.requireActive(token)
        val workspace = token.workspace
        val workspaceId = workspace.id
        require(jobs.map { it.id }.toSet().size == jobs.size) {
            "A backup contains duplicate job ids"
        }
        require(steps.map { it.id }.toSet().size == steps.size) {
            "A backup contains duplicate step ids"
        }
        val backupJobIds = jobs.map { it.id }.toSet()
        require(steps.all { it.jobId in backupJobIds }) {
            "A backup step has no parent job"
        }

        var wrote = false
        database.withTransaction {
            val collisions = collisionChecker.find(
                jobIds = jobs.map { it.id },
                stepIds = steps.map { it.id }
            )
            if (collisions.hasCollisions) {
                throw LocalBackupCollisionException(collisions)
            }

            jobs.forEach { job ->
                val entity = job.copy(workspaceId = workspaceId)
                jobsDao.upsert(entity)
                if (!workspace.isGuest) {
                    enqueueUpsert(
                        workspaceId = workspaceId,
                        entityType = SyncEntityType.Job,
                        entityId = entity.id,
                        parentId = null,
                        payload = SyncPayloadCodec.encodeJob(entity)
                    )
                }
                wrote = true
            }
            steps.forEach { step ->
                val entity = step.copy(workspaceId = workspaceId)
                stepsDao.upsert(entity)
                if (!workspace.isGuest) {
                    enqueueUpsert(
                        workspaceId = workspaceId,
                        entityType = SyncEntityType.Step,
                        entityId = entity.id,
                        parentId = entity.jobId,
                        payload = SyncPayloadCodec.encodeStep(entity)
                    )
                }
                wrote = true
            }
        }

        if (wrote && !workspace.isGuest) trigger.onLocalMutation(workspaceId)
    }

    private suspend fun isKnownRecord(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String
    ): Boolean = when (entityType) {
        SyncEntityType.Job -> syncDao.findJob(workspaceId, entityId) != null
        SyncEntityType.Step -> syncDao.findStep(workspaceId, entityId) != null
    } || syncDao.getRecord(workspaceId, entityType, entityId) != null ||
        syncDao.getTombstone(workspaceId, entityType, entityId) != null ||
        syncDao.countForEntity(workspaceId, entityType, entityId) > 0

    private suspend fun isAlreadyCopied(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String
    ): Boolean = when (entityType) {
        SyncEntityType.Job -> syncDao.findJob(workspaceId, entityId) != null
        SyncEntityType.Step -> syncDao.findStep(workspaceId, entityId) != null
    } || syncDao.getRecord(workspaceId, entityType, entityId) != null ||
        syncDao.countForEntity(workspaceId, entityType, entityId) > 0

    private suspend fun enqueueUpsert(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String,
        parentId: String?,
        payload: String
    ) {
        val conflict = syncDao.getConflict(workspaceId, entityType, entityId)
        if (conflict != null) {
            // The local row already holds the edit; keep the unresolved cloud snapshot and
            // update only the local side so the conflict still needs an explicit choice.
            syncDao.updateConflictLocalPayload(
                workspaceId,
                entityType,
                entityId,
                payload,
                clock.now()
            )
            return
        }

        // A new local edit supersedes an earlier permanently rejected draft for this record.
        syncDao.deleteOutboxWithStatus(
            workspaceId,
            entityType,
            entityId,
            SyncOutboxStatus.Failed
        )

        val mergeable = syncDao.findMergeable(
            workspaceId = workspaceId,
            entityType = entityType,
            entityId = entityId,
            operations = listOf(SyncOperation.Create, SyncOperation.Update)
        )
        if (mergeable != null && mergeable.attempts == 0) {
            // Nothing was sent yet, so replacing the snapshot cannot lose an acknowledged
            // server result. The mutation id stays stable for the eventual request.
            syncDao.updateOutboxPayload(mergeable.mutationId, payload, mergeable.baseRevision)
            return
        }

        val pendingCreate = syncDao.findOutbox(
            workspaceId,
            entityType,
            entityId,
            SyncOperation.Create
        )
        val record = syncDao.getRecord(workspaceId, entityType, entityId)
        val operation: SyncOperation
        val baseRevision: Long?
        when {
            pendingCreate != null -> {
                // The create must reach the server first; this update then uses its revision.
                operation = SyncOperation.Update
                baseRevision = null
            }

            record != null && !record.deleted -> {
                operation = SyncOperation.Update
                baseRevision = record.serverRevision
            }

            else -> {
                operation = SyncOperation.Create
                baseRevision = null
            }
        }

        syncDao.upsertOutbox(
            SyncOutboxEntity(
                mutationId = ids.newId(),
                workspaceId = workspaceId,
                entityType = entityType,
                entityId = entityId,
                parentId = parentId,
                operation = operation,
                payload = payload,
                baseRevision = baseRevision,
                createdAt = clock.now()
            )
        )
    }

    private suspend fun enqueueDelete(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String,
        parentId: String?,
        baseRevision: Long?
    ) {
        syncDao.upsertOutbox(
            SyncOutboxEntity(
                mutationId = ids.newId(),
                workspaceId = workspaceId,
                entityType = entityType,
                entityId = entityId,
                parentId = parentId,
                operation = SyncOperation.Delete,
                payload = "{}",
                baseRevision = baseRevision,
                createdAt = clock.now()
            )
        )
    }

    private suspend fun deleteJobLocked(workspaceId: String, guest: Boolean, id: String) {
        val childSteps = syncDao.getStepsForJob(workspaceId, id)
        if (!guest) {
            syncDao.deleteConflict(workspaceId, SyncEntityType.Job, id)
            // A job delete is authoritative for its children on the server too.
            syncDao.deleteOutboxForParent(workspaceId, SyncEntityType.Step, id)
            syncDao.deleteOutboxForEntity(
                workspaceId,
                SyncEntityType.Job,
                id,
                SyncOperation.Update
            )

            val pendingCreate = syncDao.findOutbox(
                workspaceId,
                SyncEntityType.Job,
                id,
                SyncOperation.Create
            )
            val record = syncDao.getRecord(workspaceId, SyncEntityType.Job, id)
            if (pendingCreate != null && pendingCreate.attempts == 0 && record == null) {
                // It never reached the network, so there is no server row to delete.
                syncDao.deleteOutbox(pendingCreate.mutationId)
            } else if (pendingCreate != null || record != null) {
                enqueueDelete(
                    workspaceId,
                    SyncEntityType.Job,
                    id,
                    parentId = null,
                    baseRevision = if (pendingCreate != null) null else record?.serverRevision
                )
            }

            val now = clock.now()
            syncDao.upsertTombstone(
                SyncTombstoneEntity(
                    workspaceId = workspaceId,
                    entityType = SyncEntityType.Job,
                    entityId = id,
                    revision = record?.serverRevision ?: 0,
                    deletedAt = now
                )
            )
            childSteps.forEach { step ->
                val stepRecord = syncDao.getRecord(workspaceId, SyncEntityType.Step, step.id)
                syncDao.upsertTombstone(
                    SyncTombstoneEntity(
                        workspaceId = workspaceId,
                        entityType = SyncEntityType.Step,
                        entityId = step.id,
                        revision = stepRecord?.serverRevision ?: 0,
                        deletedAt = now
                    )
                )
            }
        }
        jobsDao.deleteById(workspaceId, id)
    }

    private suspend fun deleteStepLocked(workspaceId: String, guest: Boolean, id: String) {
        if (guest) {
            syncDao.deleteStep(workspaceId, id)
            return
        }

        syncDao.deleteConflict(workspaceId, SyncEntityType.Step, id)
        val step = syncDao.findStep(workspaceId, id)
        syncDao.deleteOutboxForEntity(
            workspaceId,
            SyncEntityType.Step,
            id,
            SyncOperation.Update
        )
        val pendingCreate = syncDao.findOutbox(
            workspaceId,
            SyncEntityType.Step,
            id,
            SyncOperation.Create
        )
        val record = syncDao.getRecord(workspaceId, SyncEntityType.Step, id)
        if (pendingCreate != null && pendingCreate.attempts == 0 && record == null) {
            syncDao.deleteOutbox(pendingCreate.mutationId)
        } else if (pendingCreate != null || record != null) {
            enqueueDelete(
                workspaceId,
                SyncEntityType.Step,
                id,
                parentId = step?.jobId,
                baseRevision = if (pendingCreate != null) null else record?.serverRevision
            )
        }

        syncDao.upsertTombstone(
            SyncTombstoneEntity(
                workspaceId = workspaceId,
                entityType = SyncEntityType.Step,
                entityId = id,
                revision = record?.serverRevision ?: 0,
                deletedAt = clock.now()
            )
        )
        syncDao.deleteStep(workspaceId, id)
    }

    /** Ensures a cursor row exists before the engine advances it. */
    suspend fun ensureCursor(workspaceId: String) {
        if (syncDao.getCursor(workspaceId) == null) {
            syncDao.upsertCursor(
                SyncCursorEntity(workspaceId = workspaceId, updatedAt = clock.now())
            )
        }
    }
}
