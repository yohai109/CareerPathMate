package com.yohai.careerpathmate.screens.jobslist

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.uimodels.JobListUiState
import com.yohai.careerpathmate.uimodels.JobUiStatus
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
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class JobListViewModelTest {

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun deleteJobWithUndo_hidesJobAndUndoRestoresIt() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val job = job("job-1")
        val viewModel = viewModel(FakeJobsDao(listOf(job)))

        assertEquals(listOf("job-1"), viewModel.awaitContent().jobs.map { it.id })

        viewModel.deleteJobWithUndo(job.id, job.companyName)

        assertEquals(
            JobListUiState.Empty,
            withTimeout(5_000) { viewModel.uiState.first { it == JobListUiState.Empty } }
        )
        assertEquals("job-1", viewModel.pendingDeletion.value?.id)

        viewModel.undoPendingDeletion()

        assertEquals(listOf("job-1"), viewModel.awaitContent().jobs.map { it.id })
        assertEquals(null, viewModel.pendingDeletion.value)
    }

    @Test
    fun workspaceSwitch_showsOnlyTheNewWorkspaceAndDropsPendingDelete() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val workspaceManager = WorkspaceManager()
        val guestJob = job("guest-job")
        val accountJob = job(
            "account-job",
            Workspace.account("account-a").id
        )
        val dao = FakeJobsDao(listOf(guestJob, accountJob))
        val viewModel = JobListViewModel(
            JobListRepo(dao, workspaceManager),
            workspaceManager
        )

        assertEquals(listOf("guest-job"), viewModel.awaitContent().jobs.map { it.id })
        viewModel.deleteJobWithUndo(guestJob.id, guestJob.companyName)
        assertEquals(guestJob.id, viewModel.pendingDeletion.value?.id)

        workspaceManager.openAccount("account-a")

        assertEquals(listOf("account-job"), viewModel.awaitContent().jobs.map { it.id })
        assertEquals(null, viewModel.pendingDeletion.value)
    }

    @Test
    fun noJobs_showsEmptyState() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = viewModel(FakeJobsDao(emptyList()))

        assertEquals(
            JobListUiState.Empty,
            withTimeout(5_000) { viewModel.uiState.first { it == JobListUiState.Empty } }
        )
    }

    @Test
    fun filtersWithNoMatches_showFilteredEmptyAndClearFiltersRestoresJobs() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = viewModel(FakeJobsDao(listOf(job("job-1"))))
        assertEquals(listOf("job-1"), viewModel.awaitContent().jobs.map { it.id })

        viewModel.setSearchTerm("does not exist")

        assertEquals(
            JobListUiState.FilteredEmpty,
            withTimeout(5_000) {
                viewModel.uiState.first { it == JobListUiState.FilteredEmpty }
            }
        )

        viewModel.clearFilters()

        assertEquals(listOf("job-1"), viewModel.awaitContent().jobs.map { it.id })
    }

    @Test
    fun statusFilterWithNoMatches_showsFilteredEmptyAndClearFiltersRestoresJobs() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = viewModel(FakeJobsDao(listOf(job("job-1"))))
        assertEquals(listOf("job-1"), viewModel.awaitContent().jobs.map { it.id })

        viewModel.toggleStatusFilter(JobUiStatus.Old)

        assertEquals(
            JobListUiState.FilteredEmpty,
            withTimeout(5_000) {
                viewModel.uiState.first { it == JobListUiState.FilteredEmpty }
            }
        )

        viewModel.clearFilters()

        assertTrue(viewModel.isFiltered(JobUiStatus.Old).not())
        assertEquals(listOf("job-1"), viewModel.awaitContent().jobs.map { it.id })
    }

    @Test
    fun whileFirstRoomEmissionIsPending_showsLoading() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        val dao = FakeJobsDao(listOf(job("job-1"))).apply { this.gate = gate }
        val viewModel = viewModel(dao)

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        runCurrent()

        assertEquals(JobListUiState.Loading, viewModel.uiState.value)

        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf("job-1"), viewModel.awaitContent().jobs.map { it.id })
    }

    @Test
    fun databaseFailure_showsErrorAndRetryRecovers() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val dao = FakeJobsDao(listOf(job("job-1"))).apply {
            failure = IOException("database unavailable")
        }
        val viewModel = viewModel(dao)

        assertEquals(
            JobListUiState.Error,
            withTimeout(5_000) { viewModel.uiState.first { it == JobListUiState.Error } }
        )

        dao.failure = null
        viewModel.retry()

        assertEquals(listOf("job-1"), viewModel.awaitContent().jobs.map { it.id })
    }

    private fun viewModel(dao: JobsDao): JobListViewModel {
        val workspaceManager = WorkspaceManager()
        return JobListViewModel(JobListRepo(dao, workspaceManager), workspaceManager)
    }

    private suspend fun JobListViewModel.awaitContent(): JobListUiState.Content =
        withTimeout(5_000) {
            uiState.first { it is JobListUiState.Content } as JobListUiState.Content
        }

    private fun job(id: String, workspaceId: String = Workspace.GUEST_ID) = JobEntity(
        id = id,
        companyName = "Acme",
        contactName = "",
        description = "",
        workspaceId = workspaceId
    )

    private class FakeJobsDao(private val jobs: List<JobEntity>) : JobsDao() {
        var failure: Throwable? = null
        var gate: CompletableDeferred<Unit>? = null

        override fun getAll(workspaceId: String): Flow<List<JobEntity>> = flow {
            gate?.await()
            failure?.let { throw it }
            emit(jobs.filter { it.workspaceId == workspaceId })
        }

        override fun getById(workspaceId: String, id: String): Flow<JobEntity> =
            flowOfJob(workspaceId, id)

        override fun observeById(workspaceId: String, id: String): Flow<JobEntity?> = flow {
            failure?.let { throw it }
            emit(jobs.firstOrNull { it.id == id && it.workspaceId == workspaceId })
        }

        private fun flowOfJob(workspaceId: String, id: String): Flow<JobEntity> = flow {
            failure?.let { throw it }
            emit(jobs.first { it.id == id && it.workspaceId == workspaceId })
        }

        override suspend fun updateStatus(
            workspaceId: String,
            id: String,
            newStatus: JobStatus
        ) = Unit

        override suspend fun upsert(vararg obj: JobEntity) = Unit

        override suspend fun deleteById(workspaceId: String, id: String) = Unit

        override suspend fun countById(workspaceId: String, id: String): Int =
            jobs.count { it.id == id && it.workspaceId == workspaceId }

        override suspend fun findExistingIdsAnywhere(ids: List<String>): List<String> = emptyList()
    }
}
