package com.yohai.careerpathmate.accountdata

/**
 * A consistent, user-facing export of the signed-in account's server-confirmed records.
 *
 * The JSON contains only jobs and steps that have a successful cloud snapshot. Pending or
 * failed local edits and unresolved conflicts are counted in [excludedPendingEdits] and
 * [excludedConflicts] and are deliberately absent from [json].
 */
data class AccountExportSnapshot(
    val fileName: String,
    val json: String,
    val jobCount: Int,
    val stepCount: Int,
    val excludedPendingEdits: Int,
    val excludedConflicts: Int
)

sealed interface AccountExportOutcome {
    data class Ready(val snapshot: AccountExportSnapshot) : AccountExportOutcome
    data object NotSignedIn : AccountExportOutcome
    data object WorkspaceChanged : AccountExportOutcome
    data class Failed(val reason: String) : AccountExportOutcome
}

sealed interface AccountExportWriteResult {
    data object Success : AccountExportWriteResult
    data object Cancelled : AccountExportWriteResult
    data class Failed(val reason: String) : AccountExportWriteResult
}
