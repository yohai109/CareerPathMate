package com.yohai.careerpathmate.screens.createstep

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.uimodels.SaveState
import com.yohai.careerpathmate.uimodels.StepLocationUi
import com.yohai.careerpathmate.uimodels.StepStatusUi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class CreateJobStepViewModelTest {

    private lateinit var dao: FakeStepsDao
    private lateinit var jobsDao: FakeJobsDao
    private lateinit var workspaceManager: WorkspaceManager
    private lateinit var viewModel: CreateJobStepViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dao = FakeStepsDao()
        jobsDao = FakeJobsDao()
        workspaceManager = WorkspaceManager()
        viewModel = CreateJobStepViewModel(
            CreateStepRepo(dao, jobsDao, workspaceManager),
            workspaceManager
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun saveStep_blankDescription_doesNotInsert() {
        viewModel.newStep = viewModel.newStep.copy(
            name = "   ",
            jobId = "job-1"
        )

        viewModel.saveStep()

        assertEquals(SaveState.Idle, viewModel.saveState.value)
        assertEquals(0, dao.saveCalls)
        assertTrue(dao.saved.isEmpty())
    }

    @Test
    fun saveStep_trimsDescriptionAndInsertsOnce() = runBlocking {
        viewModel.newStep = viewModel.newStep.copy(
            name = "  Sent application  ",
            status = StepStatusUi.Done,
            location = StepLocationUi.OnSite,
            jobId = "job-1"
        )

        viewModel.saveStep()
        awaitState(SaveState.Success)

        val saved = dao.saved.single()
        assertEquals("Sent application", saved.name)
        assertEquals(StepStatus.Done, saved.status)
        assertEquals("job-1", saved.jobId)
        assertEquals("Sent application", viewModel.newStep.name)
        assertEquals(1, dao.saveCalls)
    }

    @Test
    fun saveStep_repeatedTaps_insertsOnlyOnce() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        dao.gate = gate
        viewModel.newStep = viewModel.newStep.copy(name = "Applied", jobId = "job-1")

        viewModel.saveStep()
        viewModel.saveStep()
        viewModel.saveStep()
        gate.complete(Unit)
        awaitState(SaveState.Success)

        assertEquals(1, dao.saveCalls)
        assertEquals(1, dao.saved.size)

        viewModel.saveStep()
        assertEquals(1, dao.saveCalls)
    }

    @Test
    fun saveStep_failure_isVisibleAndRetrySucceeds() = runBlocking {
        dao.failure = IOException("database unavailable")
        viewModel.newStep = viewModel.newStep.copy(name = "Applied", jobId = "job-1")

        viewModel.saveStep()
        val failure = awaitState { it is SaveState.Failure }
        assertTrue(failure is SaveState.Failure)

        dao.failure = null
        viewModel.saveStep()
        awaitState(SaveState.Success)

        assertEquals(2, dao.saveCalls)
        assertEquals(1, dao.saved.size)
        assertEquals("Applied", dao.saved.single().name)
    }

    @Test
    fun stepDisappearingWhileEditorIsOpen_marksRecordGoneAndBlocksSaving() = runBlocking {
        viewModel.setStepId("missing") {}
        assertTrue(withTimeout(5_000) { viewModel.recordGone.first { it } })

        viewModel.newStep = viewModel.newStep.copy(name = "Local draft", jobId = "job-1")
        viewModel.saveStep()

        assertEquals(SaveState.Idle, viewModel.saveState.value)
        assertEquals(0, dao.saveCalls)
    }

    private suspend fun awaitState(expected: SaveState): SaveState =
        withTimeout(5_000) { viewModel.saveState.first { it == expected } }

    private suspend fun awaitState(predicate: (SaveState) -> Boolean): SaveState =
        withTimeout(5_000) { viewModel.saveState.first(predicate) }

    private class FakeStepsDao : StepsDao() {
        val saved = mutableListOf<JobStepEntity>()
        var saveCalls = 0
        var failure: Throwable? = null
        var gate: CompletableDeferred<Unit>? = null

        override fun getStepsForJobId(
            workspaceId: String,
            jobId: String
        ): Flow<List<JobStepEntity>> = flowOf(saved.filter { it.jobId == jobId })

        override suspend fun updateStatus(
            workspaceId: String,
            id: String,
            newStatus: StepStatus
        ) = Unit

        override suspend fun getStepById(workspaceId: String, id: String): JobStepEntity =
            saved.first { it.id == id }

        override fun observeStepById(workspaceId: String, id: String): Flow<JobStepEntity?> =
            flowOf(saved.firstOrNull { it.id == id })

        override suspend fun deleteById(workspaceId: String, id: String) {
            saved.removeAll { it.id == id }
        }

        override suspend fun upsert(vararg obj: JobStepEntity) {
            saveCalls++
            gate?.await()
            failure?.let { throw it }
            saved.addAll(obj)
        }

        override suspend fun findExistingIdsAnywhere(ids: List<String>): List<String> = emptyList()

    }

    private class FakeJobsDao : JobsDao() {
        override fun getAll(workspaceId: String): Flow<List<JobEntity>> = flowOf(emptyList())

        override fun getById(workspaceId: String, id: String): Flow<JobEntity> =
            flowOf(JobEntity(id = id, companyName = "Acme", contactName = "", description = ""))

        override fun observeById(workspaceId: String, id: String): Flow<JobEntity?> =
            flowOf(JobEntity(id = id, companyName = "Acme", contactName = "", description = ""))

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
}
