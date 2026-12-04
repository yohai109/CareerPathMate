package com.yohai.careerpathmate.auth

import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthRepositoryTest {

    private val config = AuthConfig(
        baseUrl = "https://project.supabase.co",
        anonKey = "public-anon-key",
        redirectScheme = "careerpathmate"
    )

    @Test
    fun unverifiedSignInDoesNotOpenAnAccountWorkspace() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace)
        api.signInResult = AuthOutcome.Success(
            session("user-1", verified = false)
        )

        val result = repository.signIn("person@example.com", "password")

        assertEquals(AuthActionResult.Failure(AuthFailure.EmailNotConfirmed), result)
        assertTrue(workspace.current().workspace.isGuest)
        assertNull(store.loadSession())
    }

    @Test
    fun verifiedSignInOpensOnlyThatAccountWorkspace() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace)
        api.signInResult = AuthOutcome.Success(session("user-7", verified = true))

        val result = repository.signIn("person@example.com", "password")

        assertEquals(AuthActionResult.SignedIn, result)
        assertEquals("account:user-7", workspace.current().workspace.id)
        assertEquals("user-7", store.loadSession()?.userId)
        assertEquals(
            AuthSessionState.SignedIn::class,
            repository.sessionState.value::class
        )
    }

    @Test
    fun recoveryCallbackStoresRecoverySessionWithoutOpeningAccount() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace)
        store.savePendingFlow(
            PendingAuthFlowState(
                verifier = "verifier",
                state = "state",
                purpose = PendingAuthFlow.Recovery,
                email = "person@example.com",
                createdAtMillis = 1
            )
        )
        api.exchangeResult = AuthOutcome.Success(session("user-9", verified = true))

        val result = repository.handleCallback(
            "careerpathmate://auth-callback?code=recovery-code&state=state"
        )

        assertEquals(AuthActionResult.RecoveryReady("person@example.com"), result)
        assertTrue(workspace.current().workspace.isGuest)
        assertNull(store.loadSession())
        assertNotNull(store.loadRecoverySession())
    }

    @Test
    fun confirmationCallbackOpensVerifiedAccount() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace)
        store.savePendingFlow(
            PendingAuthFlowState(
                verifier = "verifier",
                state = "state",
                purpose = PendingAuthFlow.Confirmation,
                email = "person@example.com",
                createdAtMillis = 1
            )
        )
        api.exchangeResult = AuthOutcome.Success(session("user-2", verified = true))

        val result = repository.handleCallback(
            "careerpathmate://auth-callback?code=confirmation-code&state=state"
        )

        assertEquals(AuthActionResult.SignedIn, result)
        assertEquals("account:user-2", workspace.current().workspace.id)
        assertNotNull(store.loadSession())
        assertNull(store.loadPendingFlow())
    }

    @Test
    fun expiredOrReplayedCallbackLeavesGuestWorkspaceActive() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace)

        val result = repository.handleCallback(
            "careerpathmate://auth-callback?error=access_denied&error_code=otp_expired"
        )

        assertEquals(AuthActionResult.Failure(AuthFailure.ExpiredLink), result)
        assertTrue(workspace.current().workspace.isGuest)
        assertEquals(0, api.exchangeCalls)
    }

    @Test
    fun completingRecoveryOpensTheAccountAndClearsRecoveryState() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace)
        store.saveRecoverySession(
            StoredRecoverySession(
                session = StoredSession.from(session("user-3", verified = true)),
                createdAtMillis = System.currentTimeMillis()
            )
        )
        api.updatePasswordResult = AuthOutcome.Success(
            AuthUser("user-3", "person@example.com", emailVerified = true)
        )

        val result = repository.completeRecovery("new-long-password")

        assertEquals(AuthActionResult.SignedIn, result)
        assertEquals("account:user-3", workspace.current().workspace.id)
        assertNotNull(store.loadSession())
        assertNull(store.loadRecoverySession())
    }

    @Test
    fun restoreRefreshesSessionBeforeOpeningAccount() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace)
        store.saveSession(StoredSession.from(session("user-4", verified = true)))
        api.refreshResult = AuthOutcome.Success(session("user-4", verified = true))

        repository.restoreSession()

        assertEquals("account:user-4", workspace.current().workspace.id)
        assertEquals(1, api.refreshCalls)
    }

    @Test
    fun restoreFailureNeverExposesStoredAccountWorkspace() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace)
        store.saveSession(StoredSession.from(session("user-5", verified = true)))
        api.refreshResult = AuthOutcome.Failure(AuthFailure.Offline)

        repository.restoreSession()

        assertTrue(workspace.current().workspace.isGuest)
        assertEquals(AuthSessionState.Guest, repository.sessionState.value)
        assertNotNull("Offline must keep the encrypted token for a later retry", store.loadSession())
    }

    @Test
    fun expiredRecoverySessionDoesNotBlockMainSessionRestore() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace)
        store.saveSession(StoredSession.from(session("user-6", verified = true)))
        store.saveRecoverySession(
            StoredRecoverySession(
                session = StoredSession.from(session("user-6", verified = true)),
                createdAtMillis = System.currentTimeMillis() - 2L * 60L * 60L * 1_000L
            )
        )
        api.refreshResult = AuthOutcome.Success(session("user-6", verified = true))

        repository.restoreSession()

        assertEquals("account:user-6", workspace.current().workspace.id)
        assertNull(store.loadRecoverySession())
    }

    private fun session(userId: String, verified: Boolean) = AuthSession(
        accessToken = "access-$userId",
        refreshToken = "refresh-$userId",
        user = AuthUser(
            id = userId,
            email = "person@example.com",
            emailVerified = verified
        )
    )

    private class FakeAuthApi : AuthApi {
        var signInResult: AuthOutcome<AuthSession> =
            AuthOutcome.Failure(AuthFailure.InvalidCredentials)
        var signUpResult: AuthOutcome<SignUpResult> =
            AuthOutcome.Success(SignUpResult(null, "person@example.com"))
        var exchangeResult: AuthOutcome<AuthSession> =
            AuthOutcome.Failure(AuthFailure.ExpiredLink)
        var refreshResult: AuthOutcome<AuthSession> =
            AuthOutcome.Failure(AuthFailure.InvalidCredentials)
        var updatePasswordResult: AuthOutcome<AuthUser> =
            AuthOutcome.Failure(AuthFailure.ExpiredLink)
        var exchangeCalls = 0
        var refreshCalls = 0

        override suspend fun signIn(email: String, password: String) = signInResult
        override suspend fun signUp(
            email: String,
            password: String,
            redirectUri: String,
            codeChallenge: String
        ) = signUpResult

        override suspend fun requestPasswordReset(
            email: String,
            redirectUri: String,
            codeChallenge: String
        ) = AuthOutcome.Success(Unit)

        override suspend fun resendConfirmation(
            email: String,
            redirectUri: String,
            codeChallenge: String
        ) = AuthOutcome.Success(Unit)

        override suspend fun exchangeCode(
            code: String,
            verifier: String
        ): AuthOutcome<AuthSession> {
            exchangeCalls += 1
            return exchangeResult
        }

        override suspend fun refreshSession(refreshToken: String): AuthOutcome<AuthSession> {
            refreshCalls += 1
            return refreshResult
        }

        override suspend fun loadUser(accessToken: String): AuthOutcome<AuthUser> =
            AuthOutcome.Failure(AuthFailure.ExpiredLink)

        override suspend fun updatePassword(
            accessToken: String,
            password: String
        ) = updatePasswordResult
    }

    private class InMemoryStore : AuthSessionStore {
        private var session: StoredSession? = null
        private var recovery: StoredRecoverySession? = null
        private var pending: PendingAuthFlowState? = null

        override fun loadSession(): StoredSession? = session
        override fun saveSession(session: StoredSession) {
            this.session = session
        }

        override fun clearSession() {
            session = null
        }

        override fun loadRecoverySession(): StoredRecoverySession? = recovery
        override fun saveRecoverySession(recovery: StoredRecoverySession) {
            this.recovery = recovery
        }

        override fun clearRecoverySession() {
            recovery = null
        }

        override fun loadPendingFlow(): PendingAuthFlowState? = pending
        override fun savePendingFlow(flow: PendingAuthFlowState) {
            pending = flow
        }

        override fun clearPendingFlow() {
            pending = null
        }
    }
}
