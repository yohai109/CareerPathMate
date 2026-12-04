package com.yohai.careerpathmate.screens.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.auth.AuthService
import com.yohai.careerpathmate.auth.AuthSessionState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AccountUiState(
    val loading: Boolean = true,
    val signedIn: Boolean = false,
    val email: String? = null,
    val configured: Boolean = true
)

@HiltViewModel
class AccountViewModel @Inject constructor(
    private val authService: AuthService
) : ViewModel() {

    val state: StateFlow<AccountUiState> = authService.sessionState
        .map { sessionState ->
            when (sessionState) {
                AuthSessionState.Loading -> AccountUiState(
                    loading = true,
                    configured = authService.isConfigured
                )

                AuthSessionState.Guest -> AccountUiState(
                    loading = false,
                    signedIn = false,
                    configured = authService.isConfigured
                )

                is AuthSessionState.SignedIn -> AccountUiState(
                    loading = false,
                    signedIn = true,
                    email = sessionState.session.user.email,
                    configured = authService.isConfigured
                )
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AccountUiState(configured = authService.isConfigured)
        )

    init {
        viewModelScope.launch {
            authService.restoreSession()
        }
    }
}
