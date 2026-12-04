package com.yohai.careerpathmate.screens.jobslist

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStatus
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

@OptIn(ExperimentalCoroutinesApi::class)
class JobListViewModelTest {

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun deleteJobWithUndo_hidesJobAndUndoRestoresIt() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val job = JobEntity(
            id = "job-1",
            companyName = "Acme",
            contactName = "",
            description = ""
        )
        val viewModel = JobListViewModel(JobListRepo(FakeJobsDao(listOf(job))))

        assertEquals(listOf("job-1"), viewModel.jobs.first().map { it.id })

        viewModel.deleteJobWithUndo(job.id, job.companyName)

        assertEquals(emptyList<String>(), viewModel.jobs.first().map { it.id })
        assertEquals("job-1", viewModel.pendingDeletion.value?.id)

        viewModel.undoPendingDeletion()

        assertEquals(listOf("job-1"), viewModel.jobs.first().map { it.id })
        assertEquals(null, viewModel.pendingDeletion.value)
    }

    private class FakeJobsDao(private val jobs: List<JobEntity>) : JobsDao() {
        override fun getAll(): Flow<List<JobEntity>> = flowOf(jobs)

        override fun getById(id: String): Flow<JobEntity> = flowOf(jobs.first { it.id == id })

        override suspend fun updateStatus(id: String, newStatus: JobStatus) = Unit

        override suspend fun upsert(vararg obj: JobEntity) = Unit

        override suspend fun delete(vararg obj: JobEntity) = Unit
    }
}
