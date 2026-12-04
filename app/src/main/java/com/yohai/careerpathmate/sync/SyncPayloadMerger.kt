package com.yohai.careerpathmate.sync

import com.yohai.careerpathmate.local.model.SyncEntityType
import org.json.JSONObject

/**
 * Three-way merge for server-shaped job and step payloads.
 *
 * [base] is the last server snapshot the local edit was based on, [local] is the queued
 * local snapshot and [server] is the current cloud snapshot. A field changed on only one
 * side keeps that side's value. Identical changes are already applied. Only a different
 * change on both sides becomes a conflict that must be reviewed by the user.
 */
object SyncPayloadMerger {

    fun fieldsFor(entityType: SyncEntityType): List<String> = when (entityType) {
        SyncEntityType.Job -> JOB_FIELDS
        SyncEntityType.Step -> STEP_FIELDS
    }

    fun conflictingFields(
        entityType: SyncEntityType,
        base: String?,
        local: String?,
        server: String?
    ): List<String> {
        val baseJson = jsonOrNull(base)
        val localJson = jsonOrNull(local)
        val serverJson = jsonOrNull(server)
        return fieldsFor(entityType).filter { field ->
            val baseValue = value(baseJson, field)
            val localValue = value(localJson, field)
            val serverValue = value(serverJson, field)
            localValue != serverValue &&
                localValue != baseValue &&
                serverValue != baseValue
        }
    }

    /**
     * Returns a payload containing every independent local and server change. When
     * [conflictingFields] is not empty this still chooses the server value for the
     * unresolved fields; callers must retain the conflict instead of silently applying it.
     */
    fun merge(
        entityType: SyncEntityType,
        base: String?,
        local: String?,
        server: String?
    ): String {
        val baseJson = jsonOrNull(base)
        val localJson = jsonOrNull(local)
        val serverJson = jsonOrNull(server)
        val merged = JSONObject(serverJson?.toString() ?: localJson?.toString() ?: "{}")
        fieldsFor(entityType).forEach { field ->
            val baseValue = value(baseJson, field)
            val localValue = value(localJson, field)
            val serverValue = value(serverJson, field)
            val result = when {
                localValue == serverValue -> localValue
                localValue == baseValue -> serverValue
                serverValue == baseValue -> localValue
                // Independent edits use the server value for the unresolved field; the
                // conflict row keeps both values until the user decides.
                else -> serverValue
            }
            put(merged, field, result)
        }
        return merged.toString()
    }

    fun applyChoices(
        entityType: SyncEntityType,
        base: String?,
        local: String?,
        server: String?,
        choices: Map<String, SyncConflictChoice>
    ): String? {
        val localJson = jsonOrNull(local) ?: return null
        val serverJson = jsonOrNull(server)
        // Start with every independent change merged, then replace only the fields the
        // user explicitly decided.
        val resolved = JSONObject(
            merge(entityType, base, local, server)
        )
        fieldsFor(entityType).forEach { field ->
            when (choices[field]) {
                SyncConflictChoice.Local -> put(resolved, field, value(localJson, field))
                SyncConflictChoice.Cloud -> put(resolved, field, value(serverJson, field))
                null -> Unit
            }
        }
        return resolved.toString()
    }

    fun value(payload: String?, field: String): String = value(jsonOrNull(payload), field)

    private fun value(json: JSONObject?, field: String): String =
        if (json == null || !json.has(field) || json.isNull(field)) "" else json.optString(field)

    private fun put(json: JSONObject, field: String, value: String) {
        if (field == "step_date" && value.isBlank()) {
            json.remove(field)
        } else {
            json.put(field, value)
        }
    }

    private fun jsonOrNull(payload: String?): JSONObject? =
        payload?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { JSONObject(raw) }.getOrNull()
        }

    private val JOB_FIELDS = listOf(
        "company_name",
        "contact_name",
        "description",
        "status",
        "location"
    )

    private val STEP_FIELDS = listOf(
        "job_id",
        "name",
        "step_date",
        "status",
        "location"
    )
}

enum class SyncConflictChoice {
    Local,
    Cloud
}
