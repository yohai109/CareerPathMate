package com.yohai.careerpathmate.sync

import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOperation

/**
 * Narrow boundary consumed by the sync engine. The account/Auth layer (#68) only has to
 * supply a verified account id and a currently valid access token. No owner id is ever sent
 * to Supabase; the server derives it from this token.
 */
data class SyncSession(
    val accountId: String,
    val accessToken: String
)

interface SyncSessionProvider {
    suspend fun session(): SyncSession
}

class SyncAuthExpiredException(message: String = "The account session has expired") :
    Exception(message)

/** A network/5xx/rate-limit failure. The outbox and cursor stay unchanged for a retry. */
class SyncTransientException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

/** A permanent server validation failure. Other records keep syncing. */
class SyncPermanentException(
    val code: String,
    message: String = code
) : Exception(message)

class SyncConflictException(
    val currentRevision: Long?
) : Exception("revision_conflict")

class SyncRecordExistsException : Exception("record_already_exists")

data class SyncMutation(
    val mutationId: String,
    val entityType: SyncEntityType,
    val entityId: String,
    val parentId: String?,
    val operation: SyncOperation,
    /** Server-shaped JSON snapshot for create/update; null for delete. */
    val payload: String?,
    val baseRevision: Long?
)

data class SyncDeletedStep(
    val id: String,
    val revision: Long
)

data class SyncPushResult(
    val revision: Long,
    val changeSeq: Long?,
    val deleted: Boolean,
    val deletedSteps: List<SyncDeletedStep> = emptyList(),
    val replayed: Boolean = false
)

/**
 * One server change feed row from `pull_changes`. [payload] is null for a deletion.
 */
data class SyncChange(
    val seq: Long,
    val entityType: SyncEntityType,
    val recordId: String,
    val revision: Long,
    val deleted: Boolean,
    val payload: String?,
    val changedAt: String? = null
)

interface SyncRemote {
    suspend fun push(session: SyncSession, mutation: SyncMutation): SyncPushResult

    suspend fun pull(session: SyncSession, sinceSeq: Long, limit: Int): List<SyncChange>
}

sealed interface SyncRunResult {
    data class Success(
        val pushed: Int,
        val pulled: Int,
        val failed: Int
    ) : SyncRunResult

    data object NoAccount : SyncRunResult

    data class NeedsReauthentication(val message: String? = null) : SyncRunResult

    data class RetryableFailure(val cause: Throwable) : SyncRunResult
}

/** Fired after a local write commits, so WorkManager can enqueue a network-constrained run. */
fun interface SyncMutationTrigger {
    fun onLocalMutation(workspaceId: String)
}

fun interface SyncClock {
    fun now(): Long
}

fun interface SyncIdGenerator {
    fun newId(): String
}
