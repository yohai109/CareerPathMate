package com.yohai.careerpathmate.screens.account

import com.yohai.careerpathmate.auth.AuthActionResult
import com.yohai.careerpathmate.auth.AuthFailure
import com.yohai.careerpathmate.auth.AuthService
import com.yohai.careerpathmate.auth.AuthSession
import com.yohai.careerpathmate.auth.AuthSessionState
import com.yohai.careerpathmate.auth.AuthUser
import com.yohai.careerpathmate.auth.PendingAuthFlow
import com.yohai.careerpathmate.guestimport.GuestImportOverview
import com.yohai.careerpathmate.guestimport.GuestImportRunResult
import com.yohai.careerpathmate.guestimport.GuestImportService
import com.yohai.careerpathmate.guestimport.GuestImportStartResult
import com.yohai.careerpathmate.local.model.GuestImportSessionEntity
import com.yohai.careerpathmate.local.model.GuestImportStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GuestImportViewModelTest {

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun readyStateShowsTargetAccountAndGuestCounts() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeGuestImportService(
            GuestImportOverview(guestJobCount = 2, guestStepCount = 3, session = null)
        )
        val viewModel = GuestImportViewModel(service, FakeAuthService(signedIn()))

        runCurrent()

        val state = viewModel.state.value
        assertEquals(GuestImportStage.Ready, state.stage)
        assertEquals("Dana Cohen", state.targetLabel)
        assertEquals(2, state.guestJobCount)
        assertEquals(3, state.guestStepCount)
        assertEquals(5, state.totalRecords)
    }

    @Test
    fun emptyGuestWorkspaceOffersContinueInsteadOfCopy() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeGuestImportService(
            GuestImportOverview(guestJobCount = 0, guestStepCount = 0, session = null)
        )
        val viewModel = GuestImportViewModel(service, FakeAuthService(signedIn()))

        runCurrent()

        assertEquals(GuestImportStage.Empty, viewModel.state.value.stage)
        assertEquals(0, service.startCalls)
    }

    @Test
    fun copyStartsImportResumesItAndReportsCompletion() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeGuestImportService(
            GuestImportOverview(guestJobCount = 1, guestStepCount = 1, session = null)
        )
        service.completedOverview = GuestImportOverview(
            guestJobCount = 1,
            guestStepCount = 1,
            session = session(GuestImportStatus.Completed, syncedJobs = 1, syncedSteps = 1)
        )
        val viewModel = GuestImportViewModel(service, FakeAuthService(signedIn()))
        runCurrent()

        viewModel.copyToAccount()
        runCurrent()

        assertEquals(1, service.startCalls)
        assertEquals(1, service.resumeCalls)
        assertEquals(GuestImportStage.Completed, viewModel.state.value.stage)
        assertEquals(100, viewModel.state.value.progressPercent)
    }

    @Test
    fun queuedInProgressAndFailedStatesMapToDistinctUiStages() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val cases = listOf(
            GuestImportStatus.Queued to GuestImportStage.Queued,
            GuestImportStatus.InProgress to GuestImportStage.InProgress,
            GuestImportStatus.Failed to GuestImportStage.Failed
        )

        cases.forEach { (status, expectedStage) ->
            val service = FakeGuestImportService(
                GuestImportOverview(
                    guestJobCount = 1,
                    guestStepCount = 1,
                    session = session(status)
                )
            )
            val viewModel = GuestImportViewModel(service, FakeAuthService(signedIn()))
            runCurrent()
            assertEquals(expectedStage, viewModel.state.value.stage)
        }
    }

    @Test
    fun failedImportCanBeRetriedFromTheUi() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeGuestImportService(
            GuestImportOverview(
                guestJobCount = 1,
                guestStepCount = 0,
                session = session(GuestImportStatus.Failed)
            )
        )
        service.completedOverview = GuestImportOverview(
            guestJobCount = 1,
            guestStepCount = 0,
            session = session(GuestImportStatus.InProgress)
        )
        val viewModel = GuestImportViewModel(service, FakeAuthService(signedIn()))
        runCurrent()
        assertEquals(GuestImportStage.Failed, viewModel.state.value.stage)

        viewModel.retryImport()
        runCurrent()

        assertEquals(1, service.retryCalls)
        assertEquals(GuestImportStage.InProgress, viewModel.state.value.stage)
        assertEquals(0, service.startCalls)
    }

    private fun signedIn() = AuthSessionState.SignedIn(
        AuthSession(
            accessToken = "access",
            refreshToken = "refresh",
            user = AuthUser(
                id = "user-1",
                email = "person@example.com",
                emailVerified = true,
                providers = setOf("email"),
                displayName = "Dana Cohen"
            )
        )
    )

    private fun session(
        status: GuestImportStatus,
        syncedJobs: Int = 0,
        syncedSteps: Int = 0
    ) = GuestImportSessionEntity(
        id = "session-1",
        accountWorkspaceId = "account:user-1",
        sourceWorkspaceId = "guest",
        status = status,
        totalJobs = 1,
        totalSteps = 1,
        copiedJobs = 1,
        copiedSteps = 1,
        syncedJobs = syncedJobs,
        syncedSteps = syncedSteps,
        createdAt = 1L,
        updatedAt = 2L
    )

    private class FakeGuestImportService(
        private var overview: GuestImportOverview
    ) : GuestImportService {
        var completedOverview: GuestImportOverview? = null
        var startCalls = 0
        var resumeCalls = 0
        var retryCalls = 0

        override suspend fun loadOverview(): GuestImportOverview = overview

        override suspend fun startImport(): GuestImportStartResult {
            startCalls += 1
            return GuestImportStartResult.Started("session-1")
        }

        override suspend fun resumePendingImport(): GuestImportRunResult {
            resumeCalls += 1
            completedOverview?.let { overview = it }
            return GuestImportRunResult(overview.session?.status)
        }

        override suspend fun retryImport(): GuestImportRunResult {
            retryCalls += 1
            completedOverview?.let { overview = it }
            return GuestImportRunResult(overview.session?.status)
        }
    }

    private class FakeAuthService(
        initialState: AuthSessionState
    ) : AuthService {
        override val sessionState: StateFlow<AuthSessionState> =
            MutableStateFlow(initialState)
        override val isConfigured: Boolean = true

        override suspend fun restoreSession() = Unit
        override suspend fun signIn(email: String, password: String): AuthActionResult =
            AuthActionResult.SignedIn

        override suspend fun signUp(email: String, password: String): AuthActionResult =
            AuthActionResult.SignedIn

        override suspend fun requestPasswordReset(email: String): AuthActionResult =
            AuthActionResult.PasswordResetSent(email)

        override suspend fun resendConfirmation(email: String): AuthActionResult =
            AuthActionResult.Success

        override suspend fun startGoogleSignIn(): AuthActionResult =
            AuthActionResult.GoogleStarted("https://example.com")

        override suspend fun handleCallback(rawUri: String): AuthActionResult =
            AuthActionResult.Failure(AuthFailure.ExpiredLink)

        override suspend fun completeRecovery(password: String): AuthActionResult =
            AuthActionResult.SignedIn

        override suspend fun refreshProfile(): AuthActionResult = AuthActionResult.Success
        override suspend fun updateDisplayName(displayName: String): AuthActionResult =
            AuthActionResult.Success

        override suspend fun requestEmailChange(
            newEmail: String,
            currentPassword: String?
        ): AuthActionResult = AuthActionResult.ConfirmationRequired(newEmail)

        override suspend fun updatePassword(
            currentPassword: String?,
            newPassword: String
        ): AuthActionResult = AuthActionResult.Success

        override suspend fun signOut(): AuthActionResult = AuthActionResult.Success
        override fun pendingEmail(): String? = null
        override fun pendingRecoveryEmail(): String? = null
        override fun pendingPurpose(): PendingAuthFlow? = null
        override fun discardRecovery() = Unit
        override fun consumeGoogleCancellation(): Boolean = false
    }
}
