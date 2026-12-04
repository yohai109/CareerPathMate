package com.yohai.careerpathmate.accountdata

import com.yohai.careerpathmate.local.workspace.Workspace
import java.nio.charset.StandardCharsets
import java.util.UUID

sealed interface AccountDeletionRemoteResult {
    data object Completed : AccountDeletionRemoteResult
    data object InProgress : AccountDeletionRemoteResult
    data object AuthenticationRequired : AccountDeletionRemoteResult
    data object NotFound : AccountDeletionRemoteResult
    data object Offline : AccountDeletionRemoteResult
    data class Rejected(val code: String) : AccountDeletionRemoteResult
}

sealed interface AccountDeletionOutcome {
    data object Completed : AccountDeletionOutcome
    data object NotSignedIn : AccountDeletionOutcome
    data object NeedsFreshAuthentication : AccountDeletionOutcome
    data object InProgress : AccountDeletionOutcome
    data object Offline : AccountDeletionOutcome
    data class Failed(val reason: String) : AccountDeletionOutcome
}

interface AccountDeletionGateway {
    suspend fun requestDeletion(
        accessToken: String,
        requestId: String
    ): AccountDeletionRemoteResult

    suspend fun status(requestId: String): AccountDeletionRemoteResult
}

interface AccountLocalDataPurger {
    suspend fun purge(workspace: Workspace)
}

interface AccountDeletionService {
    suspend fun deleteAccount(currentPassword: String?): AccountDeletionOutcome
}

interface DeletedAccountReconciler {
    /** Purges local rows only after the trusted server confirms this account was deleted. */
    suspend fun purgeIfVerifiedDeleted(accountId: String): Boolean
}

/**
 * Stable per-account idempotency key. A retry after process death or a lost response
 * therefore uses the same server receipt instead of starting a second deletion.
 */
object AccountDeletionRequestId {
    fun forAccount(accountId: String): String {
        require(accountId.isNotBlank()) { "An account id is required" }
        val bytes = "careerpathmate-account-deletion:$accountId"
            .toByteArray(StandardCharsets.UTF_8)
        return UUID.nameUUIDFromBytes(bytes).toString()
    }
}
