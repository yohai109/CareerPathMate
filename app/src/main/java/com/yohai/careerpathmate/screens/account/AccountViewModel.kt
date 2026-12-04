package com.yohai.careerpathmate.screens.account

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.accountdata.AccountDeletionOutcome
import com.yohai.careerpathmate.accountdata.AccountDeletionService
import com.yohai.careerpathmate.accountdata.AccountExportOutcome
import com.yohai.careerpathmate.accountdata.AccountExportSnapshot
import com.yohai.careerpathmate.accountdata.AccountExportWriteResult
import com.yohai.careerpathmate.accountdata.AccountExportWriter
import com.yohai.careerpathmate.accountdata.AccountExporter
import com.yohai.careerpathmate.auth.AuthActionResult
import com.yohai.careerpathmate.auth.AuthFailure
import com.yohai.careerpathmate.auth.AuthService
import com.yohai.careerpathmate.auth.AuthSessionState
import com.yohai.careerpathmate.auth.AuthUser
import com.yohai.careerpathmate.validation.AuthFieldError
import com.yohai.careerpathmate.validation.AuthFieldErrors
import com.yohai.careerpathmate.validation.AuthValidation
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AccountCredentialForm {
    None,
    EmailChange,
    PasswordChange
}

enum class AccountMessage {
    ProfileLoadFailed,
    DisplayNameSaved,
    PasswordUpdated,
    EmailVerificationSent,
    Offline,
    ReauthenticationRequired,
    InvalidCredentials,
    RateLimited,
    WeakPassword,
    NotConfigured,
    ExportSaved,
    ExportFailed,
    DeletionInProgress,
    DeletionFailed,
    Generic
}

sealed interface AccountEvent {
    data class LaunchExportPicker(val suggestedFileName: String) : AccountEvent
    data object AccountDeleted : AccountEvent
}

data class AccountUiState(
    val loading: Boolean = true,
    val configured: Boolean = true,
    val signedIn: Boolean = false,
    val displayName: String = "",
    val email: String? = null,
    val emailVerified: Boolean = false,
    val connectedMethods: List<String> = emptyList(),
    val profileLoading: Boolean = false,
    val canChangeEmail: Boolean = false,
    val canChangePassword: Boolean = false,
    val canAddPassword: Boolean = false,
    val displayNameEditing: Boolean = false,
    val displayNameDraft: String = "",
    val displayNameError: AuthFieldError? = null,
    val credentialForm: AccountCredentialForm = AccountCredentialForm.None,
    val currentPasswordError: AuthFieldError? = null,
    val errors: AuthFieldErrors = AuthFieldErrors(),
    val submitting: Boolean = false,
    val exporting: Boolean = false,
    val deletingAccount: Boolean = false,
    val message: AccountMessage? = null,
    val messageIsError: Boolean = true,
    val showProfileRetry: Boolean = false,
    val pendingEmailChange: String? = null
)

