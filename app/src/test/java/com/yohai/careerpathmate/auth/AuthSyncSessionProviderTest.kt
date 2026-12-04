package com.yohai.careerpathmate.auth

import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.sync.OfflineSyncScheduler
import com.yohai.careerpathmate.sync.SyncAuthExpiredException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthSyncSessionProviderTest {

    private val scheduler = NoOpScheduler()

    private val config = AuthConfig(
        baseUrl = "https://project.supabase.co",
        anonKey = "public-anon-key",
        redirectScheme = "careerpathmate"
    )

    @Test
    fun verifiedSignedInAccount_exposesTheCurrentAccessToken() = runTest {
        val api = FakeAuthApi()
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val repository = AuthRepository(api, store, config, workspace, scheduler)
        api.signInResult = AuthOutcome.Success(session("user-1", verified = true))
        repository.signIn("person@example.com", "password")
        val provider = AuthSyncSessionProvider(repository, store, workspace)

        val syncSession = provider.session()

        assertEquals("user-1", syncSession.accountId)
        assertEquals("access-user-1", syncSession.accessToken)
    }

    @Test
    fun storedSession_isAvailableBeforeRepositoryStatePublishes() = runTest {
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        val token = workspace.openAccount("user-2")
        store.saveSession(StoredSession.from(session("user-2", verified = true)))
        val repository = AuthRepository(FakeAuthApi(), store, config, workspace, scheduler)
        val provider = AuthSyncSessionProvider(repository, store, workspace)

        val syncSession = provider.session()

        assertEquals(token.workspace.accountId, syncSession.accountId)
        assertEquals("access-user-2", syncSession.accessToken)
    }

    @Test
    fun guestWorkspaceNeverGetsAnAccountToken() = runTest {
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        store.saveSession(StoredSession.from(session("user-3", verified = true)))
        val provider = AuthSyncSessionProvider(
            AuthRepository(FakeAuthApi(), store, config, workspace, scheduler),
            store,
            workspace
        )

        assertAuthExpired { provider.session() }
    }

    @Test
    fun tokenForAnotherActiveAccountIsRejected() = runTest {
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        workspace.openAccount("user-other")
        store.saveSession(StoredSession.from(session("user-4", verified = true)))
        val provider = AuthSyncSessionProvider(
            AuthRepository(FakeAuthApi(), store, config, workspace, scheduler),
            store,
            workspace
        )

        assertAuthExpired { provider.session() }
    }

    @Test
    fun unverifiedOrMissingSessionIsRejected() = runTest {
        val store = InMemoryStore()
        val workspace = WorkspaceManager()
        workspace.openAccount("user-5")
        store.saveSession(StoredSession.from(session("user-5", verified = false)))
        val provider = AuthSyncSessionProvider(
            AuthRepository(FakeAuthApi(), store, config, workspace, scheduler),
            store,
            workspace
        )

        assertAuthExpired { provider.session() }

        store.clearSession()
        assertAuthExpired { provider.session() }
    }

    private suspend fun assertAuthExpired(block: suspend () -> Unit) {
        val rejected = try {
            block()
            false
        } catch (_: SyncAuthExpiredException) {
            true
        }
        assertTrue("Expected SyncAuthExpiredException", rejected)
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

        override suspend fun signIn(email: String, password: String) = signInResult

        override suspend fun signUp(
            email: String,
            password: String,
            redirectUri: String,
            codeChallenge: String
        ): AuthOutcome<SignUpResult> =
            AuthOutcome.Success(SignUpResult(null, email))

        override suspend fun requestPasswordReset(
            email: String,
            redirectUri: String,
            codeChallenge: String
        ): AuthOutcome<Unit> = AuthOutcome.Success(Unit)

        override suspend fun resendConfirmation(
            email: String,
            redirectUri: String,
            codeChallenge: String
        ): AuthOutcome<Unit> = AuthOutcome.Success(Unit)

        override suspend fun exchangeCode(
            code: String,
            verifier: String
        ): AuthOutcome<AuthSession> = AuthOutcome.Failure(AuthFailure.ExpiredLink)

        override suspend fun refreshSession(refreshToken: String): AuthOutcome<AuthSession> =
            AuthOutcome.Failure(AuthFailure.InvalidCredentials)

        override suspend fun loadUser(accessToken: String): AuthOutcome<AuthUser> =
            AuthOutcome.Failure(AuthFailure.ExpiredLink)

        override suspend fun updatePassword(
            accessToken: String,
            password: String
        ): AuthOutcome<AuthUser> = AuthOutcome.Failure(AuthFailure.ExpiredLink)

        override suspend fun requestEmailChange(
            accessToken: String,
            newEmail: String,
            redirectUri: String,
            codeChallenge: String
        ): AuthOutcome<AuthUser> = AuthOutcome.Failure(AuthFailure.ExpiredLink)

        override suspend fun loadDisplayName(
            accessToken: String,
            userId: String
        ): AuthOutcome<String> = AuthOutcome.Success("")

        override suspend fun updateDisplayName(
            accessToken: String,
            userId: String,
            displayName: String
        ): AuthOutcome<Unit> = AuthOutcome.Success(Unit)
    }

    private class NoOpScheduler : OfflineSyncScheduler {
        override fun trigger(workspaceId: String) = Unit
        override fun cancel(workspaceId: String) = Unit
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
