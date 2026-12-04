package com.yohai.careerpathmate.accountdata

import com.yohai.careerpathmate.auth.AuthActionResult
import com.yohai.careerpathmate.auth.AuthFailure
import com.yohai.careerpathmate.auth.AuthService
import com.yohai.careerpathmate.auth.AuthSessionState
import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class AccountDeletionRepository @Inject constructor(
    private val authService: AuthService,
    private val workspaceManager: WorkspaceManager,
    private val gateway: AccountDeletionGateway,
    private val purger: AccountLocalDataPurger
) : AccountDeletionService {

    private val mutex = Mutex()

    override suspend fun deleteAccount(
        currentPassword: String?
    ): AccountDeletionOutcome = mutex.withLock {
        val workspace = workspaceManager.current().workspace
        if (workspace.isGuest) return AccountDeletionOutcome.NotSignedIn
        val accountId = workspace.accountId ?: return AccountDeletionOutcome.NotSignedIn

        val sessionBefore = (authService.sessionState.value as? AuthSessionState.SignedIn)
            ?.session
            ?: return AccountDeletionOutcome.NotSignedIn
        if (sessionBefore.user.id != accountId) {
            return AccountDeletionOutcome.NotSignedIn
        }

        when (val fresh = authService.reauthenticateForDeletion(currentPassword)) {
            AuthActionResult.Success -> Unit
            is AuthActionResult.Failure -> {
                return if (fresh.failure is AuthFailure.Offline) {
                    AccountDeletionOutcome.Offline
                } else {
                    AccountDeletionOutcome.NeedsFreshAuthentication
                }
            }

            else -> return AccountDeletionOutcome.NeedsFreshAuthentication
        }

        val session = (authService.sessionState.value as? AuthSessionState.SignedIn)?.session
            ?: return AccountDeletionOutcome.NeedsFreshAuthentication
        val requestId = AccountDeletionRequestId.forAccount(accountId)

        return when (val result = gateway.requestDeletion(session.accessToken, requestId)) {
            AccountDeletionRemoteResult.Completed -> finalize(workspace)
            AccountDeletionRemoteResult.InProgress -> AccountDeletionOutcome.InProgress
            AccountDeletionRemoteResult.AuthenticationRequired -> {
                // The identity may already be gone because a previous response was lost.
                resolveWithStatus(accountId, workspace, AccountDeletionOutcome.NeedsFreshAuthentication)
            }

            AccountDeletionRemoteResult.Offline -> {
                resolveWithStatus(accountId, workspace, AccountDeletionOutcome.Offline)
            }

            AccountDeletionRemoteResult.NotFound -> AccountDeletionOutcome.Failed("not_found")
            is AccountDeletionRemoteResult.Rejected -> AccountDeletionOutcome.Failed(result.code)
        }
    }

    private suspend fun resolveWithStatus(
        accountId: String,
        workspace: Workspace,
        fallback: AccountDeletionOutcome
    ): AccountDeletionOutcome = when (
        gateway.status(AccountDeletionRequestId.forAccount(accountId))
    ) {
        AccountDeletionRemoteResult.Completed -> finalize(workspace)
        AccountDeletionRemoteResult.InProgress -> AccountDeletionOutcome.InProgress
        else -> fallback
    }

    private suspend fun finalize(workspace: Workspace): AccountDeletionOutcome {
        // Clear only the confirmed-deleted account workspace before ending the session.
        purger.purge(workspace)
        return when (authService.signOut()) {
            AuthActionResult.Success -> AccountDeletionOutcome.Completed
            else -> AccountDeletionOutcome.Failed("sign_out_failed")
        }
    }
}
