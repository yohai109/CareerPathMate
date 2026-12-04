package com.yohai.careerpathmate.screens.jobdetails

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.local.workspace.WorkspaceToken
import com.yohai.careerpathmate.uimodels.StepStatusUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import javax.inject.Inject

class JobDetailsRepo @Inject constructor(
    private val jobsDao: JobsDao,
    private val stepsDao: StepsDao,
    private val workspaceManager: WorkspaceManager
) {
    /**
     * Binds the job to the workspace that was active when the details screen opened. If the
     * user switches accounts, this flow keeps pointing at the original workspace and cannot
     * surface a same-id job from the newly active one.
     */
    fun currJob(
        id: String,
        token: WorkspaceToken = workspaceManager.current()
    ): Flow<JobEntity> = jobsDao.getById(token.workspace.id, id)

    fun steps(id: String, token: WorkspaceToken = workspaceManager.current()) =
        stepsDao.getStepsForJobId(token.workspace.id, id)

    suspend fun setStepStatus(id: String, newStatus: StepStatusUi): Boolean =
        withContext(Dispatchers.IO) {
            val token = workspaceManager.current()
            if (!workspaceManager.isActive(token)) return@withContext false
            stepsDao.updateStatus(token.workspace.id, id, StepStatus.fromStepStatusUi(newStatus))
            true
        }

    suspend fun deleteStep(id: String) = withContext(Dispatchers.IO) {
        val token = workspaceManager.current()
        if (!workspaceManager.isActive(token)) return@withContext
        stepsDao.deleteById(token.workspace.id, id)
    }
}
