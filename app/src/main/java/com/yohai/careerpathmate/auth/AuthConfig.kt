package com.yohai.careerpathmate.auth

import java.net.URI

/**
 * Public Supabase client configuration.
 *
 * Only the project URL and anon/publishable key belong in the app. The service-role key and the
 * Google web client secret must never be added here or to any build variant.
 */
data class AuthConfig(
    val baseUrl: String,
    val anonKey: String,
    val redirectScheme: String
) {
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() &&
                anonKey.isNotBlank() &&
                redirectScheme.isNotBlank() &&
                runCatching { URI(baseUrl) }.getOrNull()?.scheme in setOf("http", "https")

    val callbackUri: String
        get() = "$redirectScheme://auth-callback"

    fun endpoint(path: String): String = "${baseUrl.trimEnd('/')}/auth/v1/${path.trimStart('/')}"

    /** PostgREST endpoint used for the signed-in user's own profile row. */
    fun restEndpoint(path: String): String =
        "${baseUrl.trimEnd('/')}/rest/v1/${path.trimStart('/')}"

    fun authorizeUrl(challenge: String, state: String): String = buildString {
        append(endpoint("authorize"))
        append("?provider=google")
        append("&redirect_to=").append(urlEncode(callbackUri))
        append("&code_challenge=").append(urlEncode(challenge))
        append("&code_challenge_method=S256")
        append("&state=").append(urlEncode(state))
    }

    private fun urlEncode(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name())
}
