package com.yohai.careerpathmate.screens.sync

import androidx.annotation.StringRes
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.sync.SyncOverallStatus
import com.yohai.careerpathmate.sync.SyncUserMessage

@StringRes
fun SyncOverallStatus.labelRes(): Int = when (this) {
    SyncOverallStatus.Hidden -> R.string.sync_status_hidden
    SyncOverallStatus.NotSynced -> R.string.sync_status_not_synced
    SyncOverallStatus.Syncing -> R.string.sync_status_syncing
    SyncOverallStatus.Synced -> R.string.sync_status_synced
    SyncOverallStatus.Pending -> R.string.sync_status_pending
    SyncOverallStatus.Failed -> R.string.sync_status_failed
    SyncOverallStatus.Conflict -> R.string.sync_status_conflict
    SyncOverallStatus.NeedsReauthentication -> R.string.sync_status_needs_reauth
}

@StringRes
fun SyncUserMessage.messageRes(): Int = when (this) {
    SyncUserMessage.SyncSucceeded -> R.string.sync_message_succeeded
    SyncUserMessage.SyncFailed -> R.string.sync_message_failed
    SyncUserMessage.ReauthenticationRequired -> R.string.sync_message_reauthentication
    SyncUserMessage.NotSignedIn -> R.string.sync_message_not_signed_in
    SyncUserMessage.ConflictApplied -> R.string.sync_conflict_applied
    SyncUserMessage.ConflictNeedsReview -> R.string.sync_conflict_needs_review
    SyncUserMessage.ConflictMissingChoices -> R.string.sync_conflict_missing_choices
    SyncUserMessage.ConflictGone -> R.string.sync_conflict_gone
    SyncUserMessage.ConflictInvalid -> R.string.sync_conflict_invalid
    SyncUserMessage.RestoredAsNew -> R.string.sync_conflict_restored
    SyncUserMessage.RestoreUnavailable -> R.string.sync_conflict_restore_unavailable
    SyncUserMessage.Discarded -> R.string.sync_conflict_discarded
}

@StringRes
fun fieldLabelRes(field: String): Int = when (field) {
    "company_name" -> R.string.company_name_label
    "contact_name" -> R.string.contact_name_label
    "description" -> R.string.company_description_label
    "status" -> R.string.status_label
    "location" -> R.string.location_label
    "name" -> R.string.step_description_label
    "step_date" -> R.string.date_label
    "job_id" -> R.string.sync_field_job
    else -> R.string.sync_field_unknown
}
