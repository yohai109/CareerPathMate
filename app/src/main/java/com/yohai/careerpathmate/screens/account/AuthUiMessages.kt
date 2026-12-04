package com.yohai.careerpathmate.screens.account

import android.content.Context
import androidx.annotation.StringRes
import com.google.android.material.textfield.TextInputLayout
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.validation.AuthFieldError

fun AuthMessage.toUserMessage(context: Context): String = context.getString(
    when (this) {
        AuthMessage.Offline -> R.string.auth_error_offline
        AuthMessage.InvalidCredentials -> R.string.auth_error_invalid_credentials
        AuthMessage.EmailNotConfirmed -> R.string.auth_error_email_not_confirmed
        AuthMessage.RateLimited -> R.string.auth_error_rate_limited
        AuthMessage.ExpiredLink -> R.string.auth_error_expired_link
        AuthMessage.AccountLinkRequired -> R.string.auth_error_account_linking
        AuthMessage.NotConfigured -> R.string.auth_error_not_configured
        AuthMessage.WeakPassword -> R.string.auth_error_weak_password
        AuthMessage.GoogleCanceled -> R.string.auth_error_google_canceled
        AuthMessage.Resent -> R.string.auth_email_sent_message
        AuthMessage.GenericError -> R.string.auth_error_generic
    }
)

fun AuthFieldError.toUserMessage(context: Context): String = when (this) {
    AuthFieldError.Required -> context.getString(R.string.error_field_required)
    AuthFieldError.InvalidEmail -> context.getString(R.string.auth_field_invalid_email)
    is AuthFieldError.TooShort -> context.resources.getQuantityString(
        R.plurals.auth_field_password_too_short,
        minimum,
        minimum
    )

    is AuthFieldError.TooLong -> context.resources.getQuantityString(
        R.plurals.auth_field_too_long,
        maximum,
        maximum
    )
    AuthFieldError.Mismatch -> context.getString(R.string.auth_field_password_mismatch)
}

fun TextInputLayout.showError(
    context: Context,
    error: AuthFieldError?,
    @StringRes fallbackHintRes: Int
) {
    if (error == null) {
        isErrorEnabled = false
        this.error = null
        return
    }
    isErrorEnabled = true
    this.error = error.toUserMessage(context)
    hint = context.getString(fallbackHintRes)
}