@HiltViewModel
class AccountViewModel @Inject constructor(
    private val authService: AuthService,
    private val exporter: AccountExporter,
    private val exportWriter: AccountExportWriter,
    private val deletionService: AccountDeletionService
) : ViewModel() {

    /** Test/lightweight constructor; production Hilt always injects the full lifecycle. */
    constructor(authService: AuthService) : this(
        authService,
        UnavailableExporter,
        UnavailableExportWriter,
        UnavailableDeletionService
    )

    private data class LocalState(
        val userId: String? = null,
        val profileLoading: Boolean = false,
        val showProfileRetry: Boolean = false,
        val displayNameEditing: Boolean = false,
        val displayNameDraft: String = "",
        val displayNameError: AuthFieldError? = null,
        val credentialForm: AccountCredentialForm = AccountCredentialForm.None,
        val currentPasswordError: AuthFieldError? = null,
        val errors: AuthFieldErrors = AuthFieldErrors(),
        val submitting: Boolean = false,
        val exporting: Boolean = false,
        val deletingAccount: Boolean = false,
        val message: AccountMessage? = null,
        val messageIsError: Boolean = true,
        val pendingEmailChange: String? = null
    )

    private val local = MutableStateFlow(LocalState())
    private val _events = MutableSharedFlow<AccountEvent>(extraBufferCapacity = 2)
    val events = _events.asSharedFlow()
    private var observedUserId: String? = null
    private var preparedExport: AccountExportSnapshot? = null

    val state: StateFlow<AccountUiState> = combine(
        authService.sessionState,
        local
    ) { sessionState, localState ->
        reduce(sessionState, localState)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AccountUiState(configured = authService.isConfigured)
    )

    val isConfigured: Boolean
        get() = authService.isConfigured

    init {
        viewModelScope.launch {
            authService.sessionState.collect { sessionState ->
                val user = (sessionState as? AuthSessionState.SignedIn)?.session?.user
                if (user?.id != observedUserId) {
                    observedUserId = user?.id
                    local.value = LocalState(userId = user?.id)
                    if (user != null) loadProfile()
                } else if (user != null) {
                    local.update { current ->
                        if (current.pendingEmailChange.equals(user.email, ignoreCase = true)) {
                            current.copy(
                                pendingEmailChange = null,
                                credentialForm = AccountCredentialForm.None,
                                message = null
                            )
                        } else {
                            current
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            authService.restoreSession()
        }
    }

    fun beginDisplayNameEdit() {
        val current = state.value
        if (!current.signedIn || current.submitting) return
        local.update {
            it.copy(
                displayNameEditing = true,
                displayNameDraft = current.displayName,
                displayNameError = null,
                message = null,
                showProfileRetry = false
            )
        }
    }

    fun onDisplayNameDraftChanged(displayName: String) {
        local.update {
            it.copy(displayNameDraft = displayName, displayNameError = null)
        }
    }

    fun saveDisplayName() {
        val current = state.value
        if (!current.signedIn || current.submitting) return
        val normalized = current.displayNameDraft.trim()
        if (normalized.length > DISPLAY_NAME_MAX_LENGTH) {
            local.update {
                it.copy(displayNameError = AuthFieldError.TooLong(DISPLAY_NAME_MAX_LENGTH))
            }
            return
        }
        submit({
            authService.updateDisplayName(normalized)
        }) { result ->
            when (result) {
                AuthActionResult.Success -> {
                    local.update {
                        it.copy(
                            displayNameEditing = false,
                            displayNameDraft = normalized,
                            displayNameError = null,
                            message = AccountMessage.DisplayNameSaved,
                            messageIsError = false
                        )
                    }
                }

                is AuthActionResult.Failure -> showFailure(result.failure)
                else -> showMessage(AccountMessage.Generic)
            }
        }
    }

    fun cancelDisplayNameEdit() {
        local.update {
            it.copy(displayNameEditing = false, displayNameError = null)
        }
    }

    fun beginEmailChange() {
        if (!state.value.canChangeEmail || state.value.submitting) return
        local.update {
            it.copy(
                credentialForm = AccountCredentialForm.EmailChange,
                errors = AuthFieldErrors(),
                currentPasswordError = null,
                message = null,
                showProfileRetry = false
            )
        }
    }

    fun beginPasswordChange() {
        val current = state.value
        if ((!current.canChangePassword && !current.canAddPassword) || current.submitting) {
            return
        }
        local.update {
            it.copy(
                credentialForm = AccountCredentialForm.PasswordChange,
                errors = AuthFieldErrors(),
                currentPasswordError = null,
                message = null,
                showProfileRetry = false
            )
        }
    }

    fun cancelCredentialForm() {
        local.update {
            it.copy(
                credentialForm = AccountCredentialForm.None,
                errors = AuthFieldErrors(),
                currentPasswordError = null
            )
        }
    }

    fun requestEmailChange(newEmail: String, currentPassword: String) {
        val current = state.value
        if (!current.signedIn || !current.canChangeEmail || current.submitting) return
        val validation = AuthValidation.email(newEmail)
        val currentPasswordError = if (currentPassword.isEmpty()) {
            AuthFieldError.Required
        } else {
            null
        }
        if (!validation.isValid || currentPasswordError != null) {
            local.update {
                it.copy(
                    errors = validation.errors,
                    currentPasswordError = currentPasswordError
                )
            }
            return
        }

        submit({
            authService.requestEmailChange(validation.email, currentPassword)
        }) { result ->
            when (result) {
                is AuthActionResult.ConfirmationRequired -> {
                    local.update {
                        it.copy(
                            credentialForm = AccountCredentialForm.None,
                            errors = AuthFieldErrors(),
                            currentPasswordError = null,
                            pendingEmailChange = result.email,
                            message = AccountMessage.EmailVerificationSent,
                            messageIsError = false
                        )
                    }
                }

                is AuthActionResult.Failure -> showFailure(result.failure)
                else -> showMessage(AccountMessage.Generic)
            }
        }
    }

    fun updatePassword(currentPassword: String, newPassword: String, confirmPassword: String) {
        val current = state.value
        if (!current.signedIn ||
            (!current.canChangePassword && !current.canAddPassword) ||
            current.submitting
        ) {
            return
        }
        val validation = AuthValidation.newPassword(newPassword, confirmPassword)
        val currentPasswordError = if (current.canChangePassword && currentPassword.isEmpty()) {
            AuthFieldError.Required
        } else {
            null
        }
        if (!validation.isValid || currentPasswordError != null) {
            local.update {
                it.copy(
                    errors = validation.errors,
                    currentPasswordError = currentPasswordError
                )
            }
            return
        }

        submit({
            authService.updatePassword(
                currentPassword = if (current.canChangePassword) currentPassword else null,
                newPassword = validation.password
            )
        }) { result ->
            when (result) {
                AuthActionResult.Success -> {
                    local.update {
                        it.copy(
                            credentialForm = AccountCredentialForm.None,
                            errors = AuthFieldErrors(),
                            currentPasswordError = null,
                            message = AccountMessage.PasswordUpdated,
                            messageIsError = false
                        )
                    }
                }

                is AuthActionResult.Failure -> showFailure(result.failure)
                else -> showMessage(AccountMessage.Generic)
            }
        }
    }

    fun retryProfile() {
        if (local.value.profileLoading) return
        loadProfile()
    }

    fun clearMessage() {
        local.update { it.copy(message = null) }
    }

    fun signOut() {
        if (local.value.submitting) return
        submit({
            authService.signOut()
        }) { result ->
            if (result is AuthActionResult.Failure) {
                showFailure(result.failure)
            } else {
                local.value = LocalState()
            }
        }
    }

    fun requestExport() {
        val current = state.value
        if (!current.signedIn || current.submitting || current.exporting) return
        preparedExport = null
        local.update {
            it.copy(exporting = true, message = null, showProfileRetry = false)
        }
        viewModelScope.launch {
            val outcome = try {
                exporter.prepare()
            } catch (_: Exception) {
                AccountExportOutcome.Failed("export_failed")
            }
            when (outcome) {
                is AccountExportOutcome.Ready -> {
                    preparedExport = outcome.snapshot
                    local.update { it.copy(exporting = false) }
                    _events.emit(
                        AccountEvent.LaunchExportPicker(outcome.snapshot.fileName)
                    )
                }

                AccountExportOutcome.NotSignedIn,
                AccountExportOutcome.WorkspaceChanged -> {
                    local.update {
                        it.copy(
                            exporting = false,
                            message = AccountMessage.ExportFailed,
                            messageIsError = true
                        )
                    }
                }

                is AccountExportOutcome.Failed -> {
                    local.update {
                        it.copy(
                            exporting = false,
                            message = AccountMessage.ExportFailed,
                            messageIsError = true
                        )
                    }
                }
            }
        }
    }

    fun writeExport(uri: Uri) {
        val snapshot = preparedExport
        if (snapshot == null) {
            local.update {
                it.copy(
                    exporting = false,
                    message = AccountMessage.ExportFailed,
                    messageIsError = true
                )
            }
            return
        }
        preparedExport = null
        local.update {
            it.copy(exporting = true, message = null, showProfileRetry = false)
        }
        viewModelScope.launch {
            val outcome = try {
                exportWriter.write(uri, snapshot.json)
            } catch (_: Exception) {
                AccountExportWriteResult.Failed("write_failed")
            }
            local.update {
                it.copy(
                    exporting = false,
                    message = when (outcome) {
                        AccountExportWriteResult.Success -> AccountMessage.ExportSaved
                        AccountExportWriteResult.Cancelled -> null
                        is AccountExportWriteResult.Failed -> AccountMessage.ExportFailed
                    },
                    messageIsError = outcome !is AccountExportWriteResult.Success
                )
            }
        }
    }

    fun cancelExport() {
        preparedExport = null
        local.update { it.copy(exporting = false) }
    }

    fun deleteAccount(currentPassword: String?) {
        val current = state.value
        if (!current.signedIn || current.submitting || current.deletingAccount) return
        local.update {
            it.copy(
                submitting = true,
                deletingAccount = true,
                message = null,
                showProfileRetry = false
            )
        }
        viewModelScope.launch {
            val outcome = try {
                deletionService.deleteAccount(currentPassword)
            } catch (_: Exception) {
                AccountDeletionOutcome.Failed("delete_failed")
            }
            when (outcome) {
                AccountDeletionOutcome.Completed -> {
                    preparedExport = null
                    local.value = LocalState()
                    _events.emit(AccountEvent.AccountDeleted)
                }

                AccountDeletionOutcome.NeedsFreshAuthentication -> {
                    local.update {
                        it.copy(
                            submitting = false,
                            deletingAccount = false,
                            message = AccountMessage.ReauthenticationRequired,
                            messageIsError = true
                        )
                    }
                }

                AccountDeletionOutcome.InProgress -> {
                    local.update {
                        it.copy(
                            submitting = false,
                            deletingAccount = false,
                            message = AccountMessage.DeletionInProgress,
                            messageIsError = false
                        )
                    }
                }

                AccountDeletionOutcome.Offline -> {
                    local.update {
                        it.copy(
                            submitting = false,
                            deletingAccount = false,
                            message = AccountMessage.Offline,
                            messageIsError = true
                        )
                    }
                }

                AccountDeletionOutcome.NotSignedIn -> {
                    local.value = LocalState()
                }

                is AccountDeletionOutcome.Failed -> {
                    local.update {
                        it.copy(
                            submitting = false,
                            deletingAccount = false,
                            message = AccountMessage.DeletionFailed,
                            messageIsError = true
                        )
                    }
                }
            }
        }
    }

    private fun loadProfile() {
        val loadingUserId = observedUserId ?: return
        local.update {
            it.copy(
                profileLoading = true,
                showProfileRetry = false,
                message = if (it.message == AccountMessage.ProfileLoadFailed) null else it.message
            )
        }
        viewModelScope.launch {
            val result = try {
                authService.refreshProfile()
            } catch (_: Exception) {
                AuthActionResult.Failure(AuthFailure.Unknown)
            }
            local.update {
                if (it.userId != loadingUserId) {
                    it
                } else {
                    it.copy(
                        profileLoading = false,
                        showProfileRetry = result is AuthActionResult.Failure,
                        message = if (result is AuthActionResult.Failure) {
                            AccountMessage.ProfileLoadFailed
                        } else {
                            it.message
                        },
                        messageIsError = if (result is AuthActionResult.Failure) {
                            true
                        } else {
                            it.messageIsError
                        }
                    )
                }
            }
        }
    }

    private fun submit(
        block: suspend () -> AuthActionResult,
        onResult: (AuthActionResult) -> Unit
    ) {
        if (local.value.submitting) return
        local.update {
            it.copy(submitting = true, message = null, showProfileRetry = false)
        }
        viewModelScope.launch {
            val result = try {
                block()
            } catch (_: Exception) {
                AuthActionResult.Failure(AuthFailure.Unknown)
            }
            local.update { it.copy(submitting = false) }
            onResult(result)
        }
    }

    private fun showFailure(failure: AuthFailure) {
        local.update {
            it.copy(
                message = failure.toAccountMessage(),
                messageIsError = true
            )
        }
    }

    private fun showMessage(message: AccountMessage) {
        local.update {
            it.copy(message = message, messageIsError = true)
        }
    }

    private fun reduce(
        sessionState: AuthSessionState,
        localState: LocalState
    ): AccountUiState {
        val configured = authService.isConfigured
        return when (sessionState) {
            AuthSessionState.Loading -> AccountUiState(
                loading = true,
                configured = configured
            )

            AuthSessionState.Guest -> AccountUiState(
                loading = false,
                configured = configured,
                signedIn = false
            )

            is AuthSessionState.SignedIn -> {
                val user = sessionState.session.user
                val localBelongsToUser = localState.userId == user.id
                val hasEmailIdentity = user.hasEmailPasswordIdentity
                AccountUiState(
                    loading = false,
                    configured = configured,
                    signedIn = true,
                    displayName = user.displayName,
                    email = user.email,
                    emailVerified = user.emailVerified,
                    connectedMethods = orderedProviders(user),
                    profileLoading = localBelongsToUser && localState.profileLoading,
                    canChangeEmail = hasEmailIdentity,
                    canChangePassword = hasEmailIdentity,
                    canAddPassword = !hasEmailIdentity,
                    displayNameEditing = localBelongsToUser && localState.displayNameEditing,
                    displayNameDraft = if (localBelongsToUser &&
                        localState.displayNameEditing
                    ) {
                        localState.displayNameDraft
                    } else {
                        user.displayName
                    },
                    displayNameError = if (localBelongsToUser) {
                        localState.displayNameError
                    } else {
                        null
                    },
                    credentialForm = if (localBelongsToUser) {
                        localState.credentialForm
                    } else {
                        AccountCredentialForm.None
                    },
                    currentPasswordError = if (localBelongsToUser) {
                        localState.currentPasswordError
                    } else {
                        null
                    },
                    errors = if (localBelongsToUser) {
                        localState.errors
                    } else {
                        AuthFieldErrors()
                    },
                    submitting = localBelongsToUser && localState.submitting,
                    exporting = localBelongsToUser && localState.exporting,
                    deletingAccount = localBelongsToUser && localState.deletingAccount,
                    message = if (localBelongsToUser) localState.message else null,
                    messageIsError = localState.messageIsError,
                    showProfileRetry = localBelongsToUser && localState.showProfileRetry,
                    pendingEmailChange = if (localBelongsToUser) {
                        localState.pendingEmailChange
                    } else {
                        null
                    }
                )
            }
        }
    }

    private fun orderedProviders(user: AuthUser): List<String> {
        val order = listOf("email", "google")
        return user.providers.sortedWith(
            compareBy(
                { provider -> order.indexOf(provider.lowercase()).takeIf { it >= 0 } ?: order.size },
                { it.lowercase() }
            )
        )
    }

    private companion object {
        const val DISPLAY_NAME_MAX_LENGTH = 200
    }
}

internal fun AuthFailure.toAccountMessage(): AccountMessage = when (this) {
    AuthFailure.Offline -> AccountMessage.Offline
    AuthFailure.InvalidCredentials -> AccountMessage.InvalidCredentials
    AuthFailure.ReauthenticationRequired -> AccountMessage.ReauthenticationRequired
    AuthFailure.RateLimited -> AccountMessage.RateLimited
    AuthFailure.WeakPassword -> AccountMessage.WeakPassword
    AuthFailure.NotConfigured -> AccountMessage.NotConfigured
    else -> AccountMessage.Generic
}

private object UnavailableExporter : AccountExporter {
    override suspend fun prepare(): AccountExportOutcome =
        AccountExportOutcome.Failed("not_available")
}

private object UnavailableExportWriter : AccountExportWriter {
    override suspend fun write(uri: Uri, content: String): AccountExportWriteResult =
        AccountExportWriteResult.Failed("not_available")
}

private object UnavailableDeletionService : AccountDeletionService {
    override suspend fun deleteAccount(currentPassword: String?): AccountDeletionOutcome =
        AccountDeletionOutcome.Failed("not_available")
}
