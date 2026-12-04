package com.yohai.careerpathmate.auth

import com.yohai.careerpathmate.accountdata.DeletedAccountReconciler
import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.sync.OfflineSyncScheduler
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the authenticated session and is the only place that opens an account workspace.
 *
 * An account workspace is opened only after Auth returns a session whose email is confirmed.
 * Guest data remains active while a confirmation link is pending, after a canceled Google
 * sign-in, and after every failure or expired callback.
 */
@Singleton
class AuthRepository @Inject constructor(
    private val api: AuthApi,
    private val store: AuthSessionStore,
    private val config: AuthConfig,
    private val workspaceManager: WorkspaceManager,
    private val syncScheduler: OfflineSyncScheduler,
    private val deletedAccountReconciler: DeletedAccountReconciler
) : AuthService {

    /**
     * Source-compatible constructor for tests and lightweight callers that do not need
     * deleted-account reconciliation. Production Hilt injection always uses the primary
     * constructor above.
     */
    constructor(
        api: AuthApi,
        store: AuthSessionStore,
        config: AuthConfig,
        workspaceManager: WorkspaceManager,
        syncScheduler: OfflineSyncScheduler
    ) : this(
        api,
        store,
        config,
        workspaceManager,
        syncScheduler,
        object : DeletedAccountReconciler {
            override suspend fun purgeIfVerifiedDeleted(accountId: String): Boolean = false
        }
    )

    private val mutex = Mutex()
    private val _sessionState = MutableStateFlow<AuthSessionState>(AuthSessionState.Loading)
    override val sessionState: StateFlow<AuthSessionState> = _sessionState

    override val isConfigured: Boolean
        get() = config.isConfigured

    /** The verified session currently exposed to the app, without any token refresh side effect. */
    fun currentSession(): AuthSession? =
        (_sessionState.value as? AuthSessionState.SignedIn)?.session

    private var restoreAttempted = false

    @Volatile
    private var callbackReceived = false

    @Volatile
    private var googleFlowActive = false

    override suspend fun restoreSession() {
        mutex.withLock {
            if (restoreAttempted) return
            restoreAttempted = true

            if (!config.isConfigured) {
                _sessionState.value = AuthSessionState.Guest
                return
            }
            // A pending recovery link must never reopen the previous account workspace.
            val recovery = store.loadRecoverySession()
            if (recovery != null) {
                val age = System.currentTimeMillis() - recovery.createdAtMillis
                if (age in 0..RECOVERY_SESSION_MAX_AGE_MILLIS) {
                    _sessionState.value = AuthSessionState.Guest
                    return
                }
                store.clearRecoverySession()
            }

            val stored = store.loadSession()
            if (stored == null) {
                _sessionState.value = AuthSessionState.Guest
                return
            }

            when (val refreshed = api.refreshSession(stored.refreshToken)) {
                is AuthOutcome.Success -> {
                    val session = refreshed.value
                    if (session.user.emailVerified) {
                        store.saveSession(StoredSession.from(session))
                        workspaceManager.openAccount(session.user.id)
                        _sessionState.value = AuthSessionState.SignedIn(session)
                    } else {
                        clearStoredSession()
                    }
                }

                is AuthOutcome.Failure -> {
                    // Keep the encrypted refresh token through an outage, but never expose the
                    // account workspace until a refresh succeeds.
                    if (refreshed.failure !is AuthFailure.Offline &&
                        refreshed.failure !is AuthFailure.Server
                    ) {
                        // Another device may have permanently deleted this account. Only a
                        // trusted status receipt for the deterministic request id authorizes
                        // clearing the matching local workspace.
                        runCatching {
                            deletedAccountReconciler.purgeIfVerifiedDeleted(stored.userId)
                        }
                        clearStoredSession()
                    }
                    _sessionState.value = AuthSessionState.Guest
                }
            }
        }
    }

    override suspend fun signIn(email: String, password: String): AuthActionResult =
        mutex.withLock {
            if (!config.isConfigured) return AuthActionResult.Failure(AuthFailure.NotConfigured)
            when (val result = api.signIn(email.trim(), password)) {
                is AuthOutcome.Success -> activate(result.value)
                is AuthOutcome.Failure -> AuthActionResult.Failure(result.failure)
            }
        }

    override suspend fun signUp(email: String, password: String): AuthActionResult =
        mutex.withLock {
            if (!config.isConfigured) return AuthActionResult.Failure(AuthFailure.NotConfigured)

            val normalizedEmail = email.trim()
            val verifier = Pkce.newVerifier()
            val pending = PendingAuthFlowState(
                verifier = verifier,
                state = Pkce.newState(),
                purpose = PendingAuthFlow.Confirmation,
                email = normalizedEmail,
                createdAtMillis = System.currentTimeMillis()
            )
            store.savePendingFlow(pending)

            when (val result = api.signUp(
                email = normalizedEmail,
                password = password,
                redirectUri = config.callbackUri,
                codeChallenge = Pkce.challenge(verifier)
            )) {
                is AuthOutcome.Success -> {
                    val session = result.value.session
                    if (session != null) {
                        store.clearPendingFlow()
                        activate(session)
                    } else {
                        AuthActionResult.ConfirmationRequired(
                            result.value.email?.takeIf { it.isNotBlank() } ?: normalizedEmail
                        )
                    }
                }

                is AuthOutcome.Failure -> {
                    store.clearPendingFlow()
                    AuthActionResult.Failure(result.failure)
                }
            }
        }

    override suspend fun requestPasswordReset(email: String): AuthActionResult =
        mutex.withLock {
            if (!config.isConfigured) return AuthActionResult.Failure(AuthFailure.NotConfigured)

            val normalizedEmail = email.trim()
            val verifier = Pkce.newVerifier()
            store.savePendingFlow(
                PendingAuthFlowState(
                    verifier = verifier,
                    state = Pkce.newState(),
                    purpose = PendingAuthFlow.Recovery,
                    email = normalizedEmail,
                    createdAtMillis = System.currentTimeMillis()
                )
            )

            when (val result = api.requestPasswordReset(
                email = normalizedEmail,
                redirectUri = config.callbackUri,
                codeChallenge = Pkce.challenge(verifier)
            )) {
                is AuthOutcome.Success -> AuthActionResult.PasswordResetSent(normalizedEmail)
                is AuthOutcome.Failure -> {
                    store.clearPendingFlow()
                    AuthActionResult.Failure(result.failure)
                }
            }
        }

    override suspend fun resendConfirmation(email: String): AuthActionResult =
        mutex.withLock {
            if (!config.isConfigured) return AuthActionResult.Failure(AuthFailure.NotConfigured)

            val verifier = Pkce.newVerifier()
            val pending = PendingAuthFlowState(
                verifier = verifier,
                state = Pkce.newState(),
                purpose = PendingAuthFlow.Confirmation,
                email = email.trim(),
                createdAtMillis = System.currentTimeMillis()
            )
            when (val result = api.resendConfirmation(
                email = email.trim(),
                redirectUri = config.callbackUri,
                codeChallenge = Pkce.challenge(verifier)
            )) {
                is AuthOutcome.Success -> {
                    // Only replace the previous verifier after the resend is accepted, so an
                    // offline failure leaves an already-delivered link exchangeable.
                    store.savePendingFlow(pending)
                    AuthActionResult.Success
                }

                is AuthOutcome.Failure -> AuthActionResult.Failure(result.failure)
            }
        }

    override suspend fun startGoogleSignIn(): AuthActionResult =
        mutex.withLock {
            if (!config.isConfigured) return AuthActionResult.Failure(AuthFailure.NotConfigured)

            val verifier = Pkce.newVerifier()
            val state = Pkce.newState()
            store.savePendingFlow(
                PendingAuthFlowState(
                    verifier = verifier,
                    state = state,
                    purpose = PendingAuthFlow.Google,
                    email = null,
                    createdAtMillis = System.currentTimeMillis()
                )
            )
            callbackReceived = false
            googleFlowActive = true
            AuthActionResult.GoogleStarted(
                config.authorizeUrl(
                    challenge = Pkce.challenge(verifier),
                    state = state
                )
            )
        }

    override suspend fun handleCallback(rawUri: String): AuthActionResult =
        mutex.withLock {
            callbackReceived = true
            googleFlowActive = false

            val callback = AuthCallbackParser.parse(rawUri)
                ?: return AuthActionResult.Failure(AuthFailure.ExpiredLink)
            if (callback.isError) {
                return AuthActionResult.Failure(mapCallbackError(callback.errorCode))
            }
            if (!callback.hasSessionMaterial) {
                return AuthActionResult.Failure(AuthFailure.ExpiredLink)
            }
            if (!config.isConfigured) {
                return AuthActionResult.Failure(AuthFailure.NotConfigured)
            }

            val pending = store.loadPendingFlow()

            val sessionResult = when {
                !callback.code.isNullOrBlank() -> {
                    val verifier = pending?.verifier
                        ?: return AuthActionResult.Failure(AuthFailure.ExpiredLink)
                    api.exchangeCode(callback.code, verifier)
                }

                !callback.accessToken.isNullOrBlank() -> {
                    val refreshToken = callback.refreshToken
                        ?: return AuthActionResult.Failure(AuthFailure.ExpiredLink)
                    when (val user = api.loadUser(callback.accessToken)) {
                        is AuthOutcome.Success -> AuthOutcome.Success(
                            AuthSession(callback.accessToken, refreshToken, user.value)
                        )

                        is AuthOutcome.Failure -> user
                    }
                }

                else -> AuthOutcome.Failure(AuthFailure.ExpiredLink)
            }

            val session = when (sessionResult) {
                is AuthOutcome.Success -> sessionResult.value
                is AuthOutcome.Failure -> {
                    store.clearPendingFlow()
                    return AuthActionResult.Failure(sessionResult.failure)
                }
            }

            val recovery = callback.kind == AuthCallbackKind.Recovery ||
                    (callback.kind == AuthCallbackKind.Unknown &&
                            pending?.purpose == PendingAuthFlow.Recovery)

            if (recovery) {
                store.saveRecoverySession(
                    StoredRecoverySession(
                        session = StoredSession.from(session),
                        createdAtMillis = System.currentTimeMillis()
                    )
                )
                store.clearPendingFlow()
                return AuthActionResult.RecoveryReady(
                    session.user.email ?: pending?.email.orEmpty()
                )
            }

            store.clearPendingFlow()
            activate(session)
        }

    override suspend fun completeRecovery(password: String): AuthActionResult =
        mutex.withLock {
            if (!config.isConfigured) return AuthActionResult.Failure(AuthFailure.NotConfigured)
            val recovery = store.loadRecoverySession()
                ?: return AuthActionResult.Failure(AuthFailure.ExpiredLink)
            if (System.currentTimeMillis() - recovery.createdAtMillis >
                RECOVERY_SESSION_MAX_AGE_MILLIS
            ) {
                store.clearRecoverySession()
                return AuthActionResult.Failure(AuthFailure.ExpiredLink)
            }
            val existing = recovery.session.toAuthSession()

            when (val result = api.updatePassword(existing.accessToken, password)) {
                is AuthOutcome.Success -> {
                    val user = result.value
                    val session = existing.copy(
                        user = user.copy(
                            email = user.email ?: existing.user.email,
                            emailVerified = user.emailVerified || existing.user.emailVerified,
                            providers = if (user.providers.isEmpty()) {
                                existing.user.providers
                            } else {
                                user.providers
                            },
                            displayName = user.displayName.ifBlank {
                                existing.user.displayName
                            }
                        )
                    )
                    store.clearRecoverySession()
                    store.clearPendingFlow()
                    activate(session)
                }

                is AuthOutcome.Failure -> {
                    if (result.failure == AuthFailure.InvalidCredentials ||
                        result.failure is AuthFailure.Server
                    ) {
                        AuthActionResult.Failure(AuthFailure.ExpiredLink)
                    } else {
                        AuthActionResult.Failure(result.failure)
                    }
                }
            }
        }

    override suspend fun refreshProfile(): AuthActionResult = mutex.withLock {
        if (!config.isConfigured) return AuthActionResult.Failure(AuthFailure.NotConfigured)
        val session = currentSession()
            ?: return AuthActionResult.Failure(AuthFailure.ReauthenticationRequired)
        when (val result = api.loadDisplayName(session.accessToken, session.user.id)) {
            is AuthOutcome.Success -> {
                publishUser(session, session.user.copy(displayName = result.value))
                AuthActionResult.Success
            }

            is AuthOutcome.Failure -> AuthActionResult.Failure(result.failure)
        }
    }

    override suspend fun updateDisplayName(displayName: String): AuthActionResult =
        mutex.withLock {
            if (!config.isConfigured) return AuthActionResult.Failure(AuthFailure.NotConfigured)
            val session = currentSession()
                ?: return AuthActionResult.Failure(AuthFailure.ReauthenticationRequired)
            val normalized = displayName.trim()
            if (normalized.length > DISPLAY_NAME_MAX_LENGTH) {
                return AuthActionResult.Failure(AuthFailure.Unknown)
            }

            when (
                val result = api.updateDisplayName(
                    session.accessToken,
                    session.user.id,
                    normalized
                )
            ) {
                is AuthOutcome.Success -> {
                    publishUser(session, session.user.copy(displayName = normalized))
                    AuthActionResult.Success
                }

                is AuthOutcome.Failure -> AuthActionResult.Failure(result.failure)
            }
        }

    override suspend fun requestEmailChange(
        newEmail: String,
        currentPassword: String?
    ): AuthActionResult = mutex.withLock {
        if (!config.isConfigured) return AuthActionResult.Failure(AuthFailure.NotConfigured)
        val session = currentSession()
            ?: return AuthActionResult.Failure(AuthFailure.ReauthenticationRequired)
        if (!session.user.hasEmailPasswordIdentity) {
            // An email link alone is not proof of ownership. The user must add a password
            // first, which is offered as a separate eligible action.
            return AuthActionResult.Failure(AuthFailure.ReauthenticationRequired)
        }
        val fresh = when (val result = freshSession(session, currentPassword)) {
            is AuthOutcome.Success -> result.value
            is AuthOutcome.Failure -> return AuthActionResult.Failure(result.failure)
        }
        val normalizedEmail = newEmail.trim()
        if (normalizedEmail.equals(session.user.email, ignoreCase = true)) {
            return AuthActionResult.Failure(AuthFailure.Unknown)
        }

        val verifier = Pkce.newVerifier()
        val pending = PendingAuthFlowState(
            verifier = verifier,
            state = Pkce.newState(),
            purpose = PendingAuthFlow.EmailChange,
            email = normalizedEmail,
            createdAtMillis = System.currentTimeMillis()
        )
        store.savePendingFlow(pending)

        when (
            val result = api.requestEmailChange(
                accessToken = fresh.accessToken,
                newEmail = normalizedEmail,
                redirectUri = config.callbackUri,
                codeChallenge = Pkce.challenge(verifier)
            )
        ) {
            is AuthOutcome.Success -> {
                // Supabase keeps the old address active until both confirmation links are
                // opened. Do not replace the session email before the callback proves it.
                publishUser(fresh, fresh.user)
                AuthActionResult.ConfirmationRequired(normalizedEmail)
            }

            is AuthOutcome.Failure -> {
                store.clearPendingFlow()
                AuthActionResult.Failure(result.failure)
            }
        }
    }

    override suspend fun updatePassword(
        currentPassword: String?,
        newPassword: String
    ): AuthActionResult = mutex.withLock {
        if (!config.isConfigured) return AuthActionResult.Failure(AuthFailure.NotConfigured)
        val session = currentSession()
            ?: return AuthActionResult.Failure(AuthFailure.ReauthenticationRequired)

        val authenticated = if (session.user.hasEmailPasswordIdentity) {
            when (val result = freshSession(session, currentPassword)) {
                is AuthOutcome.Success -> result.value
                is AuthOutcome.Failure -> return AuthActionResult.Failure(result.failure)
            }
        } else {
            session
        }

        when (val result = api.updatePassword(authenticated.accessToken, newPassword)) {
            is AuthOutcome.Success -> {
                val updatedUser = mergeUser(authenticated.user, result.value)
                    .let { user ->
                        // Adding a password to a Google-only account creates an email
                        // identity; reflect it immediately so the next settings render is
                        // eligible for the email/password actions.
                        if (!authenticated.user.hasEmailPasswordIdentity) {
                            user.copy(
                                providers = user.providers + EMAIL_PROVIDER,
                                displayName = user.displayName.ifBlank {
                                    authenticated.user.displayName
                                }
                            )
                        } else {
                            user
                        }
                    }
                publishUser(authenticated, updatedUser)
                AuthActionResult.Success
            }

            is AuthOutcome.Failure -> AuthActionResult.Failure(result.failure)
        }
    }

    override suspend fun signOut(): AuthActionResult = mutex.withLock {
        val activeWorkspace = workspaceManager.current().workspace
        if (!activeWorkspace.isGuest) syncScheduler.cancel(activeWorkspace.id)
        val accountId = currentSession()?.user?.id ?: store.loadSession()?.userId
        if (accountId != null && Workspace.account(accountId).id != activeWorkspace.id) {
            syncScheduler.cancel(Workspace.account(accountId).id)
        }
        store.clearSession()
        store.clearRecoverySession()
        store.clearPendingFlow()
        workspaceManager.signOut()
        _sessionState.value = AuthSessionState.Guest
        AuthActionResult.Success
    }

    override suspend fun reauthenticateForDeletion(
        currentPassword: String?
    ): AuthActionResult = mutex.withLock {
        if (!config.isConfigured) return AuthActionResult.Failure(AuthFailure.NotConfigured)
        val session = currentSession()
            ?: return AuthActionResult.Failure(AuthFailure.ReauthenticationRequired)
        if (!session.user.hasEmailPasswordIdentity) {
            // A Google-only identity must add a password first; the settings screen offers
            // that action. This keeps the same strong user-presence proof for deletion.
            return AuthActionResult.Failure(AuthFailure.ReauthenticationRequired)
        }
        val email = session.user.email
            ?: return AuthActionResult.Failure(AuthFailure.ReauthenticationRequired)
        if (currentPassword.isNullOrEmpty()) {
            return AuthActionResult.Failure(AuthFailure.ReauthenticationRequired)
        }
        return when (val result = api.signIn(email, currentPassword)) {
            is AuthOutcome.Success -> {
                if (result.value.user.id != session.user.id) {
                    // Never let a deletion reauthentication switch the active account.
                    AuthActionResult.Failure(AuthFailure.InvalidCredentials)
                } else {
                    val fresh = result.value.copy(
                        user = mergeUser(session.user, result.value.user)
                    )
                    publishUser(fresh, fresh.user)
                    AuthActionResult.Success
                }
            }

            is AuthOutcome.Failure -> AuthActionResult.Failure(result.failure)
        }
    }

    override fun pendingEmail(): String? =
        store.loadPendingFlow()?.email ?: store.loadRecoverySession()?.session?.email

    override fun pendingRecoveryEmail(): String? =
        store.loadRecoverySession()?.session?.email

    override fun pendingPurpose(): PendingAuthFlow? =
        store.loadPendingFlow()?.purpose

    override fun discardRecovery() {
        store.clearRecoverySession()
    }

    override fun consumeGoogleCancellation(): Boolean {
        if (!googleFlowActive || callbackReceived) return false
        if (_sessionState.value is AuthSessionState.SignedIn) return false
        googleFlowActive = false
        return true
    }

    private fun activate(session: AuthSession): AuthActionResult {
        if (!session.user.emailVerified) {
            store.clearRecoverySession()
            return AuthActionResult.Failure(AuthFailure.EmailNotConfirmed)
        }
        val previousWorkspace = workspaceManager.current().workspace
        store.saveSession(StoredSession.from(session))
        workspaceManager.openAccount(session.user.id)
        if (!previousWorkspace.isGuest && previousWorkspace != workspaceManager.current().workspace) {
            syncScheduler.cancel(previousWorkspace.id)
        }
        _sessionState.value = AuthSessionState.SignedIn(session)
        return AuthActionResult.SignedIn
    }

    private suspend fun freshSession(
        session: AuthSession,
        currentPassword: String?
    ): AuthOutcome<AuthSession> {
        val email = session.user.email
            ?: return AuthOutcome.Failure(AuthFailure.ReauthenticationRequired)
        if (currentPassword.isNullOrEmpty()) {
            return AuthOutcome.Failure(AuthFailure.ReauthenticationRequired)
        }
        return when (val result = api.signIn(email, currentPassword)) {
            is AuthOutcome.Success -> {
                if (result.value.user.id != session.user.id) {
                    // Never let a reauthentication attempt switch the active account.
                    AuthOutcome.Failure(AuthFailure.InvalidCredentials)
                } else {
                    val fresh = result.value.copy(
                        user = mergeUser(session.user, result.value.user)
                    )
                    publishUser(fresh, fresh.user)
                    AuthOutcome.Success(fresh)
                }
            }

            is AuthOutcome.Failure -> result
        }
    }

    private fun publishUser(session: AuthSession, user: AuthUser) {
        val updated = session.copy(user = user)
        store.saveSession(StoredSession.from(updated))
        _sessionState.value = AuthSessionState.SignedIn(updated)
    }

    private fun mergeUser(existing: AuthUser, updated: AuthUser): AuthUser = updated.copy(
        email = updated.email ?: existing.email,
        emailVerified = updated.emailVerified || existing.emailVerified,
        providers = if (updated.providers.isEmpty()) existing.providers else updated.providers,
        displayName = updated.displayName.ifBlank { existing.displayName }
    )

    private fun clearStoredSession() {
        val accountId = store.loadSession()?.userId ?: currentSession()?.user?.id
        accountId?.let { syncScheduler.cancel(Workspace.account(it).id) }
        store.clearSession()
        workspaceManager.signOut()
        _sessionState.value = AuthSessionState.Guest
    }

    private fun mapCallbackError(code: String?): AuthFailure = when (code?.lowercase()) {
        "access_denied", "user_cancelled" -> AuthFailure.OAuthCanceled
        "otp_expired", "token_expired", "flow_state_expired", "flow_state_not_found" ->
            AuthFailure.ExpiredLink

        else -> AuthFailure.ExpiredLink
    }

    private companion object {
        const val RECOVERY_SESSION_MAX_AGE_MILLIS = 60L * 60L * 1_000L
        const val DISPLAY_NAME_MAX_LENGTH = 200
        const val EMAIL_PROVIDER = "email"
    }
}
