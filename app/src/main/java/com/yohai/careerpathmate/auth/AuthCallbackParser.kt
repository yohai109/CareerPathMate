package com.yohai.careerpathmate.auth

import java.net.URI
import java.net.URLDecoder

enum class AuthCallbackKind {
    Confirmation,
    Recovery,
    Invite,
    EmailChange,
    MagicLink,
    OAuth,
    Unknown
}

/**
 * Parsed result of a Supabase redirect. Values are not logged and are only kept long enough to
 * exchange the one-time code or load a user from an implicit session.
 */
data class AuthCallback(
    val kind: AuthCallbackKind,
    val code: String? = null,
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val errorCode: String? = null,
    val errorDescription: String? = null,
    val state: String? = null
) {
    val isError: Boolean
        get() = !errorCode.isNullOrBlank() || !errorDescription.isNullOrBlank()

    val hasSessionMaterial: Boolean
        get() = !code.isNullOrBlank() || !accessToken.isNullOrBlank()
}

object AuthCallbackParser {

    fun parse(rawUri: String): AuthCallback? {
        val uri = runCatching { URI(rawUri) }.getOrNull() ?: return null
        val query = decodeParams(uri.rawQuery)
        val fragment = decodeParams(uri.rawFragment)

        fun value(vararg names: String): String? = names.firstNotNullOfOrNull { name ->
            query[name]?.takeIf { it.isNotBlank() } ?: fragment[name]?.takeIf { it.isNotBlank() }
        }

        val type = value("type")?.lowercase()
        val errorCode = value("error_code", "error")
        val errorDescription = value("error_description")
        val code = value("code")
        val accessToken = value("access_token")
        val refreshToken = value("refresh_token")

        if (code == null && accessToken == null && errorCode == null && errorDescription == null) {
            return null
        }

        return AuthCallback(
            kind = when (type) {
                "signup", "confirmation", "email_confirmation" -> AuthCallbackKind.Confirmation
                "recovery" -> AuthCallbackKind.Recovery
                "invite" -> AuthCallbackKind.Invite
                "email_change" -> AuthCallbackKind.EmailChange
                "magiclink", "magic_link" -> AuthCallbackKind.MagicLink
                else -> if (accessToken != null) AuthCallbackKind.OAuth else AuthCallbackKind.Unknown
            },
            code = code,
            accessToken = accessToken,
            refreshToken = refreshToken,
            errorCode = errorCode,
            errorDescription = errorDescription,
            state = value("state")
        )
    }

    private fun decodeParams(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split('&')
            .mapNotNull { pair ->
                if (pair.isBlank()) return@mapNotNull null
                val separator = pair.indexOf('=')
                val name = if (separator >= 0) pair.substring(0, separator) else pair
                val value = if (separator >= 0) pair.substring(separator + 1) else ""
                decode(name) to decode(value)
            }
            .toMap()
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrDefault(value)
}
