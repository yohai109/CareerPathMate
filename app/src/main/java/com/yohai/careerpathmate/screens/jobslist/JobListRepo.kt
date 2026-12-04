package com.yohai.careerpathmate.screens.jobslist

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.sync.DirectTrackerWriter
import com.yohai.careerpathmate.sync.TrackerWriter
import com.yohai.careerpathmate.uimodels.JobUiModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject

class JobListRepo @Inject constructor(
    private val dao: JobsDao,
    private val workspaceManager: WorkspaceManager,
    private val writer: TrackerWriter
) {
    constructor(dao: JobsDao, workspaceManager: WorkspaceManager) : this(
        dao,
        workspaceManager,
        DirectTrackerWriter(jobsDao = dao, workspaceManager = workspaceManager)
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val allJobs = workspaceManager.active.flatMapLatest { token ->
        dao.getAll(token.workspace.id).map { jobs ->
            jobs.map { JobUiModel(it) }
        }
    }

    suspend fun updateStatus(id: String, newStatus: JobStatus): Boolean =
        withContext(Dispatchers.IO) {
            val token = workspaceManager.current()
            if (!workspaceManager.isActive(token)) return@withContext false
            writer.updateJobStatus(id, newStatus, token)
        }

    suspend fun deleteJobs(vararg id: String) = withContext(Dispatchers.IO) {
        val token = workspaceManager.current()
        if (!workspaceManager.isActive(token)) return@withContext
        writer.deleteJobs(id.toList(), token)
    }
}
