package com.yohai.careerpathmate.backup

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.dao.SyncDao
import com.yohai.careerpathmate.local.model.SyncEntityType
import javax.inject.Inject
import javax.inject.Singleton

data class LocalBackupCollisions(
    val jobIds: Set<String>,
    val stepIds: Set<String>
) {
    val jobCount: Int
        get() = jobIds.size

    val stepCount: Int
        get() = stepIds.size

    val hasCollisions: Boolean
        get() = jobIds.isNotEmpty() || stepIds.isNotEmpty()
}

/**
 * Finds ids that already exist anywhere in the local database or its durable sync metadata.
 *
 * Job and step ids are global Room primary keys, not per-workspace keys. Restoring an id that
 * exists in any workspace would replace another record, so every hit is a hard collision.
 */
@Singleton
class LocalBackupCollisionChecker @Inject constructor(
    private val jobsDao: JobsDao,
    private val stepsDao: StepsDao,
    private val syncDao: SyncDao
) {
    suspend fun find(jobIds: List<String>, stepIds: List<String>): LocalBackupCollisions {
        val jobs = mutableSetOf<String>()
        val steps = mutableSetOf<String>()

        forEachChunk(jobIds) { chunk ->
            jobs += jobsDao.findExistingIdsAnywhere(chunk)
            jobs += syncDao.findRecordIdsAnywhere(SyncEntityType.Job, chunk)
            jobs += syncDao.findTombstoneIdsAnywhere(SyncEntityType.Job, chunk)
            jobs += syncDao.findOutboxIdsAnywhere(SyncEntityType.Job, chunk)
            jobs += syncDao.findConflictIdsAnywhere(SyncEntityType.Job, chunk)
        }
        forEachChunk(stepIds) { chunk ->
            steps += stepsDao.findExistingIdsAnywhere(chunk)
            steps += syncDao.findRecordIdsAnywhere(SyncEntityType.Step, chunk)
            steps += syncDao.findTombstoneIdsAnywhere(SyncEntityType.Step, chunk)
            steps += syncDao.findOutboxIdsAnywhere(SyncEntityType.Step, chunk)
            steps += syncDao.findConflictIdsAnywhere(SyncEntityType.Step, chunk)
        }
        return LocalBackupCollisions(jobs, steps)
    }

    private suspend fun forEachChunk(ids: List<String>, block: suspend (List<String>) -> Unit) {
        ids.distinct().chunked(MAX_QUERY_IDS).forEach { chunk -> block(chunk) }
    }

    private companion object {
        const val MAX_QUERY_IDS = 500
    }
}

class LocalBackupCollisionException(
    val collisions: LocalBackupCollisions
) : IllegalStateException("local_backup_id_collision")
