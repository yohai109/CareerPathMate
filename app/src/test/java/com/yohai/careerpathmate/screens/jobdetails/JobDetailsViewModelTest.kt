package com.yohai.careerpathmate.screens.jobdetails

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.screens.createstep.CreateStepRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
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
        val step = JobStepEntity(
            id = "step-1",
            date = Calendar.getInstance(),
            name = "Send application",
            status = StepStatus.Current,
            location = StepLocation.Remote,
            jobId = "job-1"
        )
        val stepsDao = FakeStepsDao(listOf(step))
        val viewModel = JobDetailsViewModel(
            JobDetailsRepo(FakeJobsDao(), stepsDao),
            CreateStepRepo(stepsDao)
        )
        viewModel.jobId = "job-1"

        assertEquals(listOf("step-1"), viewModel.steps().first().map { it.id })

        viewModel.deleteStepWithUndo(step.id, step.name)

        assertEquals(emptyList<String>(), viewModel.steps().first().map { it.id })
        assertEquals("step-1", viewModel.pendingStepDeletion.value?.id)

        viewModel.undoPendingStepDeletion()

        assertEquals(listOf("step-1"), viewModel.steps().first().map { it.id })
        assertEquals(null, viewModel.pendingStepDeletion.value)
    }

    private class FakeJobsDao : JobsDao() {
        override fun getAll(): Flow<List<JobEntity>> = flowOf(emptyList())

        override fun getById(id: String): Flow<JobEntity> =
            flowOf(JobEntity(id = id, companyName = "", contactName = "", description = ""))

        override suspend fun updateStatus(id: String, newStatus: JobStatus) = Unit

        override suspend fun upsert(vararg obj: JobEntity) = Unit

        override suspend fun delete(vararg obj: JobEntity) = Unit
    }

    private class FakeStepsDao(private val steps: List<JobStepEntity>) : StepsDao() {
        override fun getStepsForJobId(jobId: String): Flow<List<JobStepEntity>> =
            flowOf(steps.filter { it.jobId == jobId })

        override suspend fun updateStatus(id: String, newStatus: StepStatus) = Unit

        override suspend fun getStepById(id: String): JobStepEntity = steps.first { it.id == id }

        override suspend fun upsert(vararg obj: JobStepEntity) = Unit

        override suspend fun delete(vararg obj: JobStepEntity) = Unit
    }
}
