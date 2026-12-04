package com.yohai.careerpathmate.screens.account

import com.yohai.careerpathmate.auth.AuthActionResult
import com.yohai.careerpathmate.auth.AuthFailure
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
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountViewModelTest {

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun emailPasswordUserGetsEmailAndPasswordChangesButNotAddPassword() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(signedIn("user-1", providers = setOf("email")))
        val viewModel = AccountViewModel(service)
        subscribe(viewModel)

        val state = viewModel.state.value

        assertTrue(state.signedIn)
        assertTrue(state.canChangeEmail)
        assertTrue(state.canChangePassword)
        assertFalse(state.canAddPassword)
        assertEquals(listOf("email"), state.connectedMethods)
        assertEquals("person@example.com", state.email)
    }

    @Test
    fun googleOnlyUserCanAddAPasswordButCannotUsePasswordOnlyFlows() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(signedIn("user-2", providers = setOf("google")))
        val viewModel = AccountViewModel(service)
        subscribe(viewModel)

        val state = viewModel.state.value

        assertFalse(state.canChangeEmail)
        assertFalse(state.canChangePassword)
        assertTrue(state.canAddPassword)
        assertEquals(listOf("google"), state.connectedMethods)
    }

    @Test
    fun offlineProfileRefreshKeepsTheAccountVisibleAndOffersRetry() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(signedIn("user-3", providers = setOf("email")))
        service.refreshProfileResult = AuthActionResult.Failure(AuthFailure.Offline)
        val viewModel = AccountViewModel(service)
        subscribe(viewModel)
        runCurrent()

        val state = viewModel.state.value

        assertTrue(state.signedIn)
        assertFalse(state.profileLoading)
        assertTrue(state.showProfileRetry)
        assertEquals(AccountMessage.ProfileLoadFailed, state.message)
        assertTrue(state.messageIsError)

        service.refreshProfileResult = AuthActionResult.Success
        viewModel.retryProfile()
        runCurrent()

        assertFalse(viewModel.state.value.showProfileRetry)
    }

    @Test
    fun displayNameEditSavesTheTrimmedNameAndShowsSuccess() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(signedIn("user-display", providers = setOf("email")))
        val viewModel = AccountViewModel(service)
        subscribe(viewModel)
        runCurrent()

        viewModel.beginDisplayNameEdit()
        viewModel.onDisplayNameDraftChanged("  Dana Cohen  ")
        viewModel.saveDisplayName()
        runCurrent()

        assertEquals("Dana Cohen", service.lastDisplayName)
        assertFalse(viewModel.state.value.displayNameEditing)
        assertEquals(AccountMessage.DisplayNameSaved, viewModel.state.value.message)
        assertFalse(viewModel.state.value.messageIsError)
    }

    @Test
    fun emailChangeRequiresCurrentPasswordAndVerification() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(signedIn("user-4", providers = setOf("email")))
        val viewModel = AccountViewModel(service)
        subscribe(viewModel)
        runCurrent()

        viewModel.beginEmailChange()
        viewModel.requestEmailChange("new@example.com", "")
        runCurrent()

        assertEquals(AuthFieldError.Required, viewModel.state.value.currentPasswordError)
        assertEquals(0, service.emailChangeCalls)

        viewModel.requestEmailChange("not-an-email", "password")
        runCurrent()

        assertEquals(
            AuthFieldError.InvalidEmail,
            viewModel.state.value.errors.email
        )
        assertEquals(0, service.emailChangeCalls)

        viewModel.requestEmailChange("new@example.com", "password")
        runCurrent()

        val state = viewModel.state.value
        assertEquals(1, service.emailChangeCalls)
        assertEquals("new@example.com", service.lastEmailChange)
        assertEquals(AccountCredentialForm.None, state.credentialForm)
        assertEquals("new@example.com", state.pendingEmailChange)
        assertEquals(AccountMessage.EmailVerificationSent, state.message)
        assertFalse(state.messageIsError)
    }

    @Test
    fun emailPasswordChangeRequiresTheCurrentPassword() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(signedIn("user-5", providers = setOf("email")))
        val viewModel = AccountViewModel(service)
        subscribe(viewModel)
        runCurrent()

        viewModel.beginPasswordChange()
        viewModel.updatePassword("", "long-enough", "long-enough")
        runCurrent()

        assertEquals(AuthFieldError.Required, viewModel.state.value.currentPasswordError)
        assertEquals(0, service.passwordChangeCalls)
    }

    @Test
    fun googleOnlyUserAddsPasswordWithNoCurrentPassword() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(signedIn("user-6", providers = setOf("google")))
        val viewModel = AccountViewModel(service)
        subscribe(viewModel)
        runCurrent()

        viewModel.beginPasswordChange()
        viewModel.updatePassword("", "long-enough", "long-enough")
        runCurrent()

        assertEquals(1, service.passwordChangeCalls)
        assertNull(service.lastCurrentPassword)
        assertEquals("long-enough", service.lastNewPassword)
        assertEquals(AccountMessage.PasswordUpdated, viewModel.state.value.message)
        assertEquals(AccountCredentialForm.None, viewModel.state.value.credentialForm)
    }

    @Test
    fun signOutImmediatelyHidesAccountData() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(signedIn("user-7", providers = setOf("email")))
        val viewModel = AccountViewModel(service)
        subscribe(viewModel)
        runCurrent()

        viewModel.signOut()
        runCurrent()

        val state = viewModel.state.value
        assertEquals(1, service.signOutCalls)
        assertFalse(state.signedIn)
        assertEquals("", state.displayName)
        assertNull(state.email)
        assertTrue(state.connectedMethods.isEmpty())
    }

    @Test
    fun signingBackIntoTheSameUserRestoresItsSettingsView() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(signedIn("user-8", providers = setOf("email")))
        val viewModel = AccountViewModel(service)
        subscribe(viewModel)
        runCurrent()
        viewModel.signOut()
        runCurrent()
        assertFalse(viewModel.state.value.signedIn)

        service.sessionFlow.value = signedIn("user-8", providers = setOf("email"))
        runCurrent()

        assertTrue(viewModel.state.value.signedIn)
        assertEquals("person@example.com", viewModel.state.value.email)
        assertEquals(listOf("email"), viewModel.state.value.connectedMethods)
    }

    @Test
    fun switchingAccountsClearsThePreviousUsersDraftsAndForms() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val service = FakeAuthService(signedIn("user-a", providers = setOf("email")))
        val viewModel = AccountViewModel(service)
        subscribe(viewModel)
        runCurrent()

        viewModel.beginDisplayNameEdit()
        viewModel.onDisplayNameDraftChanged("Private draft")
        viewModel.beginPasswordChange()
        assertEquals("Private draft", viewModel.state.value.displayNameDraft)

        service.sessionFlow.value = signedIn(
            "user-b",
            providers = setOf("google"),
            displayName = "Account B"
        )
        runCurrent()

        val state = viewModel.state.value
        assertEquals("Account B", state.displayName)
        assertFalse(state.displayNameEditing)
        assertEquals(AccountCredentialForm.None, state.credentialForm)
        assertNull(state.message)
    }

    private fun TestScope.subscribe(viewModel: AccountViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { }
        }
    }

    private fun signedIn(
        userId: String,
        providers: Set<String>,
        displayName: String = ""
    ) = AuthSessionState.SignedIn(
        AuthSession(
            accessToken = "access-$userId",
            refreshToken = "refresh-$userId",
            user = AuthUser(
                id = userId,
                email = "person@example.com",
                emailVerified = true,
                providers = providers,
                displayName = displayName
            )
        )
    )

    private class FakeAuthService(
        initialState: AuthSessionState
    ) : AuthService {
        val sessionFlow = MutableStateFlow(initialState)
        override val sessionState: StateFlow<AuthSessionState> = sessionFlow
        override val isConfigured: Boolean = true

        var refreshProfileResult: AuthActionResult = AuthActionResult.Success
        var emailChangeResult: AuthActionResult =
            AuthActionResult.ConfirmationRequired("new@example.com")
        var passwordChangeResult: AuthActionResult = AuthActionResult.Success
        var signOutResult: AuthActionResult = AuthActionResult.Success

        var emailChangeCalls = 0
        var passwordChangeCalls = 0
        var signOutCalls = 0
        var lastEmailChange: String? = null
        var lastDisplayName: String? = null
        var lastCurrentPassword: String? = null
        var lastNewPassword: String? = null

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

        override suspend fun refreshProfile(): AuthActionResult = refreshProfileResult

        override suspend fun updateDisplayName(displayName: String): AuthActionResult {
            lastDisplayName = displayName
            return AuthActionResult.Success
        }

        override suspend fun requestEmailChange(
            newEmail: String,
            currentPassword: String?
        ): AuthActionResult {
            emailChangeCalls += 1
            lastEmailChange = newEmail
            return emailChangeResult
        }

        override suspend fun updatePassword(
            currentPassword: String?,
            newPassword: String
        ): AuthActionResult {
            passwordChangeCalls += 1
            lastCurrentPassword = currentPassword
            lastNewPassword = newPassword
            return passwordChangeResult
        }

        override suspend fun signOut(): AuthActionResult {
            signOutCalls += 1
            sessionFlow.value = AuthSessionState.Guest
            return signOutResult
        }

        override fun pendingEmail(): String? = null
        override fun pendingRecoveryEmail(): String? = null
        override fun pendingPurpose(): PendingAuthFlow? = null
        override fun discardRecovery() = Unit
        override fun consumeGoogleCancellation(): Boolean = false
    }
}
