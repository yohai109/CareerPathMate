package com.yohai.careerpathmate.screens.createjob

import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.uimodels.SaveState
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
class CreateJobViewModelTest {

    private lateinit var dao: FakeJobsDao
    private lateinit var workspaceManager: WorkspaceManager
    private lateinit var viewModel: CreateJobViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dao = FakeJobsDao()
        workspaceManager = WorkspaceManager()
        viewModel = CreateJobViewModel(CreateJobRepo(dao, workspaceManager), workspaceManager)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun save_blankCompanyName_doesNotInsert() {
        viewModel.jobToCreate = viewModel.jobToCreate.copy(
            companyName = "   ",
            contactName = "",
            description = ""
        )

        viewModel.save()

        assertEquals(SaveState.Idle, viewModel.saveState.value)
        assertEquals(0, dao.saveCalls)
        assertTrue(dao.saved.isEmpty())
    }

    @Test
    fun save_trimsFieldsAndInsertsOnce() = runBlocking {
        viewModel.jobToCreate = viewModel.jobToCreate.copy(
            companyName = "  Acme Corp  ",
            contactName = "  Jane Doe  ",
            description = "  Great role  "
        )

        viewModel.save()
        awaitState(SaveState.Success)

        val saved = dao.saved.single()
        assertEquals("Acme Corp", saved.companyName)
        assertEquals("Jane Doe", saved.contactName)
        assertEquals("Great role", saved.description)
        assertEquals("Acme Corp", viewModel.jobToCreate.companyName)
        assertEquals(1, dao.saveCalls)
    }

    @Test
    fun save_repeatedTaps_insertsOnlyOnce() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        dao.gate = gate
        viewModel.jobToCreate = viewModel.jobToCreate.copy(
            companyName = "Acme",
            contactName = "",
            description = ""
        )

        viewModel.save()
        viewModel.save()
        viewModel.save()
        gate.complete(Unit)
        awaitState(SaveState.Success)

        assertEquals(1, dao.saveCalls)
        assertEquals(1, dao.saved.size)

        viewModel.save()
        assertEquals(1, dao.saveCalls)
    }

    @Test
    fun save_failure_isVisibleAndRetrySucceeds() = runBlocking {
        dao.failure = IOException("disk full")
        viewModel.jobToCreate = viewModel.jobToCreate.copy(
            companyName = "Acme",
            contactName = "",
            description = ""
        )

        viewModel.save()
        val failure = awaitState { it is SaveState.Failure }
        assertTrue(failure is SaveState.Failure)

        dao.failure = null
        viewModel.save()
        awaitState(SaveState.Success)

        assertEquals(2, dao.saveCalls)
        assertEquals(1, dao.saved.size)
        assertEquals("Acme", dao.saved.single().companyName)
    }

    @Test
    fun jobDisappearingWhileEditorIsOpen_marksRecordGoneAndBlocksSaving() = runBlocking {
        viewModel.setJobId("missing") {}
        assertTrue(withTimeout(5_000) { viewModel.recordGone.first { it } })

        viewModel.jobToCreate = viewModel.jobToCreate.copy(companyName = "Local draft")
        viewModel.save()

        assertEquals(SaveState.Idle, viewModel.saveState.value)
        assertEquals(0, dao.saveCalls)
    }

    private suspend fun awaitState(expected: SaveState): SaveState =
        withTimeout(5_000) { viewModel.saveState.first { it == expected } }

    private suspend fun awaitState(predicate: (SaveState) -> Boolean): SaveState =
        withTimeout(5_000) { viewModel.saveState.first(predicate) }

    private class FakeJobsDao : JobsDao() {
        val saved = mutableListOf<JobEntity>()
        var saveCalls = 0
        var failure: Throwable? = null
        var gate: CompletableDeferred<Unit>? = null

        override fun getAll(workspaceId: String): Flow<List<JobEntity>> = flowOf(saved.toList())

        override fun getById(workspaceId: String, id: String): Flow<JobEntity> =
            flowOf(saved.first { it.id == id })

        override fun observeById(workspaceId: String, id: String): Flow<JobEntity?> =
            flowOf(saved.firstOrNull { it.id == id })

        override suspend fun updateStatus(
            workspaceId: String,
            id: String,
            newStatus: JobStatus
        ) = Unit

        override suspend fun deleteById(workspaceId: String, id: String) {
            saved.removeAll { it.id == id }
        }

        override suspend fun countById(workspaceId: String, id: String): Int =
            saved.count { it.id == id }

        override suspend fun upsert(vararg obj: JobEntity) {
            saveCalls++
            gate?.await()
            failure?.let { throw it }
            saved.addAll(obj)
        }

        override suspend fun findExistingIdsAnywhere(ids: List<String>): List<String> = emptyList()
    }
}
