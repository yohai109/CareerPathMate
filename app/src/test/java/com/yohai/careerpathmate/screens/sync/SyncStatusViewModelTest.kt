package com.yohai.careerpathmate.screens.sync

import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.sync.ConflictResolutionResult
import com.yohai.careerpathmate.sync.SyncConflictChoice
import com.yohai.careerpathmate.sync.SyncConflictDetail
import com.yohai.careerpathmate.sync.SyncConflictField
import com.yohai.careerpathmate.sync.SyncConflictSummary
import com.yohai.careerpathmate.sync.SyncOverallStatus
import com.yohai.careerpathmate.sync.SyncQueueItem
import com.yohai.careerpathmate.sync.SyncStatusRepository
import com.yohai.careerpathmate.sync.SyncStatusUiState
import com.yohai.careerpathmate.sync.SyncUserMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SyncStatusViewModelTest {

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun guestStateStaysHiddenAndSyncNowReportsNotSignedIn() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeSyncStatusRepository(
            initial = SyncStatusUiState(),
            syncResult = SyncUserMessage.NotSignedIn
        )
        val viewModel = SyncStatusViewModel(repository)

        assertFalse(viewModel.state.value.visible)

        viewModel.syncNow()
        assertEquals(
            SyncUserMessage.NotSignedIn,
            withTimeout(5_000) { viewModel.message.first { it != null } }
        )
    }

    @Test
    fun pendingFailureAndConflictCountsDriveTheOverallStatus() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeSyncStatusRepository(
            initial = SyncStatusUiState(
                overall = SyncOverallStatus.Conflict,
                lastSuccessAt = 100,
                pending = listOf(
                    SyncQueueItem(SyncEntityType.Job, "job-1", null, "Acme")
                ),
                failures = listOf(
                    SyncQueueItem(
                        SyncEntityType.Step,
                        "step-1",
                        "job-1",
                        "Applied",
                        "invalid_step_date"
                    )
                ),
                conflicts = listOf(
                    SyncConflictSummary(
                        SyncEntityType.Job,
                        "job-2",
                        null,
                        "Globex",
                        fieldCount = 1,
                        serverDeleted = false,
                        serverRevision = 2,
                        updatedAt = 10
                    )
                )
            )
        )
        val viewModel = SyncStatusViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect {}
        }

        val state = withTimeout(5_000) {
            viewModel.state.first { it.overall == SyncOverallStatus.Conflict }
        }
        assertEquals(1, state.pendingCount)
        assertEquals(1, state.failureCount)
        assertEquals(1, state.conflictCount)
        assertEquals(100L, state.lastSuccessAt)
    }

    @Test
    fun syncNowSurfacesRetryFailureWithoutLosingTheStatusState() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeSyncStatusRepository(
            initial = SyncStatusUiState(
                overall = SyncOverallStatus.Pending,
                pending = listOf(
                    SyncQueueItem(SyncEntityType.Job, "job-1", null, "Acme")
                )
            ),
            syncResult = SyncUserMessage.SyncFailed
        )
        val viewModel = SyncStatusViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect {}
        }

        viewModel.syncNow()

        assertEquals(
            SyncUserMessage.SyncFailed,
            withTimeout(5_000) { viewModel.message.first { it != null } }
        )
        assertEquals(1, viewModel.state.value.pendingCount)
    }

    @Test
    fun conflictRequiresAChoiceForEveryFieldBeforeConfirming() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val detail = conflictDetail(revision = 3)
        val repository = FakeSyncStatusRepository(
            initial = SyncStatusUiState(),
            conflict = MutableStateFlow(detail)
        )
        val viewModel = ConflictResolutionViewModel(repository)
        viewModel.start(SyncEntityType.Job, "job-1")
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect {}
        }

        withTimeout(5_000) { viewModel.state.first { it.detail != null } }
        assertFalse(viewModel.state.value.canConfirm)

        viewModel.choose("company_name", SyncConflictChoice.Local)
        assertFalse(viewModel.state.value.canConfirm)

        viewModel.choose("description", SyncConflictChoice.Cloud)
        assertTrue(viewModel.state.value.canConfirm)

        viewModel.confirm()
        assertEquals(
            SyncUserMessage.ConflictApplied,
            withTimeout(5_000) { viewModel.state.first { it.message != null } }.message
        )
        assertEquals("job-1", repository.lastResolvedEntityId)
        assertEquals(
            mapOf(
                "company_name" to SyncConflictChoice.Local,
                "description" to SyncConflictChoice.Cloud
            ),
            repository.lastChoices
        )
    }

    @Test
    fun changedRevisionClearsChoicesAndShowsReReviewMessage() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeSyncStatusRepository(
            initial = SyncStatusUiState(),
            conflict = MutableStateFlow(conflictDetail(revision = 3))
        )
        val viewModel = ConflictResolutionViewModel(repository)
        viewModel.start(SyncEntityType.Job, "job-1")
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect {}
        }
        withTimeout(5_000) { viewModel.state.first { it.detail != null } }
        viewModel.choose("company_name", SyncConflictChoice.Local)
        viewModel.choose("description", SyncConflictChoice.Local)
        assertTrue(viewModel.state.value.canConfirm)

        repository.emitConflict(conflictDetail(revision = 4))

        val review = withTimeout(5_000) {
            viewModel.state.first { it.message == SyncUserMessage.ConflictNeedsReview }
        }
        assertEquals(4L, review.detail?.serverRevision)
        assertTrue(review.choices.isEmpty())
        assertFalse(review.canConfirm)
    }

    @Test
    fun conflictDisappearingWhileOpenShowsGoneInsteadOfStaleValues() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeSyncStatusRepository(
            initial = SyncStatusUiState(),
            conflict = MutableStateFlow(conflictDetail(revision = 3))
        )
        val viewModel = ConflictResolutionViewModel(repository)
        viewModel.start(SyncEntityType.Job, "job-1")
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect {}
        }
        withTimeout(5_000) { viewModel.state.first { it.detail != null } }

        repository.emitConflict(null)

        val gone = withTimeout(5_000) { viewModel.state.first { it.gone } }
        assertEquals(null, gone.detail)
        assertFalse(gone.canConfirm)
    }

    @Test
    fun editVsDeleteOffersDiscardAndRestoreOnlyThroughExplicitRepositoryActions() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeSyncStatusRepository(
            initial = SyncStatusUiState(),
            conflict = MutableStateFlow(
                conflictDetail(revision = 4).copy(serverDeleted = true, fields = emptyList())
            )
        )
        val viewModel = ConflictResolutionViewModel(repository)
        viewModel.start(SyncEntityType.Job, "job-1")
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect {}
        }

        withTimeout(5_000) { viewModel.state.first { it.detail != null } }
        assertFalse(viewModel.state.value.canConfirm)

        viewModel.discard()
        assertEquals(
            SyncUserMessage.Discarded,
            withTimeout(5_000) { viewModel.state.first { it.message != null } }.message
        )
        assertEquals(1, repository.discardCalls)

        val restoreRepository = FakeSyncStatusRepository(
            initial = SyncStatusUiState(),
            conflict = MutableStateFlow(
                conflictDetail(revision = 4).copy(serverDeleted = true, fields = emptyList())
            )
        )
        val restoreViewModel = ConflictResolutionViewModel(restoreRepository)
        restoreViewModel.start(SyncEntityType.Job, "job-1")
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            restoreViewModel.state.collect {}
        }
        withTimeout(5_000) { restoreViewModel.state.first { it.detail != null } }
        restoreViewModel.restoreAsNew()

        assertEquals(
            SyncUserMessage.RestoredAsNew,
            withTimeout(5_000) {
                restoreViewModel.state.first { it.message != null }
            }.message
        )
        assertEquals(1, restoreRepository.restoreCalls)
    }

    private fun conflictDetail(revision: Long) = SyncConflictDetail(
        entityType = SyncEntityType.Job,
        entityId = "job-1",
        parentId = null,
        label = "Acme",
        serverRevision = revision,
        serverDeleted = false,
        fields = listOf(
            SyncConflictField("company_name", "Local Acme", "Cloud Acme"),
            SyncConflictField("description", "Local role", "Cloud role")
        )
    )

    private class FakeSyncStatusRepository(
        initial: SyncStatusUiState,
        private val syncResult: SyncUserMessage = SyncUserMessage.SyncSucceeded,
        private val conflict: MutableStateFlow<SyncConflictDetail?>? = null
    ) : SyncStatusRepository {
        private val state = MutableStateFlow(initial)
        var lastResolvedEntityId: String? = null
        var lastChoices: Map<String, SyncConflictChoice> = emptyMap()
        var discardCalls = 0
        var restoreCalls = 0

        override fun observeStatus(): Flow<SyncStatusUiState> = state

        override fun observeConflict(
            entityType: SyncEntityType,
            entityId: String
        ): Flow<SyncConflictDetail?> = conflict ?: flowOf(null)

        fun emitConflict(detail: SyncConflictDetail?) {
            conflict?.value = detail
        }

        override suspend fun syncNow(): SyncUserMessage = syncResult

        override suspend fun resolveConflict(
            entityType: SyncEntityType,
            entityId: String,
            expectedRevision: Long,
            choices: Map<String, SyncConflictChoice>
        ): ConflictResolutionResult {
            lastResolvedEntityId = entityId
            lastChoices = choices
            return ConflictResolutionResult.Applied
        }

        override suspend fun discardConflict(
            entityType: SyncEntityType,
            entityId: String
        ): ConflictResolutionResult {
            discardCalls += 1
            return ConflictResolutionResult.Discarded
        }

        override suspend fun restoreAsNew(
            entityType: SyncEntityType,
            entityId: String
        ): ConflictResolutionResult {
            restoreCalls += 1
            return ConflictResolutionResult.RestoredAsNew
        }
    }
}
