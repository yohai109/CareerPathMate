package com.yohai.careerpathmate.screens.account

import com.yohai.careerpathmate.auth.AuthActionResult
import com.yohai.careerpathmate.auth.AuthService
import com.yohai.careerpathmate.auth.AuthSession
import com.yohai.careerpathmate.auth.AuthSessionState
import com.yohai.careerpathmate.auth.AuthUser
import com.yohai.careerpathmate.auth.PendingAuthFlow
import com.yohai.careerpathmate.validation.AuthFieldError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthFlowViewModelTest {

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun invalidSignIn_showsFieldErrorsWithoutCallingTheService() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService()
        val viewModel = AuthFlowViewModel(service)

        viewModel.signIn("wrong", "")

        assertEquals(AuthFieldError.InvalidEmail, viewModel.state.value.errors.email)
        assertEquals(AuthFieldError.Required, viewModel.state.value.errors.password)
        assertEquals(0, service.signInCalls)
        assertFalse(viewModel.state.value.isSubmitting)
    }

    @Test
    fun signInSuccess_emitsSignedInAndClearsSubmitting() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(signInResult = AuthActionResult.SignedIn)
        val viewModel = AuthFlowViewModel(service)

        viewModel.signIn("person@example.com", "password")

        assertEquals(AuthEvent.SignedIn, viewModel.events.first())
        assertEquals("person@example.com", service.lastSignInEmail)
        assertFalse(viewModel.state.value.isSubmitting)
    }

    @Test
    fun wrongCredentials_showGenericCredentialMessage() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(
            signInResult = AuthActionResult.Failure(
                com.yohai.careerpathmate.auth.AuthFailure.InvalidCredentials
            )
        )
        val viewModel = AuthFlowViewModel(service)

        viewModel.signIn("person@example.com", "password")

        assertEquals(AuthMessage.InvalidCredentials, viewModel.state.value.message)
        assertFalse(viewModel.state.value.isSubmitting)
    }

    @Test
    fun unconfirmedSignIn_emitsConfirmationRouteInsteadOfDeadEndMessage() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(
            signInResult = AuthActionResult.Failure(
                com.yohai.careerpathmate.auth.AuthFailure.EmailNotConfirmed
            )
        )
        val viewModel = AuthFlowViewModel(service)

        viewModel.signIn("person@example.com", "password")

        assertEquals(
            AuthEvent.ConfirmationRequired("person@example.com"),
            viewModel.events.first()
        )
    }

    @Test
    fun offlineSignUp_keepsTheFormAndShowsOfflineMessage() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(
            signUpResult = AuthActionResult.Failure(
                com.yohai.careerpathmate.auth.AuthFailure.Offline
            )
        )
        val viewModel = AuthFlowViewModel(service)

        viewModel.signUp("person@example.com", "long-enough", "long-enough")

        assertEquals(AuthMessage.Offline, viewModel.state.value.message)
        assertTrue(viewModel.state.value.errors.isValid)
    }

    @Test
    fun signUpThatNeedsConfirmation_emitsConfirmationEmail() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(
            signUpResult = AuthActionResult.ConfirmationRequired("person@example.com")
        )
        val viewModel = AuthFlowViewModel(service)

        viewModel.signUp("person@example.com", "long-enough", "long-enough")

        assertEquals(
            AuthEvent.ConfirmationRequired("person@example.com"),
            viewModel.events.first()
        )
    }

    @Test
    fun resendSuccess_startsCooldownAndReportsSuccess() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(resendResult = AuthActionResult.Success)
        val viewModel = AuthFlowViewModel(service)

        viewModel.resendConfirmation("person@example.com")
        runCurrent()

        assertEquals(AuthMessage.Resent, viewModel.state.value.message)
        assertEquals(60, viewModel.state.value.resendCooldownSeconds)
        assertEquals(1, service.resendCalls)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(59, viewModel.state.value.resendCooldownSeconds)
        assertFalse(viewModel.state.value.isResending)
    }

    @Test
    fun resendFailure_isReportedAndDoesNotStartCooldown() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(
            resendResult = AuthActionResult.Failure(
                com.yohai.careerpathmate.auth.AuthFailure.RateLimited
            )
        )
        val viewModel = AuthFlowViewModel(service)

        viewModel.resendConfirmation("person@example.com")
        runCurrent()

        assertEquals(AuthMessage.RateLimited, viewModel.state.value.message)
        assertEquals(0, viewModel.state.value.resendCooldownSeconds)
    }

    @Test
    fun googleStart_emitsLaunchUrlAndResumeReportsCancellation() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(
            googleResult = AuthActionResult.GoogleStarted("https://auth.example/authorize"),
            googleCanceled = true
        )
        val viewModel = AuthFlowViewModel(service)

        viewModel.startGoogleSignIn()
        assertEquals(
            AuthEvent.LaunchGoogle("https://auth.example/authorize"),
            viewModel.events.first()
        )

        viewModel.onGoogleBrowserReturned()

        assertEquals(AuthMessage.GoogleCanceled, viewModel.state.value.message)
    }

    @Test
    fun recoveryCompletion_emitsCompletionAndValidatesPassword() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(recoveryResult = AuthActionResult.SignedIn)
        val viewModel = AuthFlowViewModel(service)

        viewModel.completeRecovery("short", "different")
        assertEquals(AuthFieldError.TooShort(8), viewModel.state.value.errors.password)
        assertEquals(0, service.recoveryCalls)

        viewModel.completeRecovery("long-enough", "long-enough")
        assertEquals(AuthEvent.RecoveryCompleted, viewModel.events.first())
        assertEquals(1, service.recoveryCalls)
    }

    private class FakeAuthService(
        private val signInResult: AuthActionResult = AuthActionResult.SignedIn,
        private val signUpResult: AuthActionResult = AuthActionResult.SignedIn,
        private val resendResult: AuthActionResult = AuthActionResult.Success,
        private val googleResult: AuthActionResult = AuthActionResult.GoogleStarted("https://example.com"),
        private val recoveryResult: AuthActionResult = AuthActionResult.SignedIn,
        private val googleCanceled: Boolean = false
    ) : AuthService {
        override val sessionState: StateFlow<AuthSessionState> =
            MutableStateFlow<AuthSessionState>(AuthSessionState.Guest)
        override val isConfigured: Boolean = true

        var signInCalls = 0
        var resendCalls = 0
        var recoveryCalls = 0
        var lastSignInEmail: String? = null

        override suspend fun restoreSession() = Unit

        override suspend fun signIn(email: String, password: String): AuthActionResult {
            signInCalls += 1
            lastSignInEmail = email
            return signInResult
        }

        override suspend fun signUp(email: String, password: String): AuthActionResult =
            signUpResult

        override suspend fun requestPasswordReset(email: String): AuthActionResult =
            AuthActionResult.PasswordResetSent(email)

        override suspend fun resendConfirmation(email: String): AuthActionResult {
            resendCalls += 1
            return resendResult
        }

        override suspend fun startGoogleSignIn(): AuthActionResult = googleResult

        override suspend fun handleCallback(rawUri: String): AuthActionResult =
            AuthActionResult.Failure(com.yohai.careerpathmate.auth.AuthFailure.ExpiredLink)

        override suspend fun completeRecovery(password: String): AuthActionResult {
            recoveryCalls += 1
            return recoveryResult
        }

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
        override fun consumeGoogleCancellation(): Boolean = googleCanceled
    }

    @Suppress("unused")
    private fun session() = AuthSession(
        accessToken = "access",
        refreshToken = "refresh",
        user = AuthUser("user-id", "person@example.com", emailVerified = true)
    )
}
