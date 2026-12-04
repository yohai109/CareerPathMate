package com.yohai.careerpathmate.auth

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Direct GoTrue REST client for the small Auth surface this app needs.
 *
 * The app deliberately depends on the public HTTP contract instead of shipping a second,
 * partially configured Auth SDK. Requests use PKCE, exact redirect URLs and category-only
 * errors; response bodies are never logged.
 */
class SupabaseAuthApi(
    private val config: AuthConfig,
    private val connectionFactory: (String) -> HttpURLConnection = { url ->
        URL(url).openConnection() as HttpURLConnection
    }
) : AuthApi {

    override suspend fun signIn(email: String, password: String): AuthOutcome<AuthSession> {
        val body = JSONObject()
            .put("email", email)
            .put("password", password)
        return request(
            method = "POST",
            path = "token?grant_type=password",
            body = body
        ).map { parseSessionBody(it) ?: throw InvalidResponse() }
    }

    override suspend fun signUp(
        email: String,
        password: String,
        redirectUri: String,
        codeChallenge: String
    ): AuthOutcome<SignUpResult> {
        val body = JSONObject()
            .put("email", email)
            .put("password", password)
            .put("code_challenge", codeChallenge)
            .put("code_challenge_method", "S256")
        return request(
            method = "POST",
            path = withQuery("signup", mapOf("redirect_to" to redirectUri)),
            body = body
        ).map { raw ->
            val json = JSONObject(raw)
            SignUpResult(
                session = parseSession(json),
                email = parseUserJson(json.optJSONObject("user"))?.email ?: email
            )
        }
    }

    override suspend fun requestPasswordReset(
        email: String,
        redirectUri: String,
        codeChallenge: String
    ): AuthOutcome<Unit> {
        val body = JSONObject()
            .put("email", email)
            .put("code_challenge", codeChallenge)
            .put("code_challenge_method", "S256")
        return request(
            method = "POST",
            path = withQuery("recover", mapOf("redirect_to" to redirectUri)),
            body = body
        ).map { Unit }
    }

    override suspend fun resendConfirmation(
        email: String,
        redirectUri: String,
        codeChallenge: String
    ): AuthOutcome<Unit> {
        val body = JSONObject()
            .put("type", "signup")
            .put("email", email)
            .put("code_challenge", codeChallenge)
            .put("code_challenge_method", "S256")
        return request(
            method = "POST",
            path = withQuery("resend", mapOf("redirect_to" to redirectUri)),
            body = body
        ).map { Unit }
    }

    override suspend fun exchangeCode(
        code: String,
        verifier: String
    ): AuthOutcome<AuthSession> {
        val body = JSONObject()
            .put("auth_code", code)
            .put("code_verifier", verifier)
        return request(
            method = "POST",
            path = "token?grant_type=pkce",
            body = body
        ).map { parseSessionBody(it) ?: throw InvalidResponse() }
    }

    override suspend fun refreshSession(refreshToken: String): AuthOutcome<AuthSession> {
        val body = JSONObject().put("refresh_token", refreshToken)
        return request(
            method = "POST",
            path = "token?grant_type=refresh_token",
            body = body
        ).map { parseSessionBody(it) ?: throw InvalidResponse() }
    }

    override suspend fun loadUser(accessToken: String): AuthOutcome<AuthUser> {
        return request(
            method = "GET",
            path = "user",
            accessToken = accessToken
        ).map { raw ->
            parseUserJson(JSONObject(raw)) ?: throw InvalidResponse()
        }
    }

    override suspend fun updatePassword(
        accessToken: String,
        password: String
    ): AuthOutcome<AuthUser> {
        val body = JSONObject().put("password", password)
        return request(
            method = "PUT",
            path = "user",
            body = body,
            accessToken = accessToken
        ).map { raw ->
            parseUserJson(JSONObject(raw)) ?: throw InvalidResponse()
        }
    }

    override suspend fun requestEmailChange(
        accessToken: String,
        newEmail: String,
        redirectUri: String,
        codeChallenge: String
    ): AuthOutcome<AuthUser> {
        val body = JSONObject()
            .put("email", newEmail)
            .put("code_challenge", codeChallenge)
            .put("code_challenge_method", "S256")
        return request(
            method = "PUT",
            path = withQuery("user", mapOf("redirect_to" to redirectUri)),
            body = body,
            accessToken = accessToken
        ).map { raw ->
            parseUserJson(JSONObject(raw)) ?: throw InvalidResponse()
        }
    }

    override suspend fun loadDisplayName(
        accessToken: String,
        userId: String
    ): AuthOutcome<String> = requestRest(
        method = "GET",
        path = "profiles?select=display_name&user_id=eq.${urlEncode(userId)}",
        accessToken = accessToken
    ).map { raw ->
        val rows = JSONArray(raw)
        if (rows.length() == 0) {
            ""
        } else {
            rows.optJSONObject(0)?.optString("display_name").orEmpty()
        }
    }

    override suspend fun updateDisplayName(
        accessToken: String,
        userId: String,
        displayName: String
    ): AuthOutcome<Unit> {
        val body = JSONObject()
            .put("display_name", displayName)
            .put("updated_at", java.time.Instant.now().toString())
        return requestRest(
            method = "PATCH",
            path = "profiles?user_id=eq.${urlEncode(userId)}",
            body = body,
            accessToken = accessToken,
            extraHeaders = mapOf("Prefer" to "return=minimal")
        ).map { Unit }
    }

    private suspend fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        accessToken: String? = null
    ): AuthOutcome<String> = requestUrl(
        method = method,
        url = config.endpoint(path),
        body = body,
        accessToken = accessToken
    )

    private suspend fun requestRest(
        method: String,
        path: String,
        body: JSONObject? = null,
        accessToken: String? = null,
        extraHeaders: Map<String, String> = emptyMap()
    ): AuthOutcome<String> = requestUrl(
        method = method,
        url = config.restEndpoint(path),
        body = body,
        accessToken = accessToken,
        extraHeaders = extraHeaders
    )

    private suspend fun requestUrl(
        method: String,
        url: String,
        body: JSONObject? = null,
        accessToken: String? = null,
        extraHeaders: Map<String, String> = emptyMap()
    ): AuthOutcome<String> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) return@withContext AuthOutcome.Failure(AuthFailure.NotConfigured)

        val connection = try {
            connectionFactory(url)
        } catch (exception: Exception) {
            return@withContext AuthOutcome.Failure(AuthFailure.NotConfigured)
        }

        try {
            connection.requestMethod = method
            connection.connectTimeout = TIMEOUT_MILLIS
            connection.readTimeout = TIMEOUT_MILLIS
            connection.useCaches = false
            connection.setRequestProperty("apikey", config.anonKey)
            connection.setRequestProperty("Accept", "application/json")
            extraHeaders.forEach { (name, value) ->
                connection.setRequestProperty(name, value)
            }
            if (accessToken != null) {
                connection.setRequestProperty("Authorization", "Bearer $accessToken")
            }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { output ->
                    output.write(body.toString().toByteArray(Charsets.UTF_8))
                }
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (status in 200..299) {
                AuthOutcome.Success(responseText)
            } else {
                val (code, message) = parseError(responseText)
                AuthOutcome.Failure(mapFailure(status, code, message))
            }
        } catch (exception: IOException) {
            AuthOutcome.Failure(AuthFailure.Offline)
        } catch (exception: InvalidResponse) {
            AuthOutcome.Failure(AuthFailure.Unknown)
        } catch (exception: Exception) {
            AuthOutcome.Failure(AuthFailure.Unknown)
        } finally {
            connection.disconnect()
        }
    }

    private fun parseSessionBody(raw: String): AuthSession? =
        parseSession(JSONObject(raw))

    private fun parseSession(json: JSONObject): AuthSession? {
        val sessionJson = json.optJSONObject("session") ?: json
        val accessToken = sessionJson.optString("access_token")
        val refreshToken = sessionJson.optString("refresh_token")
        val userJson = sessionJson.optJSONObject("user") ?: json.optJSONObject("user")
        if (accessToken.isBlank() || refreshToken.isBlank() || userJson == null) return null

        val user = parseUserJson(userJson) ?: return null
        return AuthSession(accessToken, refreshToken, user)
    }

    private fun parseUserJson(json: JSONObject?): AuthUser? {
        if (json == null) return null
        val id = json.optString("id")
        if (id.isBlank()) return null

        val confirmedAt = when {
            !json.isNull("email_confirmed_at") -> json.optString("email_confirmed_at")
            !json.isNull("confirmed_at") -> json.optString("confirmed_at")
            else -> ""
        }
        val providers = linkedSetOf<String>()
        val identities: JSONArray? = json.optJSONArray("identities")
        if (identities != null) {
            for (index in 0 until identities.length()) {
                identities.optJSONObject(index)
                    ?.optString("provider")
                    ?.takeIf { it.isNotBlank() }
                    ?.let(providers::add)
            }
        }
        json.optJSONObject("app_metadata")
            ?.optString("provider")
            ?.takeIf { it.isNotBlank() }
            ?.let(providers::add)

        val metadata = json.optJSONObject("user_metadata")
        val displayName = metadata?.optString("display_name")
            ?.takeIf { it.isNotBlank() }
            ?: metadata?.optString("full_name")?.takeIf { it.isNotBlank() }
            ?: metadata?.optString("name")?.takeIf { it.isNotBlank() }
            ?: ""

        return AuthUser(
            id = id,
            email = json.optString("email").takeIf { it.isNotBlank() },
            emailVerified = confirmedAt.isNotBlank(),
            providers = providers,
            displayName = displayName
        )
    }

    private fun parseError(raw: String): Pair<String, String> {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return "" to ""
        val code = json.optString("error_code").ifBlank { json.optString("code") }
        val message = json.optString("error_description")
            .ifBlank { json.optString("msg") }
            .ifBlank { json.optString("message") }
        return code to message
    }

    private fun mapFailure(status: Int, code: String, message: String): AuthFailure {
        val normalizedCode = code.lowercase()
        val normalizedMessage = message.lowercase()
        return when {
            status == 429 ||
                    normalizedCode.contains("rate_limit") ->
                AuthFailure.RateLimited

            normalizedCode in setOf(
                "email_not_confirmed",
                "email_not_verified"
            ) || normalizedMessage.contains("email not confirmed") ->
                AuthFailure.EmailNotConfirmed

            normalizedCode in setOf(
                "invalid_credentials",
                "invalid_password",
                "invalid_login_credentials"
            ) || normalizedMessage.contains("invalid login credentials") ->
                AuthFailure.InvalidCredentials

            normalizedCode in setOf(
                "otp_expired",
                "token_expired",
                "flow_state_expired",
                "flow_state_not_found",
                "bad_code_verifier",
                "invalid_grant",
                "pkce_verifier_not_found"
            ) || normalizedMessage.contains("expired") ||
                    normalizedMessage.contains("invalid flow state") ->
                AuthFailure.ExpiredLink

            normalizedCode in setOf(
                "identity_already_exists",
                "manual_linking_disabled",
                "email_conflict_identity_not_deletable",
                "email_exists",
                "user_already_exists"
            ) || normalizedMessage.contains("identity already exists") ||
                    normalizedMessage.contains("already registered") ->
                AuthFailure.AccountLinkRequired

            normalizedCode == "weak_password" ||
                    normalizedMessage.contains("password should be") ||
                    normalizedMessage.contains("password is too short") ->
                AuthFailure.WeakPassword

            status == 401 ||
                    status == 403 ||
                    normalizedCode in setOf(
                        "reauthentication_needed",
                        "reauthentication_required",
                        "session_expired",
                        "session_not_found"
                    ) ||
                    normalizedMessage.contains("reauthentication") ->
                AuthFailure.ReauthenticationRequired

            status >= 500 -> AuthFailure.Server(status)
            else -> AuthFailure.Server(status)
        }
    }

    private fun withQuery(path: String, values: Map<String, String>): String {
        if (values.isEmpty()) return path
        return buildString {
            append(path)
            append('?')
            append(values.entries.joinToString("&") { (key, value) ->
                "${urlEncode(key)}=${urlEncode(value)}"
            })
        }
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    private class InvalidResponse : IllegalStateException()

    private companion object {
        const val TIMEOUT_MILLIS = 15_000
    }
}

private inline fun <T, R> AuthOutcome<T>.map(transform: (T) -> R): AuthOutcome<R> = when (this) {
    is AuthOutcome.Success -> try {
        AuthOutcome.Success(transform(value))
    } catch (exception: Exception) {
        AuthOutcome.Failure(AuthFailure.Unknown)
    }

    is AuthOutcome.Failure -> this
}
