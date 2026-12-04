package com.yohai.careerpathmate.accountdata

import android.content.Context
import androidx.room.Room
import com.yohai.careerpathmate.auth.AuthActionResult
import com.yohai.careerpathmate.auth.AuthFailure
import com.yohai.careerpathmate.auth.AuthService
import com.yohai.careerpathmate.auth.AuthSession
import com.yohai.careerpathmate.auth.AuthSessionState
import com.yohai.careerpathmate.auth.AuthUser
import com.yohai.careerpathmate.auth.PendingAuthFlow
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.model.GuestImportItemEntity
import com.yohai.careerpathmate.local.model.GuestImportSessionEntity
import com.yohai.careerpathmate.local.model.GuestImportStatus
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.local.model.SyncConflictEntity
import com.yohai.careerpathmate.local.model.SyncCursorEntity
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOperation
import com.yohai.careerpathmate.local.model.SyncOutboxEntity
import com.yohai.careerpathmate.local.model.SyncOutboxStatus
import com.yohai.careerpathmate.local.model.SyncRecordEntity
import com.yohai.careerpathmate.local.model.SyncTombstoneEntity
import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import java.util.Calendar
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountDeletionRepositoryTest {

    private lateinit var database: MainDatabase
    private lateinit var workspaceManager: WorkspaceManager
    private lateinit var authService: FakeAuthService
    private lateinit var gateway: FakeGateway
    private lateinit var purger: RoomAccountLocalDataPurger
    private lateinit var repository: AccountDeletionRepository

    private val accountA = Workspace.account("account-a")
    private val accountB = Workspace.account("account-b")

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, MainDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        workspaceManager = WorkspaceManager()
        workspaceManager.openAccount("account-a")
        authService = FakeAuthService(workspaceManager, "account-a")
        gateway = FakeGateway()
        purger = RoomAccountLocalDataPurger(
            database,
            database.syncDao(),
            database.guestImportDao()
        )
        repository = AccountDeletionRepository(
            authService,
            workspaceManager,
            gateway,
            purger
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun failedFreshAuthenticationNeverCallsTheServerOrPurges() = runBlocking {
        seedWorkspace(accountA.id)
        authService.reauthenticationResult =
            AuthActionResult.Failure(AuthFailure.ReauthenticationRequired)

        val outcome = repository.deleteAccount("wrong-password")

        assertEquals(AccountDeletionOutcome.NeedsFreshAuthentication, outcome)
        assertEquals(0, gateway.requestCalls)
        assertTrue(database.jobsDao().getAll(accountA.id).first().isNotEmpty())
        assertEquals(0, authService.signOutCalls)
    }

    @Test
    fun confirmedDeletionPurgesOnlyTheMatchingWorkspaceThenSignsOut() = runBlocking {
        seedWorkspace(accountA.id)
        seedWorkspace(accountB.id)
        seedWorkspace(Workspace.GUEST_ID)
        gateway.requestResult = AccountDeletionRemoteResult.Completed

        val outcome = repository.deleteAccount("correct-password")

        assertEquals(AccountDeletionOutcome.Completed, outcome)
        assertEquals(1, gateway.requestCalls)
        assertEquals(
            AccountDeletionRequestId.forAccount("account-a"),
            gateway.lastRequestId
        )
        assertTrue(database.jobsDao().getAll(accountA.id).first().isEmpty())
        assertTrue(database.syncDao().getSteps(accountA.id).isEmpty())
        assertTrue(
            database.syncDao()
                .getOutbox(accountA.id, SyncOutboxStatus.Pending)
                .isEmpty()
        )
        assertTrue(database.syncDao().getRecords(accountA.id).isEmpty())
        assertTrue(database.syncDao().getTombstones(accountA.id).isEmpty())
        assertEquals(null, database.syncDao().getCursor(accountA.id))
        assertTrue(database.syncDao().getConflicts(accountA.id).isEmpty())
        assertEquals(null, database.guestImportDao().getLatestSession(accountA.id))

        // Guest and another account are untouched.
        assertFalse(database.jobsDao().getAll(accountB.id).first().isEmpty())
        assertFalse(database.jobsDao().getAll(Workspace.GUEST_ID).first().isEmpty())
        assertEquals(
            1,
            database.syncDao()
                .getOutbox(accountB.id, SyncOutboxStatus.Pending)
                .size
        )

        assertEquals(1, authService.signOutCalls)
        assertTrue(workspaceManager.current().workspace.isGuest)
    }

    @Test
    fun lostResponseIsFinalizedThroughTheSameRetryReceipt() = runBlocking {
        seedWorkspace(accountA.id)
        gateway.requestResult = AccountDeletionRemoteResult.Offline
        gateway.statusResult = AccountDeletionRemoteResult.Completed

        val outcome = repository.deleteAccount("correct-password")

        assertEquals(AccountDeletionOutcome.Completed, outcome)
        assertEquals(1, gateway.statusCalls)
        assertEquals(
            AccountDeletionRequestId.forAccount("account-a"),
            gateway.lastStatusRequestId
        )
        assertTrue(database.jobsDao().getAll(accountA.id).first().isEmpty())
        assertEquals(1, authService.signOutCalls)
    }

    @Test
    fun inProgressDeletionKeepsLocalDataForSafeRetry() = runBlocking {
        seedWorkspace(accountA.id)
        gateway.requestResult = AccountDeletionRemoteResult.InProgress

        val outcome = repository.deleteAccount("correct-password")

        assertEquals(AccountDeletionOutcome.InProgress, outcome)
        assertFalse(database.jobsDao().getAll(accountA.id).first().isEmpty())
        assertEquals(0, authService.signOutCalls)
    }

    @Test
    fun oldExpiredResponseUsesStatusBeforeAskingForFreshAuthentication() = runBlocking {
        seedWorkspace(accountA.id)
        gateway.requestResult = AccountDeletionRemoteResult.AuthenticationRequired
        gateway.statusResult = AccountDeletionRemoteResult.InProgress

        val outcome = repository.deleteAccount("correct-password")

        assertEquals(AccountDeletionOutcome.InProgress, outcome)
        assertEquals(1, gateway.statusCalls)
        assertFalse(database.jobsDao().getAll(accountA.id).first().isEmpty())
        assertEquals(0, authService.signOutCalls)
    }

    @Test
    fun reconcilerPurgesOnlyAfterACompletedServerReceipt() = runBlocking {
        seedWorkspace(accountA.id)
        seedWorkspace(Workspace.GUEST_ID)
        val reconciler = RoomDeletedAccountReconciler(gateway, purger)

        gateway.statusResult = AccountDeletionRemoteResult.InProgress
        assertFalse(reconciler.purgeIfVerifiedDeleted("account-a"))
        assertFalse(database.jobsDao().getAll(accountA.id).first().isEmpty())

        gateway.statusResult = AccountDeletionRemoteResult.Completed
        assertTrue(reconciler.purgeIfVerifiedDeleted("account-a"))
        assertTrue(database.jobsDao().getAll(accountA.id).first().isEmpty())
        assertFalse(database.jobsDao().getAll(Workspace.GUEST_ID).first().isEmpty())
    }

    @Test
    fun deletionRequestIdIsStablePerAccountAndDistinctAcrossAccounts() {
        val first = AccountDeletionRequestId.forAccount("account-a")
        val retryAfterProcessDeath = AccountDeletionRequestId.forAccount("account-a")
        val other = AccountDeletionRequestId.forAccount("account-b")

        assertEquals(first, retryAfterProcessDeath)
        assertNotEquals(first, other)
    }

    private suspend fun seedWorkspace(workspaceId: String) {
        val suffix = workspaceId.substringAfterLast(':')
        val jobsDao = database.jobsDao()
        val stepsDao = database.stepsDao()
        val syncDao = database.syncDao()
        jobsDao.upsert(
            JobEntity(
                id = "job-$suffix",
                companyName = "Acme",
                contactName = "",
                description = "",
                workspaceId = workspaceId
            )
        )
        stepsDao.upsert(
            JobStepEntity(
                id = "step-$suffix",
                date = Calendar.getInstance(),
                name = "Applied",
                status = StepStatus.Current,
                location = StepLocation.Remote,
                jobId = "job-$suffix",
                workspaceId = workspaceId
            )
        )
        syncDao.upsertOutbox(
            SyncOutboxEntity(
                mutationId = "mutation-$suffix",
                workspaceId = workspaceId,
                entityType = SyncEntityType.Job,
                entityId = "job-$suffix",
                parentId = null,
                operation = SyncOperation.Update,
                payload = "{}",
                baseRevision = 1,
                createdAt = 1
            )
        )
        syncDao.upsertRecord(
            SyncRecordEntity(
                workspaceId = workspaceId,
                entityType = SyncEntityType.Job,
                entityId = "job-$suffix",
                serverRevision = 1,
                deleted = false,
                payload = "{}",
                updatedAt = 1
            )
        )
        syncDao.upsertTombstone(
            SyncTombstoneEntity(
                workspaceId = workspaceId,
                entityType = SyncEntityType.Step,
                entityId = "tombstone-$suffix",
                revision = 1,
                deletedAt = 1
            )
        )
        syncDao.upsertCursor(SyncCursorEntity(workspaceId = workspaceId, updatedAt = 1))
        syncDao.upsertConflict(
            SyncConflictEntity(
                workspaceId = workspaceId,
                entityType = SyncEntityType.Job,
                entityId = "job-$suffix",
                parentId = null,
                localPayload = "{}",
                serverPayload = "{}",
                basePayload = "{}",
                serverRevision = 1,
                serverDeleted = false,
                createdAt = 1,
                updatedAt = 1
            )
        )
        val sessionId = "import-$suffix"
        database.guestImportDao().upsertSession(
            GuestImportSessionEntity(
                id = sessionId,
                accountWorkspaceId = workspaceId,
                sourceWorkspaceId = Workspace.GUEST_ID,
                status = GuestImportStatus.Completed,
                totalJobs = 1,
                totalSteps = 0,
                createdAt = 1,
                updatedAt = 1
            )
        )
        database.guestImportDao().upsertItems(
            listOf(
                GuestImportItemEntity(
                    sessionId = sessionId,
                    entityType = SyncEntityType.Job,
                    sourceId = "guest-job",
                    targetId = "target-job",
                    payload = "{}",
                    position = 1,
                    updatedAt = 1
                )
            )
        )
    }

    private class FakeGateway : AccountDeletionGateway {
        var requestResult: AccountDeletionRemoteResult =
            AccountDeletionRemoteResult.Completed
        var statusResult: AccountDeletionRemoteResult = AccountDeletionRemoteResult.NotFound
        var requestCalls = 0
        var statusCalls = 0
        var lastRequestId: String? = null
        var lastStatusRequestId: String? = null

        override suspend fun requestDeletion(
            accessToken: String,
            requestId: String
        ): AccountDeletionRemoteResult {
            requestCalls += 1
            lastRequestId = requestId
            return requestResult
        }

        override suspend fun status(requestId: String): AccountDeletionRemoteResult {
            statusCalls += 1
            lastStatusRequestId = requestId
            return statusResult
        }
    }

    private class FakeAuthService(
        private val workspaceManager: WorkspaceManager,
        accountId: String
    ) : AuthService {
        private val signedIn = AuthSessionState.SignedIn(
            AuthSession(
                accessToken = "access-token",
                refreshToken = "refresh-token",
                user = AuthUser(
                    id = accountId,
                    email = "person@example.com",
                    emailVerified = true,
                    providers = setOf("email")
                )
            )
        )
        private val flow = MutableStateFlow<AuthSessionState>(signedIn)
        override val sessionState: StateFlow<AuthSessionState> = flow
        override val isConfigured: Boolean = true
        var reauthenticationResult: AuthActionResult = AuthActionResult.Success
        var signOutCalls = 0

        override suspend fun reauthenticateForDeletion(
            currentPassword: String?
        ): AuthActionResult = reauthenticationResult

        override suspend fun signOut(): AuthActionResult {
            signOutCalls += 1
            flow.value = AuthSessionState.Guest
            workspaceManager.signOut()
            return AuthActionResult.Success
        }

        override suspend fun restoreSession() = Unit
        override suspend fun signIn(email: String, password: String) = AuthActionResult.SignedIn
        override suspend fun signUp(email: String, password: String) = AuthActionResult.SignedIn
        override suspend fun requestPasswordReset(email: String) =
            AuthActionResult.PasswordResetSent(email)

        override suspend fun resendConfirmation(email: String) = AuthActionResult.Success
        override suspend fun startGoogleSignIn() =
            AuthActionResult.GoogleStarted("https://example.com")

        override suspend fun handleCallback(rawUri: String) =
            AuthActionResult.Failure(AuthFailure.ExpiredLink)

        override suspend fun completeRecovery(password: String) = AuthActionResult.SignedIn
        override suspend fun refreshProfile() = AuthActionResult.Success
        override suspend fun updateDisplayName(displayName: String) = AuthActionResult.Success
        override suspend fun requestEmailChange(
            newEmail: String,
            currentPassword: String?
        ) = AuthActionResult.ConfirmationRequired(newEmail)

        override suspend fun updatePassword(
            currentPassword: String?,
            newPassword: String
        ) = AuthActionResult.Success

        override fun pendingEmail(): String? = null
        override fun pendingRecoveryEmail(): String? = null
        override fun pendingPurpose(): PendingAuthFlow? = null
        override fun discardRecovery() = Unit
        override fun consumeGoogleCancellation(): Boolean = false
    }
}
