package com.yohai.careerpathmate.screens.account

import android.content.Context
import com.yohai.careerpathmate.R

fun AccountMessage.toUserMessage(context: Context): String = context.getString(
    when (this) {
        AccountMessage.ProfileLoadFailed -> R.string.account_profile_load_failed
        AccountMessage.DisplayNameSaved -> R.string.account_display_name_saved
        AccountMessage.PasswordUpdated -> R.string.account_password_updated
        AccountMessage.EmailVerificationSent -> R.string.account_email_verification_sent
        AccountMessage.Offline -> R.string.auth_error_offline
        AccountMessage.ReauthenticationRequired -> R.string.account_reauthentication_required
        AccountMessage.InvalidCredentials -> R.string.auth_error_invalid_credentials
        AccountMessage.RateLimited -> R.string.auth_error_rate_limited
        AccountMessage.WeakPassword -> R.string.auth_error_weak_password
        AccountMessage.NotConfigured -> R.string.auth_error_not_configured
        AccountMessage.ExportSaved -> R.string.account_export_saved
        AccountMessage.ExportFailed -> R.string.account_export_failed
        AccountMessage.DeletionInProgress -> R.string.account_delete_in_progress
        AccountMessage.DeletionFailed -> R.string.account_delete_failed
        AccountMessage.Generic -> R.string.auth_error_generic
    }
)

fun providerLabel(context: Context, provider: String): String = when (provider.lowercase()) {
    "email", "password" -> context.getString(R.string.account_method_email)
    "google" -> context.getString(R.string.account_method_google)
    else -> context.getString(R.string.account_method_other, provider)
}
