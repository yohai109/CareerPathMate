package com.yohai.careerpathmate.screens.jobdetails

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.screens.createstep.CreateStepRepo
import com.yohai.careerpathmate.uimodels.JobDetailsUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.util.Calendar

@OptIn(ExperimentalCoroutinesApi::class)
class JobDetailsViewModelTest {

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun deleteStepWithUndo_hidesStepAndUndoRestoresIt() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val step = step("step-1")
        val stepsDao = FakeStepsDao(listOf(step))
        val viewModel = viewModel(stepsDao)

        assertEquals(listOf("step-1"), viewModel.awaitContent().steps.map { it.id })

        viewModel.deleteStepWithUndo(step.id, step.name)

        assertEquals(
            emptyList<String>(),
            withTimeout(5_000) {
                viewModel.uiState.first {
                    it is JobDetailsUiState.Content && it.steps.isEmpty()
                } as JobDetailsUiState.Content
            }.steps.map { it.id }
        )
        assertEquals("step-1", viewModel.pendingStepDeletion.value?.id)

        viewModel.undoPendingStepDeletion()

        assertEquals(listOf("step-1"), viewModel.awaitContent().steps.map { it.id })
        assertEquals(null, viewModel.pendingStepDeletion.value)
    }

    @Test
    fun createStep_usesTheLocalizedDefaultName() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val stepsDao = FakeStepsDao(emptyList())
        val viewModel = viewModel(stepsDao)

        viewModel.createStep()

        val created = withContext(Dispatchers.Default) {
            withTimeout(5_000) { stepsDao.lastUpsert.await() }
        }
        assertEquals(AUTO_CREATED_STEP_NAME, created.name)
    }

    @Test
    fun jobWithoutSteps_isContentWithEmptySteps() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = viewModel(FakeStepsDao(emptyList()))

        val content = viewModel.awaitContent()

        assertEquals("job-1", content.job.id)
        assertEquals(emptyList<String>(), content.steps.map { it.id })
    }

    @Test
    fun jobDisappearingWhileDetailsAreOpen_showsRecordGoneInsteadOfLoadingForever() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val workspaceManager = WorkspaceManager()
        val jobsDao = FakeJobsDao().apply { jobMissing = true }
        val stepsDao = FakeStepsDao(emptyList())
        val viewModel = JobDetailsViewModel(
            JobDetailsRepo(jobsDao, stepsDao, workspaceManager),
            CreateStepRepo(stepsDao, FakeJobsDao(), workspaceManager),
            workspaceManager,
            AUTO_CREATED_STEP_NAME
        )
        viewModel.jobId = "job-1"

        assertEquals(
            JobDetailsUiState.RecordGone,
            withTimeout(5_000) {
                viewModel.uiState.first { it == JobDetailsUiState.RecordGone }
            }
        )
    }

    @Test
    fun whileFirstRoomEmissionIsPending_showsLoading() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        val jobsDao = FakeJobsDao().apply { this.gate = gate }
        val workspaceManager = WorkspaceManager()
        val stepsDao = FakeStepsDao(emptyList())
        val viewModel = JobDetailsViewModel(
            JobDetailsRepo(jobsDao, stepsDao, workspaceManager),
            CreateStepRepo(stepsDao, FakeJobsDao(), workspaceManager),
            workspaceManager,
            AUTO_CREATED_STEP_NAME
        )
        viewModel.jobId = "job-1"

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        runCurrent()

        assertEquals(JobDetailsUiState.Loading, viewModel.uiState.value)

        gate.complete(Unit)
        runCurrent()

        assertEquals("job-1", viewModel.awaitContent().job.id)
    }

    @Test
    fun databaseFailure_showsErrorAndRetryRecovers() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val jobsDao = FakeJobsDao().apply {
            failure = IOException("database unavailable")
        }
        val workspaceManager = WorkspaceManager()
        val stepsDao = FakeStepsDao(emptyList())
        val viewModel = JobDetailsViewModel(
            JobDetailsRepo(jobsDao, stepsDao, workspaceManager),
            CreateStepRepo(stepsDao, FakeJobsDao(), workspaceManager),
            workspaceManager,
            AUTO_CREATED_STEP_NAME
        )
        viewModel.jobId = "job-1"

        assertEquals(
            JobDetailsUiState.Error,
            withTimeout(5_000) { viewModel.uiState.first { it == JobDetailsUiState.Error } }
        )

        jobsDao.failure = null
        viewModel.retry()

        assertEquals("job-1", viewModel.awaitContent().job.id)
    }

    private fun viewModel(stepsDao: FakeStepsDao): JobDetailsViewModel {
        val workspaceManager = WorkspaceManager()
        return JobDetailsViewModel(
            JobDetailsRepo(FakeJobsDao(), stepsDao, workspaceManager),
            CreateStepRepo(stepsDao, FakeJobsDao(), workspaceManager),
            workspaceManager,
            AUTO_CREATED_STEP_NAME
        ).apply {
            jobId = "job-1"
        }
    }

    private suspend fun JobDetailsViewModel.awaitContent(): JobDetailsUiState.Content =
        withTimeout(5_000) {
            uiState.first { it is JobDetailsUiState.Content } as JobDetailsUiState.Content
        }

    private fun step(id: String) = JobStepEntity(
        id = id,
        date = Calendar.getInstance(),
        name = "Send application",
        status = StepStatus.Current,
        location = StepLocation.Remote,
        jobId = "job-1"
    )

    private class FakeJobsDao : JobsDao() {
        var failure: Throwable? = null
        var gate: CompletableDeferred<Unit>? = null

        override fun getAll(workspaceId: String): Flow<List<JobEntity>> = flow { emit(emptyList()) }

        override fun getById(workspaceId: String, id: String): Flow<JobEntity> = flow {
            gate?.await()
            failure?.let { throw it }
            emit(JobEntity(id = id, companyName = "Acme", contactName = "", description = ""))
        }

        var observeGate: CompletableDeferred<Unit>? = null
        var observeJob: JobEntity? = null
        var jobMissing = false

        override fun observeById(workspaceId: String, id: String): Flow<JobEntity?> = flow {
            (observeGate ?: gate)?.await()
            failure?.let { throw it }
            emit(
                if (jobMissing) {
                    null
                } else {
                    observeJob ?: JobEntity(
                        id = id,
                        companyName = "Acme",
                        contactName = "",
                        description = ""
                    )
                }
            )
        }

        override suspend fun updateStatus(
            workspaceId: String,
            id: String,
            newStatus: JobStatus
        ) = Unit

        override suspend fun upsert(vararg obj: JobEntity) = Unit

        override suspend fun deleteById(workspaceId: String, id: String) = Unit

        override suspend fun countById(workspaceId: String, id: String): Int = 1

        override suspend fun findExistingIdsAnywhere(ids: List<String>): List<String> = emptyList()
    }

    private class FakeStepsDao(private val steps: List<JobStepEntity>) : StepsDao() {
        val lastUpsert = CompletableDeferred<JobStepEntity>()

        override fun getStepsForJobId(
            workspaceId: String,
            jobId: String
        ): Flow<List<JobStepEntity>> = flow {
            emit(steps.filter { it.jobId == jobId })
        }

        override suspend fun updateStatus(
            workspaceId: String,
            id: String,
            newStatus: StepStatus
        ) = Unit

        override suspend fun getStepById(workspaceId: String, id: String): JobStepEntity =
            steps.first { it.id == id }

        override fun observeStepById(workspaceId: String, id: String): Flow<JobStepEntity?> =
            flow { emit(steps.firstOrNull { it.id == id }) }

        override suspend fun upsert(vararg obj: JobStepEntity) {
            if (!lastUpsert.isCompleted) lastUpsert.complete(obj.first())
        }

        override suspend fun deleteById(workspaceId: String, id: String) = Unit

        override suspend fun findExistingIdsAnywhere(ids: List<String>): List<String> = emptyList()
    }

    private companion object {
        const val AUTO_CREATED_STEP_NAME = "Auto-created step"
    }
}
