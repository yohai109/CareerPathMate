package com.yohai.careerpathmate.accountdata

import com.yohai.careerpathmate.auth.AuthConfig
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Client for the trusted delete-account edge function.
 *
 * Only the public anon key and the caller's own access token are sent. The service-role
 * key lives exclusively in the function's server-side environment.
 */
@Singleton
class SupabaseAccountDeletionGateway @Inject constructor(
    private val config: AuthConfig
) : AccountDeletionGateway {

    /** Test seam: production always uses real HttpURLConnection instances. */
    internal var connectionFactory: (String) -> HttpURLConnection = { url ->
        URL(url).openConnection() as HttpURLConnection
    }

    override suspend fun requestDeletion(
        accessToken: String,
        requestId: String
    ): AccountDeletionRemoteResult = send(
        accessToken = accessToken,
        body = JSONObject()
            .put("action", "delete")
            .put("requestId", requestId)
    )

    override suspend fun status(requestId: String): AccountDeletionRemoteResult = send(
        accessToken = null,
        body = JSONObject()
            .put("action", "status")
            .put("requestId", requestId)
    )

    private suspend fun send(
        accessToken: String?,
        body: JSONObject
    ): AccountDeletionRemoteResult = withContext(Dispatchers.IO) {
        if (!config.isConfigured) return@withContext AccountDeletionRemoteResult.Rejected(
            "not_configured"
        )

        val connection = try {
            connectionFactory("${config.baseUrl.trimEnd('/')}/functions/v1/delete-account")
        } catch (_: Exception) {
            return@withContext AccountDeletionRemoteResult.Rejected("not_configured")
        }

        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = TIMEOUT_MILLIS
            connection.readTimeout = TIMEOUT_MILLIS
            connection.useCaches = false
            connection.doOutput = true
            connection.setRequestProperty("apikey", config.anonKey)
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (accessToken != null) {
                connection.setRequestProperty("Authorization", "Bearer $accessToken")
            }
            connection.outputStream.use { output ->
                output.write(body.toString().toByteArray(Charsets.UTF_8))
            }

            val statusCode = connection.responseCode
            val stream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            when (statusCode) {
                200 -> parseStatus(text)
                401, 403 -> AccountDeletionRemoteResult.AuthenticationRequired
                408, 429 -> AccountDeletionRemoteResult.Offline
                in 500..599 -> AccountDeletionRemoteResult.Offline
                404 -> AccountDeletionRemoteResult.Rejected("not_found")
                else -> AccountDeletionRemoteResult.Rejected("http_$statusCode")
            }
        } catch (_: IOException) {
            AccountDeletionRemoteResult.Offline
        } catch (_: Exception) {
            AccountDeletionRemoteResult.Rejected("invalid_response")
        } finally {
            connection.disconnect()
        }
    }

    private fun parseStatus(text: String): AccountDeletionRemoteResult {
        val status = runCatching { JSONObject(text).optString("status") }.getOrDefault("")
        return when (status) {
            "completed" -> AccountDeletionRemoteResult.Completed
            "closing", "purging" -> AccountDeletionRemoteResult.InProgress
            "not_found" -> AccountDeletionRemoteResult.NotFound
            else -> AccountDeletionRemoteResult.Rejected("invalid_status")
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 30_000
    }
}
