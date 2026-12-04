package com.yohai.careerpathmate.auth

import androidx.room.Room
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.dao.SyncDao
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOperation
import com.yohai.careerpathmate.local.model.SyncOutboxEntity
import com.yohai.careerpathmate.local.model.SyncOutboxStatus
import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.sync.OfflineSyncScheduler
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Sign-out is a session boundary, not a data migration.
 *
 * A queued account edit must survive the switch to guest, remain invisible to guest and to a
 * different account, and become visible again only when the same user signs back in.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountSignOutOutboxTest {

    private lateinit var database: MainDatabase
    private lateinit var syncDao: SyncDao
    private lateinit var workspace: WorkspaceManager
    private lateinit var store: InMemoryStore
    private lateinit var repository: AuthRepository

    private val accountA = "user-a"
    private val accountB = "user-b"
    private val config = AuthConfig(
        baseUrl = "https://project.supabase.co",
        anonKey = "public-anon-key",
        redirectScheme = "careerpathmate"
    )

    @Before
    fun setUp() = runBlocking {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            MainDatabase::class.java
        ).allowMainThreadQueries().build()
        syncDao = database.syncDao()
        workspace = WorkspaceManager()
        store = InMemoryStore()
        val api = FakeAuthApi()
        api.signInResult = AuthOutcome.Success(session(accountA))
        repository = AuthRepository(api, store, config, workspace, NoOpScheduler())
        repository.signIn("a@example.com", "password")
        Unit
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun signOutKeepsQueuedEditsPrivateAndSameUserResumeSeesThem() = runBlocking {
        queueEdit(accountA)
        assertEquals(1, pending(accountA).size)

        repository.signOut()

        assertTrue(workspace.current().workspace.isGuest)
        assertNull(store.loadSession())
        assertEquals(1, pending(accountA).size)
        assertEquals(0, pendingForGuest().size)
        assertEquals(0, pending(accountB).size)

        // Another account never inherits account A's queue.
        workspace.openAccount(accountB)
        assertEquals(0, pending(accountB).size)

        workspace.signOut()
        repository.signIn("a@example.com", "password")

        assertEquals(Workspace.account(accountA), workspace.current().workspace)
        assertEquals(1, pending(accountA).size)
    }

    private suspend fun queueEdit(accountId: String) {
        syncDao.upsertOutbox(
            SyncOutboxEntity(
                mutationId = "mutation-1",
                workspaceId = Workspace.account(accountId).id,
                entityType = SyncEntityType.Job,
                entityId = "job-1",
                parentId = null,
                operation = SyncOperation.Create,
                payload = "{}",
                baseRevision = null,
                createdAt = 1L
            )
        )
    }

    private suspend fun pending(accountId: String) =
        syncDao.getOutbox(Workspace.account(accountId).id, SyncOutboxStatus.Pending)

    private suspend fun pendingForGuest() =
        syncDao.getOutbox(Workspace.GUEST_ID, SyncOutboxStatus.Pending)

    private fun session(userId: String) = AuthSession(
        accessToken = "access-$userId",
        refreshToken = "refresh-$userId",
        user = AuthUser(
            id = userId,
            email = "$userId@example.com",
            emailVerified = true,
            providers = setOf("email")
        )
    )

    private class NoOpScheduler : OfflineSyncScheduler {
        override fun trigger(workspaceId: String) = Unit
        override fun cancel(workspaceId: String) = Unit
    }

    private class FakeAuthApi : AuthApi {
        var signInResult: AuthOutcome<AuthSession> =
            AuthOutcome.Failure(AuthFailure.InvalidCredentials)

        override suspend fun signIn(email: String, password: String) = signInResult

        override suspend fun signUp(
            email: String,
            password: String,
            redirectUri: String,
            codeChallenge: String
        ): AuthOutcome<SignUpResult> = AuthOutcome.Success(SignUpResult(null, email))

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
