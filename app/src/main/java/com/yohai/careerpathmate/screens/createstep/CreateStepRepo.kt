package com.yohai.careerpathmate.screens.createstep

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.local.workspace.WorkspaceToken
import com.yohai.careerpathmate.sync.DirectTrackerWriter
import com.yohai.careerpathmate.sync.TrackerWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import javax.inject.Inject

class CreateStepRepo @Inject constructor(
    private val stepsDao: StepsDao,
    private val jobsDao: JobsDao,
    private val workspaceManager: WorkspaceManager,
    private val writer: TrackerWriter
) {
    constructor(
        stepsDao: StepsDao,
        jobsDao: JobsDao,
        workspaceManager: WorkspaceManager
    ) : this(
        stepsDao,
        jobsDao,
        workspaceManager,
        DirectTrackerWriter(
            jobsDao = jobsDao,
            stepsDao = stepsDao,
            workspaceManager = workspaceManager
        )
    )

    suspend fun createStep(
        step: JobStepEntity,
        token: WorkspaceToken = workspaceManager.current()
    ) = withContext(Dispatchers.IO) {
        workspaceManager.requireActive(token)
        val workspaceId = token.workspace.id
        require(jobsDao.countById(workspaceId, step.jobId) > 0) {
            "The parent job does not belong to the active workspace"
        }
        writer.createStep(step.copy(workspaceId = workspaceId), token)
    }

    suspend fun getStepById(
        id: String,
        token: WorkspaceToken = workspaceManager.current()
    ): JobStepEntity? = withContext(Dispatchers.IO) {
        if (!workspaceManager.isActive(token)) return@withContext null
        stepsDao.getStepById(token.workspace.id, id)
    }

    fun observeStepById(
        id: String,
        token: WorkspaceToken = workspaceManager.current()
    ): Flow<JobStepEntity?> = stepsDao.observeStepById(token.workspace.id, id)
}
