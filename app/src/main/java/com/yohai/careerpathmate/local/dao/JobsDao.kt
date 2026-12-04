package com.yohai.careerpathmate.local.dao

import androidx.room.Dao
import androidx.room.Query
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStatus
import kotlinx.coroutines.flow.Flow

@Dao
abstract class JobsDao : BaseDao<JobEntity> {
    @Query("SELECT * FROM jobs WHERE workspaceId = :workspaceId ORDER BY rowid")
    abstract fun getAll(workspaceId: String): Flow<List<JobEntity>>

    @Query("SELECT * FROM jobs WHERE workspaceId = :workspaceId AND id = :id")
    abstract fun getById(workspaceId: String, id: String): Flow<JobEntity>

    /** Nullable so a detail or editor screen can react when the row disappears remotely. */
    @Query("SELECT * FROM jobs WHERE workspaceId = :workspaceId AND id = :id")
    abstract fun observeById(workspaceId: String, id: String): Flow<JobEntity?>

    @Query("UPDATE jobs SET status = :newStatus WHERE workspaceId = :workspaceId AND id = :id")
    abstract suspend fun updateStatus(workspaceId: String, id: String, newStatus: JobStatus)

    @Query("DELETE FROM jobs WHERE workspaceId = :workspaceId AND id = :id")
    abstract suspend fun deleteById(workspaceId: String, id: String)

    @Query("SELECT COUNT(*) FROM jobs WHERE workspaceId = :workspaceId AND id = :id")
    abstract suspend fun countById(workspaceId: String, id: String): Int
}
