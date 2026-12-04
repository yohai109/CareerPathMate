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

    fun pendingEmail(): String?
    fun pendingRecoveryEmail(): String?
    fun pendingPurpose(): PendingAuthFlow?
    fun discardRecovery()
    fun consumeGoogleCancellation(): Boolean
}
