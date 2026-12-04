package com.yohai.careerpathmate.auth

data class SignUpResult(
    val session: AuthSession?,
    val email: String?
)

/**
 * Network-facing Auth operations. Implementations must never log credentials, codes, tokens or
 * full email addresses.
 */
interface AuthApi {
    suspend fun signIn(email: String, password: String): AuthOutcome<AuthSession>

    suspend fun signUp(
        email: String,
        password: String,
        redirectUri: String,
        codeChallenge: String
    ): AuthOutcome<SignUpResult>

    suspend fun requestPasswordReset(
        email: String,
        redirectUri: String,
        codeChallenge: String
    ): AuthOutcome<Unit>

    suspend fun resendConfirmation(
        email: String,
        redirectUri: String,
        codeChallenge: String
    ): AuthOutcome<Unit>

    suspend fun exchangeCode(code: String, verifier: String): AuthOutcome<AuthSession>

    suspend fun refreshSession(refreshToken: String): AuthOutcome<AuthSession>

    suspend fun loadUser(accessToken: String): AuthOutcome<AuthUser>

    suspend fun updatePassword(accessToken: String, password: String): AuthOutcome<AuthUser>

    /** Requests an email change. Auth sends confirmation links before the address changes. */
    suspend fun requestEmailChange(
        accessToken: String,
        newEmail: String,
        redirectUri: String,
        codeChallenge: String
    ): AuthOutcome<AuthUser>

    /** Reads the signed-in user's own profile row. A missing row is treated as a blank name. */
    suspend fun loadDisplayName(accessToken: String, userId: String): AuthOutcome<String>

    suspend fun updateDisplayName(
        accessToken: String,
        userId: String,
        displayName: String
    ): AuthOutcome<Unit>
}
