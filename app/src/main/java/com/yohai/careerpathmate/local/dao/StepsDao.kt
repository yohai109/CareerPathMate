package com.yohai.careerpathmate.local.dao

import androidx.room.Dao
import androidx.room.Query
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepStatus
import kotlinx.coroutines.flow.Flow

@Dao
abstract class StepsDao : BaseDao<JobStepEntity> {
    @Query("SELECT * FROM JobSteps WHERE workspaceId = :workspaceId AND jobId = :jobId ORDER BY rowid")
    abstract fun getStepsForJobId(workspaceId: String, jobId: String): Flow<List<JobStepEntity>>

    @Query("UPDATE JobSteps SET status = :newStatus WHERE workspaceId = :workspaceId AND id = :id")
    abstract suspend fun updateStatus(workspaceId: String, id: String, newStatus: StepStatus)

    @Query("SELECT * FROM JobSteps WHERE workspaceId = :workspaceId AND id = :id")
    abstract suspend fun getStepById(workspaceId: String, id: String): JobStepEntity

    /** Nullable so an editor can react when the step disappears remotely. */
    @Query("SELECT * FROM JobSteps WHERE workspaceId = :workspaceId AND id = :id")
    abstract fun observeStepById(workspaceId: String, id: String): Flow<JobStepEntity?>

    @Query("DELETE FROM JobSteps WHERE workspaceId = :workspaceId AND id = :id")
    abstract suspend fun deleteById(workspaceId: String, id: String)

    /** See [JobsDao.findExistingIdsAnywhere]; step ids are primary keys too. */
    @Query("SELECT id FROM JobSteps WHERE id IN (:ids)")
    abstract suspend fun findExistingIdsAnywhere(ids: List<String>): List<String>
}
