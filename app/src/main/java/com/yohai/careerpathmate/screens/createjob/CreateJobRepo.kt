package com.yohai.careerpathmate.screens.createjob

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.local.workspace.WorkspaceToken
import com.yohai.careerpathmate.sync.DirectTrackerWriter
import com.yohai.careerpathmate.sync.TrackerWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.withContext
import javax.inject.Inject

class CreateJobRepo @Inject constructor(
    private val dao: JobsDao,
    private val workspaceManager: WorkspaceManager,
    private val writer: TrackerWriter
) {
    constructor(dao: JobsDao, workspaceManager: WorkspaceManager) : this(
        dao,
        workspaceManager,
        DirectTrackerWriter(jobsDao = dao, workspaceManager = workspaceManager)
    )

    suspend fun save(
        newJob: JobEntity,
        token: WorkspaceToken = workspaceManager.current()
    ) = withContext(Dispatchers.IO) {
        workspaceManager.requireActive(token)
        writer.saveJob(newJob, token)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun getById(
        id: String,
        token: WorkspaceToken = workspaceManager.current()
    ): Flow<JobEntity?> = workspaceManager.active.flatMapLatest { active ->
        if (active != token) {
            emptyFlow()
        } else {
            dao.observeById(token.workspace.id, id)
        }
    }
}
