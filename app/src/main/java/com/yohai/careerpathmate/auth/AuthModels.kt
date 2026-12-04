package com.yohai.careerpathmate.auth

/**
 * A verified Supabase user. Only users with a confirmed email may open an account workspace.
 */
data class AuthUser(
    val id: String,
    val email: String?,
    val emailVerified: Boolean,
    val providers: Set<String> = emptySet(),
    val displayName: String = ""
) {
    /** True when this user can prove ownership with an email/password credential. */
    val hasEmailPasswordIdentity: Boolean
        get() = providers.any { it.equals("email", ignoreCase = true) }
}

data class AuthSession(
    val accessToken: String,
    val refreshToken: String,
    val user: AuthUser
)

/**
 * Failures are intentionally category-only. Server messages and tokens are never surfaced
 * verbatim, so an error screen cannot reveal whether an email address exists.
 */
sealed interface AuthFailure {
    data object Offline : AuthFailure
    data object InvalidCredentials : AuthFailure
    data object EmailNotConfirmed : AuthFailure
    data object RateLimited : AuthFailure
    data object ExpiredLink : AuthFailure
    data object AccountLinkRequired : AuthFailure
    data object NotConfigured : AuthFailure
    data object WeakPassword : AuthFailure
    data object OAuthCanceled : AuthFailure

    /** The server requires a recent sign-in before this credential change. */
    data object ReauthenticationRequired : AuthFailure
    data class Server(val statusCode: Int) : AuthFailure
    data object Unknown : AuthFailure
}

sealed interface AuthOutcome<out T> {
    data class Success<T>(val value: T) : AuthOutcome<T>
    data class Failure(val failure: AuthFailure) : AuthOutcome<Nothing>
}

sealed interface AuthActionResult {
    data object SignedIn : AuthActionResult
    data class ConfirmationRequired(val email: String) : AuthActionResult
    data class PasswordResetSent(val email: String) : AuthActionResult
    data class RecoveryReady(val email: String) : AuthActionResult
    data class GoogleStarted(val url: String) : AuthActionResult
    data object Success : AuthActionResult
    data class Failure(val failure: AuthFailure) : AuthActionResult
}

sealed interface AuthSessionState {
    data object Loading : AuthSessionState
    data object Guest : AuthSessionState
    data class SignedIn(val session: AuthSession) : AuthSessionState
}

data class StoredSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val email: String?,
    val emailVerified: Boolean,
    val providers: Set<String>,
    val displayName: String = ""
) {
    fun toAuthSession(): AuthSession = AuthSession(
        accessToken = accessToken,
        refreshToken = refreshToken,
        user = AuthUser(
            id = userId,
            email = email,
            emailVerified = emailVerified,
            providers = providers,
            displayName = displayName
        )
    )

    companion object {
        fun from(session: AuthSession) = StoredSession(
            accessToken = session.accessToken,
            refreshToken = session.refreshToken,
            userId = session.user.id,
            email = session.user.email,
            emailVerified = session.user.emailVerified,
            providers = session.user.providers,
            displayName = session.user.displayName
        )
    }
}

data class StoredRecoverySession(
    val session: StoredSession,
    val createdAtMillis: Long
)

enum class PendingAuthFlow {
    Confirmation,
    Recovery,
    Google,
    EmailChange
}

data class PendingAuthFlowState(
    val verifier: String,
    val state: String?,
    val purpose: PendingAuthFlow,
    val email: String?,
    val createdAtMillis: Long
)
