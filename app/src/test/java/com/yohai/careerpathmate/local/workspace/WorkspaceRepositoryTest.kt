package com.yohai.careerpathmate.local.workspace

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.screens.createjob.CreateJobRepo
import com.yohai.careerpathmate.screens.createstep.CreateStepRepo
import com.yohai.careerpathmate.screens.jobslist.JobListRepo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class WorkspaceRepositoryTest {

    @Test
    fun jobListFollowsTheActiveWorkspaceButNeverMergesRows() = runBlocking {
        val manager = WorkspaceManager()
        val dao = FakeJobsDao(
            mutableListOf(
                job("guest-job", Workspace.GUEST_ID),
                job("a-job", Workspace.account("account-a").id)
            )
        )
        val repo = JobListRepo(dao, manager)

        assertEquals(listOf("guest-job"), repo.allJobs.first().map { it.id })

        manager.openAccount("account-a")
        assertEquals(listOf("a-job"), repo.allJobs.first().map { it.id })

        manager.signOut()
        assertEquals(listOf("guest-job"), repo.allJobs.first().map { it.id })
    }

    @Test
    fun writeStartedInGuestIsScopedToGuestWhenAccountSwitchHappensInFlight() = runBlocking {
        val manager = WorkspaceManager()
        val dao = FakeJobsDao(mutableListOf())
        val repo = CreateJobRepo(dao, manager)
        val guestToken = manager.current()

        val save = async { repo.save(job("guest-job", Workspace.GUEST_ID), guestToken) }
        dao.started.await()
        manager.openAccount("account-a")
        dao.release.complete(Unit)
        save.await()

        assertEquals(Workspace.GUEST_ID, dao.saved.single().workspaceId)
        assertTrue(dao.saved.none { it.workspaceId == Workspace.account("account-a").id })
    }

    @Test
    fun staleWriteTokenIsRejectedInsteadOfMovingDataToTheNewWorkspace() = runBlocking {
        val manager = WorkspaceManager()
        val dao = FakeJobsDao(mutableListOf())
        val repo = CreateJobRepo(dao, manager)
        val guestToken = manager.current()

        manager.openAccount("account-a")

        val rejected = try {
            repo.save(job("guest-job", Workspace.GUEST_ID), guestToken)
            false
        } catch (_: StaleWorkspaceException) {
            true
        }

        assertTrue(rejected)
        assertTrue(dao.saved.isEmpty())
    }

    @Test
    fun stepCannotAttachToAParentJobFromAnotherWorkspace() = runBlocking {
        val manager = WorkspaceManager()
        val jobsDao = FakeJobsDao(
            mutableListOf(job("a-job", Workspace.account("account-a").id))
        )
        val stepsDao = FakeStepsDao()
        val repo = CreateStepRepo(stepsDao, jobsDao, manager)

        val rejected = try {
            repo.createStep(step("step-1", "a-job"))
            false
        } catch (_: IllegalArgumentException) {
            true
        }

        assertTrue(rejected)
        assertTrue(stepsDao.saved.isEmpty())
    }

    @Test
    fun stepCreatedForTheActiveAccountKeepsThatWorkspace() = runBlocking {
        val manager = WorkspaceManager()
        val account = manager.openAccount("account-a")
        val jobsDao = FakeJobsDao(mutableListOf(job("a-job", account.workspace.id)))
        val stepsDao = FakeStepsDao()
        val repo = CreateStepRepo(stepsDao, jobsDao, manager)

        repo.createStep(step("step-1", "a-job"), account)

        assertEquals(account.workspace.id, stepsDao.saved.single().workspaceId)
    }

    private fun job(id: String, workspaceId: String) = JobEntity(
        id = id,
        companyName = "Acme",
        contactName = "",
        description = "",
        workspaceId = workspaceId
    )

    private fun step(id: String, jobId: String) = JobStepEntity(
        id = id,
        date = Calendar.getInstance(),
        name = "Applied",
        status = StepStatus.Current,
        location = StepLocation.Remote,
        jobId = jobId
    )

    private class FakeJobsDao(
        val jobs: MutableList<JobEntity>
    ) : JobsDao() {
        val saved = mutableListOf<JobEntity>()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        override fun getAll(workspaceId: String): Flow<List<JobEntity>> =
            flowOf(jobs.filter { it.workspaceId == workspaceId })

        override fun getById(workspaceId: String, id: String): Flow<JobEntity> =
            flowOf(jobs.first { it.workspaceId == workspaceId && it.id == id })

        override fun observeById(workspaceId: String, id: String): Flow<JobEntity?> =
            flowOf(jobs.firstOrNull { it.workspaceId == workspaceId && it.id == id })

        override suspend fun updateStatus(
            workspaceId: String,
            id: String,
            newStatus: JobStatus
        ) = Unit

        override suspend fun upsert(vararg obj: JobEntity) {
            started.complete(Unit)
            release.await()
            saved.addAll(obj)
            jobs.addAll(obj)
        }

        override suspend fun deleteById(workspaceId: String, id: String) {
            jobs.removeAll { it.workspaceId == workspaceId && it.id == id }
        }

        override suspend fun countById(workspaceId: String, id: String): Int =
            jobs.count { it.workspaceId == workspaceId && it.id == id }

        override suspend fun findExistingIdsAnywhere(ids: List<String>): List<String> = emptyList()
    }

    private class FakeStepsDao : StepsDao() {
        val saved = mutableListOf<JobStepEntity>()

        override fun getStepsForJobId(
            workspaceId: String,
            jobId: String
        ): Flow<List<JobStepEntity>> =
            flowOf(saved.filter { it.workspaceId == workspaceId && it.jobId == jobId })

        override suspend fun updateStatus(
            workspaceId: String,
            id: String,
            newStatus: StepStatus
        ) = Unit

        override suspend fun getStepById(workspaceId: String, id: String): JobStepEntity =
            saved.first { it.workspaceId == workspaceId && it.id == id }

        override fun observeStepById(workspaceId: String, id: String): Flow<JobStepEntity?> =
            flowOf(saved.firstOrNull { it.workspaceId == workspaceId && it.id == id })

        override suspend fun upsert(vararg obj: JobStepEntity) {
            saved.addAll(obj)
        }

        override suspend fun deleteById(workspaceId: String, id: String) {
            saved.removeAll { it.workspaceId == workspaceId && it.id == id }
        }

        override suspend fun findExistingIdsAnywhere(ids: List<String>): List<String> = emptyList()
    }
}
