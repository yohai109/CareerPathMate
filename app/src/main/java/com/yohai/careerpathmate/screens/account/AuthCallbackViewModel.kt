package com.yohai.careerpathmate.screens.account

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.auth.AuthActionResult
import com.yohai.careerpathmate.auth.AuthService
import com.yohai.careerpathmate.auth.PendingAuthFlow
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface AuthCallbackUiState {
    data object Processing : AuthCallbackUiState
    data object SignedIn : AuthCallbackUiState
    data class Recovery(val email: String?) : AuthCallbackUiState
    data class Failure(
        val message: AuthMessage,
        val email: String?
    ) : AuthCallbackUiState
}

/**
 * Handles a redirect exactly once per saved-state lifetime.
 *
 * The result is persisted in [SavedStateHandle] before the screen navigates, so an activity or
 * process recreation cannot exchange a single-use code again or reopen a stale success screen.
 */
@HiltViewModel
class AuthCallbackViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val authService: AuthService
) : ViewModel() {

    private val _state = MutableStateFlow(restoreState() ?: AuthCallbackUiState.Processing)
    val state: StateFlow<AuthCallbackUiState> = _state

    private var started = false

    fun start(rawUri: String?) {
        if (started || savedStateHandle.get<String>(KEY_RESULT) != null) return
        started = true

        if (rawUri.isNullOrBlank()) {
            publishFailure(AuthMessage.ExpiredLink)
            return
        }
        savedStateHandle[KEY_CALLBACK_URI] = rawUri
        viewModelScope.launch {
            when (val result = authService.handleCallback(rawUri)) {
                AuthActionResult.SignedIn -> publishSignedIn()
                is AuthActionResult.RecoveryReady -> publishRecovery(result.email)
                is AuthActionResult.Failure -> publishFailure(result.failure.toAuthMessage())
                else -> publishFailure(AuthMessage.GenericError)
            }
        }
    }

    fun pendingEmail(): String? = authService.pendingEmail()

    fun pendingPurpose(): PendingAuthFlow? = authService.pendingPurpose()

    private fun publishSignedIn() {
        savedStateHandle[KEY_RESULT] = RESULT_SIGNED_IN
        _state.value = AuthCallbackUiState.SignedIn
    }

    private fun publishRecovery(email: String?) {
        savedStateHandle[KEY_RESULT] = RESULT_RECOVERY
        savedStateHandle[KEY_EMAIL] = email.orEmpty()
        _state.value = AuthCallbackUiState.Recovery(email?.takeIf { it.isNotBlank() })
    }

    private fun publishFailure(message: AuthMessage) {
        val email = authService.pendingEmail()
        savedStateHandle[KEY_RESULT] = RESULT_FAILURE
        savedStateHandle[KEY_MESSAGE] = message.name
        savedStateHandle[KEY_EMAIL] = email.orEmpty()
        _state.value = AuthCallbackUiState.Failure(message, email)
    }

    private fun restoreState(): AuthCallbackUiState? {
        val email = savedStateHandle.get<String>(KEY_EMAIL)?.takeIf { it.isNotBlank() }
        return when (savedStateHandle.get<String>(KEY_RESULT)) {
            RESULT_SIGNED_IN -> AuthCallbackUiState.SignedIn
            RESULT_RECOVERY -> AuthCallbackUiState.Recovery(email)
            RESULT_FAILURE -> {
                val message = savedStateHandle.get<String>(KEY_MESSAGE)
                    ?.let { runCatching { AuthMessage.valueOf(it) }.getOrNull() }
                    ?: AuthMessage.GenericError
                AuthCallbackUiState.Failure(message, email)
            }

            else -> null
        }
    }

    private companion object {
        const val KEY_RESULT = "auth_callback_result"
        const val KEY_CALLBACK_URI = "auth_callback_uri"
        const val KEY_MESSAGE = "auth_callback_message"
        const val KEY_EMAIL = "auth_callback_email"
        const val RESULT_SIGNED_IN = "signed_in"
        const val RESULT_RECOVERY = "recovery"
        const val RESULT_FAILURE = "failure"
    }
}
