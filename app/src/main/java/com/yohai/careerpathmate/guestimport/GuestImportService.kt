package com.yohai.careerpathmate.guestimport

import com.yohai.careerpathmate.local.model.GuestImportSessionEntity
import com.yohai.careerpathmate.local.model.GuestImportStatus

/**
 * Read model for the import screen. A missing [session] means the user has not confirmed an
 * import yet; it does not mean guest rows were changed.
 */
data class GuestImportOverview(
    val guestJobCount: Int,
    val guestStepCount: Int,
    val session: GuestImportSessionEntity?
)

sealed interface GuestImportStartResult {
    data object NoGuestData : GuestImportStartResult
    data object NotSignedIn : GuestImportStartResult
    data object AlreadyCompleted : GuestImportStartResult
    data class Started(val sessionId: String) : GuestImportStartResult
    data class Existing(val sessionId: String) : GuestImportStartResult
    data class Failed(val message: String) : GuestImportStartResult
}

data class GuestImportRunResult(
    val status: GuestImportStatus?,
    val message: String? = null
)

/**
 * Consent-based guest import boundary used by the UI and the process-resume hook.
 *
 * Snapshotting is separate from copying so "Not now" cannot create an upload, and a confirmed
 * import can be inspected and resumed from durable session/item rows.
 */
interface GuestImportService {
    suspend fun loadOverview(): GuestImportOverview

    /** Commits an immutable snapshot of guest records. No account row/outbox is written yet. */
    suspend fun startImport(): GuestImportStartResult

    /** Copies pending snapshot groups and enqueues complete job/step groups for sync. */
    suspend fun resumePendingImport(): GuestImportRunResult

    /** Requeues locally failed groups and rejected outbox mutations, then resumes. */
    suspend fun retryImport(): GuestImportRunResult
}
