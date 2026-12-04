package com.yohai.careerpathmate.screens.createstep

import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepStatus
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
    private lateinit var viewModel: CreateJobStepViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dao = FakeStepsDao()
        viewModel = CreateJobStepViewModel(CreateStepRepo(dao))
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

    private suspend fun awaitState(expected: SaveState): SaveState =
        withTimeout(5_000) { viewModel.saveState.first { it == expected } }

    private suspend fun awaitState(predicate: (SaveState) -> Boolean): SaveState =
        withTimeout(5_000) { viewModel.saveState.first(predicate) }

    private class FakeStepsDao : StepsDao() {
        val saved = mutableListOf<JobStepEntity>()
        var saveCalls = 0
        var failure: Throwable? = null
        var gate: CompletableDeferred<Unit>? = null

        override fun getStepsForJobId(jobId: String): Flow<List<JobStepEntity>> =
            flowOf(saved.filter { it.jobId == jobId })

        override suspend fun updateStatus(id: String, newStatus: StepStatus) = Unit

        override suspend fun getStepById(id: String): JobStepEntity =
            saved.first { it.id == id }

        override suspend fun upsert(vararg obj: JobStepEntity) {
            saveCalls++
            gate?.await()
            failure?.let { throw it }
            saved.addAll(obj)
        }

        override suspend fun delete(vararg obj: JobStepEntity) {
            saved.removeAll(obj.toSet())
        }
    }
}
