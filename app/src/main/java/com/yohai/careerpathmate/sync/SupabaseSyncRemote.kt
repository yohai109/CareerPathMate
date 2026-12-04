package com.yohai.careerpathmate.sync

import com.yohai.careerpathmate.BuildConfig
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOperation
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class SupabaseEndpoint(
    val baseUrl: String,
    val anonKey: String
) {
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && anonKey.isNotBlank()

    companion object {
        fun fromBuildConfig(): SupabaseEndpoint = SupabaseEndpoint(
            baseUrl = BuildConfig.SUPABASE_URL.trim().trimEnd('/'),
            anonKey = BuildConfig.SUPABASE_ANON_KEY.trim()
        )
    }
}

/**
 * Minimal PostgREST client for the #64 RPC contract.
 *
 * Only the publishable anon key and the current user's access token are used. No owner id is
 * accepted from the client and no service-role key exists in Android sources.
 */
open class SupabaseSyncRemote @Inject constructor(
    private val endpoint: SupabaseEndpoint
) : SyncRemote {
    override suspend fun push(
        session: SyncSession,
        mutation: SyncMutation
    ): SyncPushResult = withContext(Dispatchers.IO) {
        require(endpoint.isConfigured) {
            "Supabase sync endpoint is not configured"
        }
        val function = when (mutation.entityType) {
            SyncEntityType.Job -> when (mutation.operation) {
                SyncOperation.Create -> "create_job"
                SyncOperation.Update -> "update_job"
                SyncOperation.Delete -> "delete_job"
            }

            SyncEntityType.Step -> when (mutation.operation) {
                SyncOperation.Create -> "create_step"
                SyncOperation.Update -> "update_step"
                SyncOperation.Delete -> "delete_step"
            }
        }

        val body = when (mutation.operation) {
            SyncOperation.Create -> createBody(mutation)
            SyncOperation.Update -> updateBody(mutation)
            SyncOperation.Delete -> deleteBody(mutation)
        }
        val response = post(session, "rest/v1/rpc/$function", body)
        parsePushResult(response)
    }

    override suspend fun pull(
        session: SyncSession,
        sinceSeq: Long,
        limit: Int
    ): List<SyncChange> = withContext(Dispatchers.IO) {
        require(endpoint.isConfigured) {
            "Supabase sync endpoint is not configured"
        }
        val body = JSONObject()
            .put("p_since_seq", sinceSeq)
            .put("p_limit", limit)
        val response = post(session, "rest/v1/rpc/pull_changes", body)
        val array = runCatching { JSONArray(response) }.getOrElse {
            throw SyncTransientException("Malformed pull response", it)
        }
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val entityType = SyncEntityType.fromWire(item.optString("entity_type"))
                    ?: continue
                val id = item.optString("record_id").takeIf { it.isNotBlank() } ?: continue
                add(
                    SyncChange(
                        seq = item.optLong("seq"),
                        entityType = entityType,
                        recordId = id,
                        revision = item.optLong("revision"),
                        deleted = item.optBoolean("deleted"),
                        payload = item.optJSONObject("payload")?.toString(),
                        changedAt = item.optString("changed_at").takeIf { it.isNotBlank() }
                    )
                )
            }
        }
    }

    private fun createBody(mutation: SyncMutation): JSONObject {
        val payload = payload(mutation)
        return JSONObject()
            .put("p_mutation_id", mutation.mutationId)
            .put(
                if (mutation.entityType == SyncEntityType.Job) "p_job_id" else "p_step_id",
                mutation.entityId
            )
            .apply {
                if (mutation.entityType == SyncEntityType.Job) {
                    put("p_company_name", payload.optString("company_name"))
                    put("p_contact_name", payload.optString("contact_name"))
                    put("p_description", payload.optString("description"))
                    put("p_status", payload.optString("status"))
                    put("p_location", payload.optString("location"))
                } else {
                    put("p_job_id", payload.optString("job_id"))
                    put("p_name", payload.optString("name"))
                    put("p_step_date", payload.optString("step_date"))
                    put("p_status", payload.optString("status"))
                    put("p_location", payload.optString("location"))
                }
            }
    }

    private fun updateBody(mutation: SyncMutation): JSONObject {
        val payload = payload(mutation)
        val base = mutation.baseRevision
            ?: throw SyncPermanentException("missing_base_revision")
        return JSONObject()
            .put("p_mutation_id", mutation.mutationId)
            .put(
                if (mutation.entityType == SyncEntityType.Job) "p_job_id" else "p_step_id",
                mutation.entityId
            )
            .put("p_base_revision", base)
            .apply {
                if (mutation.entityType == SyncEntityType.Job) {
                    put("p_company_name", payload.optString("company_name"))
                    put("p_contact_name", payload.optString("contact_name"))
                    put("p_description", payload.optString("description"))
                    put("p_status", payload.optString("status"))
                    put("p_location", payload.optString("location"))
                } else {
                    put("p_name", payload.optString("name"))
                    put("p_step_date", payload.optString("step_date"))
                    put("p_status", payload.optString("status"))
                    put("p_location", payload.optString("location"))
                }
            }
    }

    private fun deleteBody(mutation: SyncMutation): JSONObject {
        val base = mutation.baseRevision
            ?: throw SyncPermanentException("missing_base_revision")
        return JSONObject()
            .put("p_mutation_id", mutation.mutationId)
            .put(
                if (mutation.entityType == SyncEntityType.Job) "p_job_id" else "p_step_id",
                mutation.entityId
            )
            .put("p_base_revision", base)
    }

    private fun payload(mutation: SyncMutation): JSONObject {
        val raw = mutation.payload ?: throw SyncPermanentException("missing_payload")
        return runCatching { JSONObject(raw) }.getOrElse {
            throw SyncPermanentException("invalid_payload")
        }
    }

    private fun post(
        session: SyncSession,
        path: String,
        body: JSONObject
    ): String {
        val connection = try {
            URL(endpoint.baseUrl + "/" + path).openConnection() as HttpURLConnection
        } catch (error: IOException) {
            throw SyncTransientException("Could not open the sync connection", error)
        }

        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = TIMEOUT_MILLIS
            connection.readTimeout = TIMEOUT_MILLIS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("apikey", endpoint.anonKey)
            connection.setRequestProperty("Authorization", "Bearer ${session.accessToken}")
            connection.outputStream.use { stream ->
                stream.write(body.toString().toByteArray(Charsets.UTF_8))
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw mapError(status, text)
            return text
        } catch (error: SyncAuthExpiredException) {
            throw error
        } catch (error: SyncTransientException) {
            throw error
        } catch (error: SyncPermanentException) {
            throw error
        } catch (error: SyncConflictException) {
            throw error
        } catch (error: SyncRecordExistsException) {
            throw error
        } catch (error: IOException) {
            throw SyncTransientException("Sync request failed", error)
        } finally {
            connection.disconnect()
        }
    }

    private fun mapError(status: Int, text: String): Exception {
        val json = runCatching { JSONObject(text) }.getOrNull()
        val message = json?.optString("message").orEmpty()
        if (status == 401 || status == 403 || message == "not_authenticated") {
            return SyncAuthExpiredException(message.ifBlank { "The account session has expired" })
        }
        if (status == 408 || status == 429 || status >= 500) {
            return SyncTransientException("Server temporary failure ($status)")
        }
        return when (message) {
            "revision_conflict" -> {
                val details = json?.optString("details")
                val revision = runCatching {
                    JSONObject(details.orEmpty()).optLong("current_revision")
                }.getOrNull()?.takeIf { it > 0 }
                SyncConflictException(revision)
            }

            "record_already_exists" -> SyncRecordExistsException()
            "not_authenticated" -> SyncAuthExpiredException(message)
            else -> SyncPermanentException(
                code = message.ifBlank { "http_$status" },
                message = message.ifBlank { "Server rejected the mutation ($status)" }
            )
        }
    }

    private fun parsePushResult(text: String): SyncPushResult {
        val json = runCatching { JSONObject(text) }.getOrElse {
            throw SyncTransientException("Malformed mutation response", it)
        }
        val deletedSteps = mutableListOf<SyncDeletedStep>()
        val steps = json.optJSONArray("deleted_steps")
        if (steps != null) {
            for (index in 0 until steps.length()) {
                val step = steps.optJSONObject(index) ?: continue
                val id = step.optString("id").takeIf { it.isNotBlank() } ?: continue
                deletedSteps += SyncDeletedStep(id, step.optLong("revision"))
            }
        }
        return SyncPushResult(
            revision = json.optLong("revision"),
            changeSeq = if (json.has("change_seq") && !json.isNull("change_seq")) {
                json.optLong("change_seq")
            } else {
                null
            },
            deleted = json.optBoolean("deleted"),
            deletedSteps = deletedSteps,
            replayed = json.optBoolean("replayed")
        )
    }

    private companion object {
        const val TIMEOUT_MILLIS = 30_000
    }
}

/**
 * Default binding until the account layer (#68) supplies a verified session. Sync then waits
 * durably instead of sending unauthenticated or cross-account data.
 */
@Singleton
class NoSessionProvider @Inject constructor() : SyncSessionProvider {
    override suspend fun session(): SyncSession =
        throw SyncAuthExpiredException("No signed-in account session")
}
