package com.yohai.careerpathmate.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.SyncConflictEntity
import com.yohai.careerpathmate.local.model.SyncCursorEntity
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOperation
import com.yohai.careerpathmate.local.model.SyncOutboxEntity
import com.yohai.careerpathmate.local.model.SyncOutboxStatus
import com.yohai.careerpathmate.local.model.SyncRecordEntity
import com.yohai.careerpathmate.local.model.SyncTombstoneEntity
import kotlinx.coroutines.flow.Flow

@Dao
abstract class SyncDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertOutbox(operation: SyncOutboxEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertOutbox(operations: List<SyncOutboxEntity>)

    @Query("SELECT * FROM sync_outbox WHERE mutationId = :mutationId")
    abstract suspend fun getOutbox(mutationId: String): SyncOutboxEntity?

    @Query(
        "SELECT * FROM sync_outbox " +
            "WHERE workspaceId = :workspaceId AND status = :status ORDER BY sequence"
    )
    abstract suspend fun getOutbox(
        workspaceId: String,
        status: SyncOutboxStatus = SyncOutboxStatus.Pending
    ): List<SyncOutboxEntity>

    @Query("SELECT * FROM sync_outbox WHERE workspaceId = :workspaceId ORDER BY sequence")
    abstract fun observeOutbox(workspaceId: String): Flow<List<SyncOutboxEntity>>

    @Query(
        "SELECT * FROM sync_outbox WHERE workspaceId = :workspaceId " +
            "AND status IN (:pending, :failed) ORDER BY sequence"
    )
    abstract suspend fun getUnsyncedOutbox(
        workspaceId: String,
        pending: SyncOutboxStatus = SyncOutboxStatus.Pending,
        failed: SyncOutboxStatus = SyncOutboxStatus.Failed
    ): List<SyncOutboxEntity>

    @Query(
        "SELECT * FROM sync_outbox " +
            "WHERE workspaceId = :workspaceId AND entityType = :entityType " +
            "AND entityId = :entityId AND status = :status " +
            "AND operation IN (:operations) ORDER BY sequence DESC LIMIT 1"
    )
    abstract suspend fun findMergeable(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String,
        operations: List<SyncOperation>,
        status: SyncOutboxStatus = SyncOutboxStatus.Pending
    ): SyncOutboxEntity?

    @Query(
        "SELECT * FROM sync_outbox " +
            "WHERE workspaceId = :workspaceId AND entityType = :entityType " +
            "AND entityId = :entityId AND operation = :operation " +
            "AND status = :status ORDER BY sequence DESC LIMIT 1"
    )
    abstract suspend fun findOutbox(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String,
        operation: SyncOperation,
        status: SyncOutboxStatus = SyncOutboxStatus.Pending
    ): SyncOutboxEntity?

    @Query(
        "SELECT COUNT(*) FROM sync_outbox " +
            "WHERE workspaceId = :workspaceId AND entityType = :entityType " +
            "AND entityId = :entityId"
    )
    abstract suspend fun countForEntity(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String
    ): Int

    @Query(
        "SELECT * FROM sync_outbox " +
            "WHERE workspaceId = :workspaceId AND entityType = :entityType " +
            "AND entityId = :entityId ORDER BY sequence"
    )
    abstract suspend fun getOutboxForEntity(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String
    ): List<SyncOutboxEntity>

    @Query(
        "UPDATE sync_outbox SET status = :pending, attempts = 0, lastError = NULL " +
            "WHERE workspaceId = :workspaceId AND entityType = :entityType " +
            "AND entityId = :entityId AND status = :failed"
    )
    abstract suspend fun retryFailedOutbox(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String,
        pending: SyncOutboxStatus = SyncOutboxStatus.Pending,
        failed: SyncOutboxStatus = SyncOutboxStatus.Failed
    )

    @Query(
        "SELECT COUNT(*) FROM sync_outbox " +
            "WHERE workspaceId = :workspaceId AND entityType = :entityType " +
            "AND parentId = :parentId"
    )
    abstract suspend fun countForParent(
        workspaceId: String,
        entityType: SyncEntityType,
        parentId: String
    ): Int

    @Query("UPDATE sync_outbox SET attempts = attempts + 1 WHERE mutationId = :mutationId")
    abstract suspend fun markAttemptStarted(mutationId: String)

    @Query(
        "UPDATE sync_outbox SET status = :status, lastError = :error, attempts = attempts + 1 " +
            "WHERE mutationId = :mutationId"
    )
    abstract suspend fun markOutboxFailed(
        mutationId: String,
        error: String,
        status: SyncOutboxStatus = SyncOutboxStatus.Failed
    )

    @Query("UPDATE sync_outbox SET payload = :payload, baseRevision = :baseRevision WHERE mutationId = :mutationId")
    abstract suspend fun updateOutboxPayload(
        mutationId: String,
        payload: String,
        baseRevision: Long?
    )

    @Query(
        "UPDATE sync_outbox SET mutationId = :mutationId, operation = :operation, " +
            "baseRevision = :baseRevision, attempts = 0, status = :status, lastError = null " +
            "WHERE sequence = :sequence"
    )
    abstract suspend fun replaceOutboxMutation(
        sequence: Long,
        mutationId: String,
        operation: SyncOperation,
        baseRevision: Long?,
        status: SyncOutboxStatus = SyncOutboxStatus.Pending
    )

    @Query("DELETE FROM sync_outbox WHERE mutationId = :mutationId")
    abstract suspend fun deleteOutbox(mutationId: String)

    @Query(
        "DELETE FROM sync_outbox WHERE workspaceId = :workspaceId " +
            "AND entityType = :entityType AND entityId = :entityId"
    )
    abstract suspend fun deleteOutboxForEntity(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String
    )

    @Query(
        "DELETE FROM sync_outbox WHERE workspaceId = :workspaceId " +
            "AND entityType = :entityType AND entityId = :entityId AND operation = :operation"
    )
    abstract suspend fun deleteOutboxForEntity(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String,
        operation: SyncOperation
    )

    @Query(
        "DELETE FROM sync_outbox WHERE workspaceId = :workspaceId " +
            "AND entityType = :entityType AND parentId = :parentId"
    )
    abstract suspend fun deleteOutboxForParent(
        workspaceId: String,
        entityType: SyncEntityType,
        parentId: String
    )

    @Query(
        "DELETE FROM sync_outbox WHERE workspaceId = :workspaceId " +
            "AND entityType = :entityType AND entityId = :entityId AND status = :status"
    )
    abstract suspend fun deleteOutboxWithStatus(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String,
        status: SyncOutboxStatus
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertCursor(cursor: SyncCursorEntity)

    @Query("SELECT * FROM sync_cursors WHERE workspaceId = :workspaceId")
    abstract suspend fun getCursor(workspaceId: String): SyncCursorEntity?

    @Query("SELECT * FROM sync_cursors WHERE workspaceId = :workspaceId")
    abstract fun observeCursor(workspaceId: String): Flow<SyncCursorEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertConflict(conflict: SyncConflictEntity)

    @Query(
        "SELECT * FROM sync_conflicts WHERE workspaceId = :workspaceId " +
            "AND entityType = :entityType AND entityId = :entityId"
    )
    abstract suspend fun getConflict(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String
    ): SyncConflictEntity?

    @Query("SELECT * FROM sync_conflicts WHERE workspaceId = :workspaceId ORDER BY updatedAt DESC")
    abstract fun observeConflicts(workspaceId: String): Flow<List<SyncConflictEntity>>

    @Query("SELECT * FROM sync_conflicts WHERE workspaceId = :workspaceId ORDER BY updatedAt DESC")
    abstract suspend fun getConflicts(workspaceId: String): List<SyncConflictEntity>

    @Query(
        "SELECT * FROM sync_conflicts WHERE workspaceId = :workspaceId " +
            "AND entityType = :entityType AND entityId = :entityId"
    )
    abstract fun observeConflict(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String
    ): Flow<SyncConflictEntity?>

    @Query(
        "UPDATE sync_conflicts SET localPayload = :localPayload, updatedAt = :updatedAt " +
            "WHERE workspaceId = :workspaceId AND entityType = :entityType AND entityId = :entityId"
    )
    abstract suspend fun updateConflictLocalPayload(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String,
        localPayload: String,
        updatedAt: Long
    )

    @Query(
        "UPDATE sync_conflicts SET serverPayload = :serverPayload, " +
            "serverRevision = :serverRevision, serverDeleted = :serverDeleted, " +
            "updatedAt = :updatedAt WHERE workspaceId = :workspaceId " +
            "AND entityType = :entityType AND entityId = :entityId"
    )
    abstract suspend fun updateConflictServerSnapshot(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String,
        serverPayload: String?,
        serverRevision: Long,
        serverDeleted: Boolean,
        updatedAt: Long
    )

    @Query(
        "DELETE FROM sync_conflicts WHERE workspaceId = :workspaceId " +
            "AND entityType = :entityType AND entityId = :entityId"
    )
    abstract suspend fun deleteConflict(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertRecord(record: SyncRecordEntity)

    @Query(
        "SELECT * FROM sync_records WHERE workspaceId = :workspaceId " +
            "AND entityType = :entityType AND entityId = :entityId"
    )
    abstract suspend fun getRecord(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String
    ): SyncRecordEntity?

    @Query("SELECT * FROM sync_records WHERE workspaceId = :workspaceId")
    abstract suspend fun getRecords(workspaceId: String): List<SyncRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertTombstone(tombstone: SyncTombstoneEntity)

    @Query(
        "SELECT * FROM sync_tombstones WHERE workspaceId = :workspaceId " +
            "AND entityType = :entityType AND entityId = :entityId"
    )
    abstract suspend fun getTombstone(
        workspaceId: String,
        entityType: SyncEntityType,
        entityId: String
    ): SyncTombstoneEntity?

    @Query("SELECT * FROM sync_tombstones WHERE workspaceId = :workspaceId")
    abstract suspend fun getTombstones(workspaceId: String): List<SyncTombstoneEntity>

    @Query("SELECT * FROM jobs WHERE workspaceId = :workspaceId AND id = :id")
    abstract suspend fun findJob(workspaceId: String, id: String): JobEntity?

    @Query("SELECT * FROM jobs WHERE workspaceId = :workspaceId ORDER BY rowid")
    abstract suspend fun getJobs(workspaceId: String): List<JobEntity>

    @Query("SELECT * FROM JobSteps WHERE workspaceId = :workspaceId ORDER BY rowid")
    abstract suspend fun getSteps(workspaceId: String): List<JobStepEntity>

    @Query("SELECT * FROM JobSteps WHERE workspaceId = :workspaceId AND id = :id")
    abstract suspend fun findStep(workspaceId: String, id: String): JobStepEntity?

    @Query("SELECT * FROM JobSteps WHERE workspaceId = :workspaceId AND jobId = :jobId ORDER BY rowid")
    abstract suspend fun getStepsForJob(workspaceId: String, jobId: String): List<JobStepEntity>

    @Query("DELETE FROM JobSteps WHERE workspaceId = :workspaceId AND id = :id")
    abstract suspend fun deleteStep(workspaceId: String, id: String)

    @Query("DELETE FROM JobSteps WHERE workspaceId = :workspaceId AND jobId = :jobId")
    abstract suspend fun deleteStepsForJob(workspaceId: String, jobId: String)

    @Query(
        "SELECT DISTINCT entityId FROM sync_records " +
            "WHERE entityType = :entityType AND entityId IN (:entityIds)"
    )
    abstract suspend fun findRecordIdsAnywhere(
        entityType: SyncEntityType,
        entityIds: List<String>
    ): List<String>

    @Query(
        "SELECT DISTINCT entityId FROM sync_tombstones " +
            "WHERE entityType = :entityType AND entityId IN (:entityIds)"
    )
    abstract suspend fun findTombstoneIdsAnywhere(
        entityType: SyncEntityType,
        entityIds: List<String>
    ): List<String>

    @Query(
        "SELECT DISTINCT entityId FROM sync_outbox " +
            "WHERE entityType = :entityType AND entityId IN (:entityIds)"
    )
    abstract suspend fun findOutboxIdsAnywhere(
        entityType: SyncEntityType,
        entityIds: List<String>
    ): List<String>

    @Query(
        "SELECT DISTINCT entityId FROM sync_conflicts " +
            "WHERE entityType = :entityType AND entityId IN (:entityIds)"
    )
    abstract suspend fun findConflictIdsAnywhere(
        entityType: SyncEntityType,
        entityIds: List<String>
    ): List<String>

    // Account deletion cleanup. Every query names the workspace so guest and other
    // account workspaces are never touched.
    @Query("DELETE FROM JobSteps WHERE workspaceId = :workspaceId")
    abstract suspend fun deleteAllStepsForWorkspace(workspaceId: String)

    @Query("DELETE FROM jobs WHERE workspaceId = :workspaceId")
    abstract suspend fun deleteAllJobsForWorkspace(workspaceId: String)

    @Query("DELETE FROM sync_outbox WHERE workspaceId = :workspaceId")
    abstract suspend fun deleteOutboxForWorkspace(workspaceId: String)

    @Query("DELETE FROM sync_records WHERE workspaceId = :workspaceId")
    abstract suspend fun deleteRecordsForWorkspace(workspaceId: String)

    @Query("DELETE FROM sync_tombstones WHERE workspaceId = :workspaceId")
    abstract suspend fun deleteTombstonesForWorkspace(workspaceId: String)

    @Query("DELETE FROM sync_cursors WHERE workspaceId = :workspaceId")
    abstract suspend fun deleteCursorForWorkspace(workspaceId: String)

    @Query("DELETE FROM sync_conflicts WHERE workspaceId = :workspaceId")
    abstract suspend fun deleteConflictsForWorkspace(workspaceId: String)
}
