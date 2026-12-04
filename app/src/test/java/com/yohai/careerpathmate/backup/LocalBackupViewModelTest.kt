package com.yohai.careerpathmate.backup

import android.net.Uri
import com.yohai.careerpathmate.local.model.JobLocation
import com.yohai.careerpathmate.local.model.JobStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalBackupViewModelTest {

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun validFileShowsExplicitConfirmationCounts() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeLocalBackupService()
        val viewModel = LocalBackupViewModel(service, FakeFileStore(validJson()))
        runCurrent()

        viewModel.importFrom(BACKUP_URI)
        runCurrent()

        assertEquals(1, viewModel.state.value.pendingJobCount)
        assertEquals(2, viewModel.state.value.pendingStepCount)
        assertEquals(1, viewModel.state.value.pendingRestore?.jobCount)
        assertNull(viewModel.state.value.message)
    }

    @Test
    fun collisionStopsBeforeConfirmationAndReportsCounts() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeLocalBackupService()
        service.previewResult = LocalBackupPreview(
            jobCount = 1,
            stepCount = 2,
            conflictingJobs = 1,
            conflictingSteps = 0
        )
        val viewModel = LocalBackupViewModel(service, FakeFileStore(validJson()))
        runCurrent()

        viewModel.importFrom(BACKUP_URI)
        runCurrent()

        assertNull(viewModel.state.value.pendingRestore)
        assertEquals(LocalBackupMessage.Collision, viewModel.state.value.message)
        assertTrue(viewModel.state.value.messageIsError)
        assertEquals(1, viewModel.state.value.conflictingJobCount)
    }

    @Test
    fun unsupportedVersionShowsVersionFailure() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeLocalBackupService()
        val json = validJson().replace("\"version\": 1", "\"version\": 99")
        val viewModel = LocalBackupViewModel(service, FakeFileStore(json))
        runCurrent()

        viewModel.importFrom(BACKUP_URI)
        runCurrent()

        assertEquals(LocalBackupMessage.UnsupportedVersion, viewModel.state.value.message)
        assertTrue(viewModel.state.value.messageIsError)
        assertNull(viewModel.state.value.pendingRestore)
    }

    @Test
    fun confirmedRestoreReportsSuccessAndRefreshesCounts() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeLocalBackupService()
        service.summaryResult = LocalBackupSummary(
            jobCount = 0,
            stepCount = 0,
            workspaceIsGuest = false
        )
        service.restoreResult = LocalBackupRestoreResult.Success(
            jobCount = 1,
            stepCount = 2,
            workspaceIsGuest = false
        )
        val viewModel = LocalBackupViewModel(service, FakeFileStore(validJson()))
        runCurrent()
        viewModel.importFrom(BACKUP_URI)
        runCurrent()

        viewModel.confirmRestore()
        runCurrent()

        assertEquals(LocalBackupMessage.ImportSucceeded, viewModel.state.value.message)
        assertEquals(1, viewModel.state.value.messageJobCount)
        assertEquals(2, viewModel.state.value.messageStepCount)
        assertNull(viewModel.state.value.pendingRestore)
    }

    @Test
    fun exportWritesTheServiceFileToTheChosenUri() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeLocalBackupService()
        service.exportResult = LocalBackupExport(
            json = "{\"format\":\"careerpathmate.local-backup\"}",
            jobCount = 3,
            stepCount = 4
        )
        val store = FakeFileStore("")
        val viewModel = LocalBackupViewModel(service, store)
        runCurrent()

        viewModel.exportTo(BACKUP_URI)
        runCurrent()

        assertEquals(service.exportResult.json, store.written)
        assertEquals(LocalBackupMessage.ExportSucceeded, viewModel.state.value.message)
        assertEquals(3, viewModel.state.value.jobCount)
        assertEquals(4, viewModel.state.value.stepCount)
    }

    private fun validJson() = LocalBackupCodec.encode(
        LocalBackupDocument(
            jobs = listOf(
                LocalBackupJob(
                    id = "job-1",
                    companyName = "Acme",
                    contactName = "Pat",
                    description = "Role",
                    status = JobStatus.OnGoing,
                    location = JobLocation.Hybrid
                )
            ),
            steps = listOf(
                LocalBackupStep(
                    id = "step-1",
                    jobId = "job-1",
                    date = null,
                    name = "Applied",
                    status = com.yohai.careerpathmate.local.model.StepStatus.Done,
                    location = com.yohai.careerpathmate.local.model.StepLocation.Remote
                ),
                LocalBackupStep(
                    id = "step-2",
                    jobId = "job-1",
                    date = null,
                    name = "Interview",
                    status = com.yohai.careerpathmate.local.model.StepStatus.Future,
                    location = com.yohai.careerpathmate.local.model.StepLocation.OnSite
                )
            )
        )
    )

    private class FakeLocalBackupService : LocalBackupService {
        var summaryResult = LocalBackupSummary(
            jobCount = 1,
            stepCount = 2,
            workspaceIsGuest = true
        )
        var exportResult = LocalBackupExport(json = "{}", jobCount = 0, stepCount = 0)
        var previewResult = LocalBackupPreview(
            jobCount = 1,
            stepCount = 2,
            conflictingJobs = 0,
            conflictingSteps = 0
        )
        var restoreResult: LocalBackupRestoreResult = LocalBackupRestoreResult.Success(
            jobCount = 1,
            stepCount = 2,
            workspaceIsGuest = true
        )

        override suspend fun summary() = summaryResult
        override suspend fun export() = exportResult
        override suspend fun preview(document: LocalBackupDocument) = previewResult
        override suspend fun restore(document: LocalBackupDocument) = restoreResult
    }

    private class FakeFileStore(var text: String) : LocalBackupFileStore {
        var written: String? = null

        override suspend fun read(uri: Uri): String = text

        override suspend fun write(uri: Uri, text: String) {
            written = text
            this@FakeFileStore.text = text
        }
    }

    private companion object {
        val BACKUP_URI: Uri = Uri.parse("content://test/careerpathmate-backup.json")
    }
}
