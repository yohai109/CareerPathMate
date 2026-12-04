package com.yohai.careerpathmate.screens.jobslist

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.uimodels.JobUiModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject

class JobListRepo @Inject constructor(
    private val dao: JobsDao,
    private val workspaceManager: WorkspaceManager
) {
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
            dao.updateStatus(token.workspace.id, id, newStatus)
            true
        }

    suspend fun deleteJobs(vararg id: String) = withContext(Dispatchers.IO) {
        val token = workspaceManager.current()
        if (!workspaceManager.isActive(token)) return@withContext
        id.forEach { dao.deleteById(token.workspace.id, it) }
    }
}
