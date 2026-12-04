package com.yohai.careerpathmate.screens.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.auth.AuthActionResult
import com.yohai.careerpathmate.auth.AuthFailure
import com.yohai.careerpathmate.auth.AuthService
import com.yohai.careerpathmate.validation.AuthField
import com.yohai.careerpathmate.validation.AuthFieldErrors
import com.yohai.careerpathmate.validation.AuthValidation
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AuthMessage {
    Offline,
    InvalidCredentials,
    EmailNotConfirmed,
    RateLimited,
    ExpiredLink,
    AccountLinkRequired,
    NotConfigured,
    WeakPassword,
    GoogleCanceled,
    Resent,
    GenericError
}

sealed interface AuthEvent {
    data object SignedIn : AuthEvent
    data class ConfirmationRequired(val email: String) : AuthEvent
    data class PasswordResetSent(val email: String) : AuthEvent
    data object RecoveryCompleted : AuthEvent
    data class LaunchGoogle(val url: String) : AuthEvent
}

data class AuthFormState(
    val isSubmitting: Boolean = false,
    val isResending: Boolean = false,
    val message: AuthMessage? = null,
    val errors: AuthFieldErrors = AuthFieldErrors(),
    val resendCooldownSeconds: Int = 0
)

@HiltViewModel
class AuthFlowViewModel @Inject constructor(
    private val authService: AuthService
) : ViewModel() {

    private val _state = MutableStateFlow(AuthFormState())
    val state: StateFlow<AuthFormState> = _state

    private val _events = Channel<AuthEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var cooldownJob: Job? = null

    val isConfigured: Boolean
        get() = authService.isConfigured

    fun signIn(email: String, password: String) {
        if (_state.value.isSubmitting) return
        val validation = AuthValidation.signIn(email, password)
        _state.update {
            it.copy(errors = validation.errors, message = if (validation.isValid) null else it.message)
        }
        if (!validation.isValid) return

        launchAction {
            when (val result = authService.signIn(validation.email, validation.password)) {
                AuthActionResult.SignedIn -> _events.send(AuthEvent.SignedIn)
                is AuthActionResult.Failure -> {
                    if (result.failure == AuthFailure.EmailNotConfirmed) {
                        _events.send(AuthEvent.ConfirmationRequired(validation.email))
                    } else {
                        showFailure(result.failure)
                    }
                }

                else -> _state.update { it.copy(message = AuthMessage.GenericError) }
            }
        }
    }

    fun signUp(email: String, password: String, confirmPassword: String) {
        if (_state.value.isSubmitting) return
        val validation = AuthValidation.signUp(email, password, confirmPassword)
        _state.update {
            it.copy(errors = validation.errors, message = if (validation.isValid) null else it.message)
        }
        if (!validation.isValid) return

        launchAction {
            when (val result = authService.signUp(validation.email, validation.password)) {
                AuthActionResult.SignedIn -> _events.send(AuthEvent.SignedIn)
                is AuthActionResult.ConfirmationRequired ->
                    _events.send(AuthEvent.ConfirmationRequired(result.email))

                is AuthActionResult.Failure -> showFailure(result.failure)
                else -> _state.update { it.copy(message = AuthMessage.GenericError) }
            }
        }
    }

    fun sendPasswordReset(email: String) {
        if (_state.value.isSubmitting) return
        val validation = AuthValidation.email(email)
        _state.update {
            it.copy(errors = validation.errors, message = if (validation.isValid) null else it.message)
        }
        if (!validation.isValid) return

        launchAction {
            when (val result = authService.requestPasswordReset(validation.email)) {
                is AuthActionResult.PasswordResetSent ->
                    _events.send(AuthEvent.PasswordResetSent(result.email))

                is AuthActionResult.Failure -> showFailure(result.failure)
                else -> _state.update { it.copy(message = AuthMessage.GenericError) }
            }
        }
    }

    fun resendConfirmation(email: String) {
        if (!canResend()) return
        val validation = AuthValidation.email(email)
        if (!validation.isValid) {
            _state.update { it.copy(errors = validation.errors) }
            return
        }
        resend {
            when (val result = authService.resendConfirmation(validation.email)) {
                AuthActionResult.Success -> {
                    _state.update { it.copy(message = AuthMessage.Resent) }
                    startCooldown()
                }

                is AuthActionResult.Failure -> showFailure(result.failure)
                else -> _state.update { it.copy(message = AuthMessage.GenericError) }
            }
        }
    }

    fun resendPasswordReset(email: String) {
        if (!canResend()) return
        val validation = AuthValidation.email(email)
        if (!validation.isValid) {
            _state.update { it.copy(errors = validation.errors) }
            return
        }
        resend {
            when (val result = authService.requestPasswordReset(validation.email)) {
                is AuthActionResult.PasswordResetSent -> {
                    _state.update { it.copy(message = AuthMessage.Resent) }
                    startCooldown()
                }

                is AuthActionResult.Failure -> showFailure(result.failure)
                else -> _state.update { it.copy(message = AuthMessage.GenericError) }
            }
        }
    }

    fun completeRecovery(password: String, confirmPassword: String) {
        if (_state.value.isSubmitting) return
        val validation = AuthValidation.newPassword(password, confirmPassword)
        _state.update {
            it.copy(errors = validation.errors, message = if (validation.isValid) null else it.message)
        }
        if (!validation.isValid) return

        launchAction {
            when (val result = authService.completeRecovery(validation.password)) {
                AuthActionResult.SignedIn -> _events.send(AuthEvent.RecoveryCompleted)
                is AuthActionResult.Failure -> showFailure(result.failure)
                else -> _state.update { it.copy(message = AuthMessage.GenericError) }
            }
        }
    }

    fun startGoogleSignIn() {
        if (_state.value.isSubmitting) return
        launchAction {
            when (val result = authService.startGoogleSignIn()) {
                is AuthActionResult.GoogleStarted ->
                    _events.send(AuthEvent.LaunchGoogle(result.url))

                is AuthActionResult.Failure -> showFailure(result.failure)
                else -> _state.update { it.copy(message = AuthMessage.GenericError) }
            }
        }
    }

    fun onGoogleBrowserReturned() {
        if (authService.consumeGoogleCancellation()) {
            _state.update { it.copy(message = AuthMessage.GoogleCanceled, isSubmitting = false) }
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    fun discardRecovery() {
        authService.discardRecovery()
    }

    fun clearFieldError(field: AuthField) {
        _state.update { current ->
            current.copy(
                errors = when (field) {
                    AuthField.Email -> current.errors.copy(email = null)
                    AuthField.Password -> current.errors.copy(password = null)
                    AuthField.ConfirmPassword -> current.errors.copy(confirmPassword = null)
                }
            )
        }
    }

    private fun launchAction(block: suspend () -> Unit) {
        _state.update { it.copy(isSubmitting = true, message = null) }
        viewModelScope.launch {
            try {
                block()
            } finally {
                _state.update { it.copy(isSubmitting = false) }
            }
        }
    }

    private fun resend(block: suspend () -> Unit) {
        _state.update { it.copy(isResending = true, message = null) }
        viewModelScope.launch {
            try {
                block()
            } finally {
                _state.update { it.copy(isResending = false) }
            }
        }
    }

    private fun canResend(): Boolean =
        !_state.value.isSubmitting &&
                !_state.value.isResending &&
                _state.value.resendCooldownSeconds == 0

    private fun startCooldown() {
        cooldownJob?.cancel()
        cooldownJob = viewModelScope.launch {
            var remaining = RESEND_COOLDOWN_SECONDS
            while (remaining > 0) {
                _state.update { it.copy(resendCooldownSeconds = remaining) }
                delay(1_000)
                remaining -= 1
            }
            _state.update { it.copy(resendCooldownSeconds = 0) }
        }
    }

    private fun showFailure(failure: AuthFailure) {
        _state.update { it.copy(message = failure.toAuthMessage()) }
    }

    private companion object {
        const val RESEND_COOLDOWN_SECONDS = 60
    }
}

internal fun AuthFailure.toAuthMessage(): AuthMessage = when (this) {
    AuthFailure.Offline -> AuthMessage.Offline
    AuthFailure.InvalidCredentials -> AuthMessage.InvalidCredentials
    AuthFailure.EmailNotConfirmed -> AuthMessage.EmailNotConfirmed
    AuthFailure.RateLimited -> AuthMessage.RateLimited
    AuthFailure.ExpiredLink -> AuthMessage.ExpiredLink
    AuthFailure.AccountLinkRequired -> AuthMessage.AccountLinkRequired
    AuthFailure.NotConfigured -> AuthMessage.NotConfigured
    AuthFailure.WeakPassword -> AuthMessage.WeakPassword
    AuthFailure.OAuthCanceled -> AuthMessage.GoogleCanceled
    AuthFailure.ReauthenticationRequired -> AuthMessage.InvalidCredentials
    is AuthFailure.Server -> AuthMessage.GenericError
    AuthFailure.Unknown -> AuthMessage.GenericError
}
