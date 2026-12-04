package com.yohai.careerpathmate.screens.createjob

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.local.workspace.WorkspaceToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.withContext
import javax.inject.Inject

class CreateJobRepo @Inject constructor(
    private val dao: JobsDao,
    private val workspaceManager: WorkspaceManager
) {
    suspend fun save(
        newJob: JobEntity,
        token: WorkspaceToken = workspaceManager.current()
    ) = withContext(Dispatchers.IO) {
        workspaceManager.requireActive(token)
        dao.upsert(newJob.copy(workspaceId = token.workspace.id))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun getById(
        id: String,
        token: WorkspaceToken = workspaceManager.current()
    ): Flow<JobEntity> = workspaceManager.active.flatMapLatest { active ->
        if (active != token) {
            emptyFlow()
        } else {
            dao.getById(token.workspace.id, id)
        }
    }
}
