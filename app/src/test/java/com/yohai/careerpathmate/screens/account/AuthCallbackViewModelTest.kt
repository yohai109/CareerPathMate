package com.yohai.careerpathmate.screens.account

import androidx.lifecycle.SavedStateHandle
import com.yohai.careerpathmate.auth.AuthActionResult
import com.yohai.careerpathmate.auth.AuthFailure
import com.yohai.careerpathmate.auth.AuthService
import com.yohai.careerpathmate.auth.AuthSessionState
import com.yohai.careerpathmate.auth.PendingAuthFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthCallbackViewModelTest {

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun successIsPersistedAndNotExchangedAgainAfterRecreation() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(AuthActionResult.SignedIn)
        val savedState = SavedStateHandle()
        val viewModel = AuthCallbackViewModel(savedState, service)

        viewModel.start("careerpathmate://auth-callback?code=abc")
        assertEquals(AuthCallbackUiState.SignedIn, viewModel.state.first { it != AuthCallbackUiState.Processing })
        assertEquals(1, service.callbackCalls)

        val recreated = AuthCallbackViewModel(savedState, service)
        assertEquals(AuthCallbackUiState.SignedIn, recreated.state.value)
        recreated.start("careerpathmate://auth-callback?code=abc")
        assertEquals(1, service.callbackCalls)
    }

    @Test
    fun expiredCallbackShowsExpiredStateWithPendingEmailForResend() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(
            result = AuthActionResult.Failure(AuthFailure.ExpiredLink),
            email = "person@example.com",
            purpose = PendingAuthFlow.Confirmation
        )
        val viewModel = AuthCallbackViewModel(SavedStateHandle(), service)

        viewModel.start("careerpathmate://auth-callback?error=access_denied&error_code=otp_expired")

        val state = viewModel.state.first { it is AuthCallbackUiState.Failure } as AuthCallbackUiState.Failure
        assertEquals(AuthMessage.ExpiredLink, state.message)
        assertEquals("person@example.com", state.email)
        assertEquals(PendingAuthFlow.Confirmation, viewModel.pendingPurpose())
    }

    @Test
    fun recoveryCallbackOpensRecoveryState() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(
            result = AuthActionResult.RecoveryReady("person@example.com")
        )
        val viewModel = AuthCallbackViewModel(SavedStateHandle(), service)

        viewModel.start("careerpathmate://auth-callback?code=recovery-code")

        assertEquals(
            AuthCallbackUiState.Recovery("person@example.com"),
            viewModel.state.first { it is AuthCallbackUiState.Recovery }
        )
    }

    @Test
    fun missingCallbackUriFailsWithoutNetwork() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(AuthActionResult.SignedIn)
        val viewModel = AuthCallbackViewModel(SavedStateHandle(), service)

        viewModel.start(null)

        val state = viewModel.state.first { it is AuthCallbackUiState.Failure } as AuthCallbackUiState.Failure
        assertEquals(AuthMessage.ExpiredLink, state.message)
        assertEquals(0, service.callbackCalls)
    }

    private class FakeAuthService(
        private val result: AuthActionResult,
        private val email: String? = null,
        private val purpose: PendingAuthFlow? = null
    ) : AuthService {
        override val sessionState: StateFlow<AuthSessionState> =
            MutableStateFlow<AuthSessionState>(AuthSessionState.Guest)
        override val isConfigured: Boolean = true
        var callbackCalls = 0

        override suspend fun restoreSession() = Unit
        override suspend fun signIn(email: String, password: String) = result
        override suspend fun signUp(email: String, password: String) = result
        override suspend fun requestPasswordReset(email: String) = result
        override suspend fun resendConfirmation(email: String) = result
        override suspend fun startGoogleSignIn() = result
        override suspend fun handleCallback(rawUri: String): AuthActionResult {
            callbackCalls += 1
            return result
        }

        override suspend fun completeRecovery(password: String) = result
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
        override fun pendingEmail(): String? = email
        override fun pendingRecoveryEmail(): String? = email
        override fun pendingPurpose(): PendingAuthFlow? = purpose
        override fun discardRecovery() = Unit
        override fun consumeGoogleCancellation(): Boolean = false
    }
}
