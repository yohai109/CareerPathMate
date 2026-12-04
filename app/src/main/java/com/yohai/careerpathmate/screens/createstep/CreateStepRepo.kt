package com.yohai.careerpathmate.screens.createstep

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.local.workspace.WorkspaceToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

class CreateStepRepo @Inject constructor(
    private val stepsDao: StepsDao,
    private val jobsDao: JobsDao,
    private val workspaceManager: WorkspaceManager
) {
    suspend fun createStep(
        step: JobStepEntity,
        token: WorkspaceToken = workspaceManager.current()
    ) = withContext(Dispatchers.IO) {
        workspaceManager.requireActive(token)
        val workspaceId = token.workspace.id
        require(jobsDao.countById(workspaceId, step.jobId) > 0) {
            "The parent job does not belong to the active workspace"
        }
        stepsDao.upsert(step.copy(workspaceId = workspaceId))
    }

    suspend fun getStepById(
        id: String,
        token: WorkspaceToken = workspaceManager.current()
    ): JobStepEntity? = withContext(Dispatchers.IO) {
        if (!workspaceManager.isActive(token)) return@withContext null
        stepsDao.getStepById(token.workspace.id, id)
    }
}
