package com.yohai.careerpathmate.auth

import kotlinx.coroutines.flow.StateFlow

/**
 * UI-facing Auth contract. Keeping it an interface lets ViewModels be tested without a network
 * or Android Keystore.
 */
interface AuthService {
    val sessionState: StateFlow<AuthSessionState>
    val isConfigured: Boolean

    suspend fun restoreSession()

    suspend fun signIn(email: String, password: String): AuthActionResult
    suspend fun signUp(email: String, password: String): AuthActionResult
    suspend fun requestPasswordReset(email: String): AuthActionResult
    suspend fun resendConfirmation(email: String): AuthActionResult
    suspend fun startGoogleSignIn(): AuthActionResult
    suspend fun handleCallback(rawUri: String): AuthActionResult
    suspend fun completeRecovery(password: String): AuthActionResult

    /** Reloads the profile row without changing the authenticated identity. */
    suspend fun refreshProfile(): AuthActionResult
    suspend fun updateDisplayName(displayName: String): AuthActionResult

    /**
     * Starts a verified email change. [currentPassword] is required for an email/password
     * identity and is used only to obtain a fresh session before the request.
     */
    suspend fun requestEmailChange(newEmail: String, currentPassword: String?): AuthActionResult

    /**
     * Changes a password after fresh authentication, or adds a first password to a user who
     * only signed in with Google. [currentPassword] is required only for an email identity.
     */
    suspend fun updatePassword(currentPassword: String?, newPassword: String): AuthActionResult

    /**
     * Ends the account session immediately. The account workspace and its private outbox stay
     * on the device, but guest data becomes active and sync for that account is cancelled.
     */
    suspend fun signOut(): AuthActionResult

    /**
     * Proves user presence immediately before destructive account deletion. Email/password
     * identities must supply the current password; Google-only identities must add a password
     * first (or use the normal password flow) so the same proof exists.
     */
    suspend fun reauthenticateForDeletion(currentPassword: String?): AuthActionResult =
        AuthActionResult.Failure(AuthFailure.ReauthenticationRequired)

    fun pendingEmail(): String?
    fun pendingRecoveryEmail(): String?
    fun pendingPurpose(): PendingAuthFlow?
    fun discardRecovery()
    fun consumeGoogleCancellation(): Boolean
}
