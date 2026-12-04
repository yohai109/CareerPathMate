package com.yohai.careerpathmate.auth

import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.sync.OfflineSyncScheduler
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthRepositoryTest {

    private val scheduler = RecordingScheduler()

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
        val repository = AuthRepository(api, store, config, workspace, scheduler)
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
        val repository = AuthRepository(api, store, config, workspace, scheduler)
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
        val repository = AuthRepository(api, store, config, workspace, scheduler)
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
        val repository = AuthRepository(api, store, config, workspace, scheduler)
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
        val repository = AuthRepository(api, store, config, workspace, scheduler)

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
        val repository = AuthRepository(api, store, config, workspace, scheduler)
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
        val repository = AuthRepository(api, store, config, workspace, scheduler)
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
        val repository = AuthRepository(api, store, config, workspace, scheduler)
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
        val repository = AuthRepository(api, store, config, workspace, scheduler)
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

    @Test
    fun signOutImmediatelyReturnsToGuestAndCancelsTheAccountSyncChain() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace, scheduler)
        api.signInResult = AuthOutcome.Success(session("user-10", verified = true))
        repository.signIn("person@example.com", "password")
        val accountWorkspace = Workspace.account("user-10").id

        val result = repository.signOut()

        assertEquals(AuthActionResult.Success, result)
        assertTrue(workspace.current().workspace.isGuest)
        assertNull(store.loadSession())
        assertEquals(AuthSessionState.Guest, repository.sessionState.value)
        assertEquals(listOf(accountWorkspace), scheduler.cancelled)
    }

    @Test
    fun signingBackIntoTheSameUserResumesTheSamePrivateWorkspace() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace, scheduler)
        api.signInResult = AuthOutcome.Success(session("user-11", verified = true))
        repository.signIn("person@example.com", "password")
        val firstWorkspace = workspace.current().workspace

        repository.signOut()
        repository.signIn("person@example.com", "password")

        assertEquals(firstWorkspace, workspace.current().workspace)
        assertEquals("user-11", store.loadSession()?.userId)
    }

    @Test
    fun switchingAccountsCancelsThePreviousSyncWithoutMovingItsQueue() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace, scheduler)
        api.signInResult = AuthOutcome.Success(session("user-a", verified = true))
        repository.signIn("a@example.com", "password")

        api.signInResult = AuthOutcome.Success(session("user-b", verified = true))
        repository.signIn("b@example.com", "password")

        assertEquals("account:user-b", workspace.current().workspace.id)
        assertTrue(scheduler.cancelled.contains("account:user-a"))
        assertEquals("user-b", store.loadSession()?.userId)
    }

    @Test
    fun emailChangeRequiresFreshAuthenticationAndKeepsTheOldAddressUntilCallback() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace, scheduler)
        api.signInResult = AuthOutcome.Success(session("user-12", verified = true))
        repository.signIn("person@example.com", "password")
        api.signInResult = AuthOutcome.Failure(AuthFailure.InvalidCredentials)

        val rejected = repository.requestEmailChange("new@example.com", "wrong-password")

        assertEquals(AuthActionResult.Failure(AuthFailure.InvalidCredentials), rejected)
        assertEquals(0, api.requestEmailChangeCalls)
        assertNull(store.loadPendingFlow())
        assertEquals("person@example.com", repository.currentSession()?.user?.email)

        api.signInResult = AuthOutcome.Success(session("user-12", verified = true))
        val requested = repository.requestEmailChange("new@example.com", "password")

        assertEquals(
            AuthActionResult.ConfirmationRequired("new@example.com"),
            requested
        )
        assertEquals(PendingAuthFlow.EmailChange, store.loadPendingFlow()?.purpose)
        assertEquals("person@example.com", repository.currentSession()?.user?.email)

        api.exchangeResult = AuthOutcome.Success(
            session("user-12", verified = true, email = "new@example.com")
        )
        val completed = repository.handleCallback(
            "careerpathmate://auth-callback?code=email-change&type=email_change"
        )

        assertEquals(AuthActionResult.SignedIn, completed)
        assertEquals("new@example.com", repository.currentSession()?.user?.email)
        assertNull(store.loadPendingFlow())
    }

    @Test
    fun googleOnlyUserCanAddAPasswordWithoutAReauthenticationPassword() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace, scheduler)
        api.signInResult = AuthOutcome.Success(
            session("user-13", verified = true, providers = setOf("google"))
        )
        repository.signIn("person@example.com", "google-only")
        api.updatePasswordResult = AuthOutcome.Success(
            AuthUser(
                id = "user-13",
                email = "person@example.com",
                emailVerified = true,
                providers = setOf("google")
            )
        )

        val result = repository.updatePassword(null, "long-enough-password")

        assertEquals(AuthActionResult.Success, result)
        assertEquals(1, api.updatePasswordCalls)
        assertTrue(
            repository.currentSession()?.user?.providers?.contains("email") == true
        )
    }

    @Test
    fun emailUserMustReauthenticateBeforeChangingThePassword() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace, scheduler)
        api.signInResult = AuthOutcome.Success(session("user-14", verified = true))
        repository.signIn("person@example.com", "password")
        api.signInResult = AuthOutcome.Failure(AuthFailure.InvalidCredentials)

        val result = repository.updatePassword("wrong-password", "long-enough-password")

        assertEquals(AuthActionResult.Failure(AuthFailure.InvalidCredentials), result)
        assertEquals(0, api.updatePasswordCalls)
    }

    @Test
    fun profileRefreshAndDisplayNameUpdatesStayOnTheSameAccount() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace, scheduler)
        api.signInResult = AuthOutcome.Success(session("user-15", verified = true))
        repository.signIn("person@example.com", "password")
        api.loadDisplayNameResult = AuthOutcome.Success("Dana")

        assertEquals(AuthActionResult.Success, repository.refreshProfile())
        assertEquals("Dana", repository.currentSession()?.user?.displayName)

        val updated = repository.updateDisplayName("  Dana Cohen  ")

        assertEquals(AuthActionResult.Success, updated)
        assertEquals(1, api.updateDisplayNameCalls)
        assertEquals("Dana Cohen", repository.currentSession()?.user?.displayName)
        assertEquals("Dana Cohen", store.loadSession()?.displayName)
    }

    private fun session(
        userId: String,
        verified: Boolean,
        email: String = "person@example.com",
        providers: Set<String> = setOf("email"),
        displayName: String = ""
    ) = AuthSession(
        accessToken = "access-$userId",
        refreshToken = "refresh-$userId",
        user = AuthUser(
            id = userId,
            email = email,
            emailVerified = verified,
            providers = providers,
            displayName = displayName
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
        var requestEmailChangeResult: AuthOutcome<AuthUser> =
            AuthOutcome.Success(AuthUser("user-1", "person@example.com", emailVerified = true))
        var loadDisplayNameResult: AuthOutcome<String> = AuthOutcome.Success("")
        var updateDisplayNameResult: AuthOutcome<Unit> = AuthOutcome.Success(Unit)
        var exchangeCalls = 0
        var refreshCalls = 0
        var signInCalls = 0
        var updatePasswordCalls = 0
        var requestEmailChangeCalls = 0
        var updateDisplayNameCalls = 0
        var lastRequestedEmail: String? = null

        override suspend fun signIn(email: String, password: String): AuthOutcome<AuthSession> {
            signInCalls += 1
            return signInResult
        }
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
        ): AuthOutcome<AuthUser> {
            updatePasswordCalls += 1
            return updatePasswordResult
        }

        override suspend fun requestEmailChange(
            accessToken: String,
            newEmail: String,
            redirectUri: String,
            codeChallenge: String
        ): AuthOutcome<AuthUser> {
            requestEmailChangeCalls += 1
            lastRequestedEmail = newEmail
            return requestEmailChangeResult
        }

        override suspend fun loadDisplayName(
            accessToken: String,
            userId: String
        ): AuthOutcome<String> = loadDisplayNameResult

        override suspend fun updateDisplayName(
            accessToken: String,
            userId: String,
            displayName: String
        ): AuthOutcome<Unit> {
            updateDisplayNameCalls += 1
            return updateDisplayNameResult
        }
    }

    private class RecordingScheduler : OfflineSyncScheduler {
        val triggered = mutableListOf<String>()
        val cancelled = mutableListOf<String>()

        override fun trigger(workspaceId: String) {
            triggered += workspaceId
        }

        override fun cancel(workspaceId: String) {
            cancelled += workspaceId
        }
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
