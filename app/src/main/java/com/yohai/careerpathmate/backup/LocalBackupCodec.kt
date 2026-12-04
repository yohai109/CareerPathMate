package com.yohai.careerpathmate.backup

import com.yohai.careerpathmate.local.model.JobLocation
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.sync.SyncPayloadCodec
import com.yohai.careerpathmate.validation.FormValidation
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Versioned JSON contract for manual local backups.
 *
 * Version 1 is intentionally small and app-specific. It contains only tracker rows from the
 * workspace that was active when the user chose Export. Account ids, sign-in credentials,
 * access/refresh tokens, sync cursors, outbox mutations, tombstones and conflicts have no
 * representation in the format.
 */
object LocalBackupCodec {
    const val FORMAT = "careerpathmate.local-backup"
    const val VERSION = 1

    /** The import screen rejects larger files before parsing them. */
    const val MAX_BACKUP_BYTES = 8 * 1024 * 1024

    const val MAX_JOBS = 10_000
    const val MAX_STEPS = 100_000

    private const val ID_MAX_LENGTH = 200
    private const val DATE_MAX_LENGTH = 32

    sealed interface ParseResult {
        data class Success(val document: LocalBackupDocument) : ParseResult

        data class Failure(
            val error: LocalBackupError,
            val detail: String? = null
        ) : ParseResult
    }

    fun encode(document: LocalBackupDocument): String {
        val root = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("exportedAt", document.exportedAt)

        val jobs = JSONArray()
        document.jobs.forEach { job ->
            jobs.put(
                JSONObject()
                    .put("id", job.id)
                    .put("companyName", job.companyName)
                    .put("contactName", job.contactName)
                    .put("description", job.description)
                    .put("status", job.status.name)
                    .put("location", job.location.name)
            )
        }
        root.put("jobs", jobs)

        val steps = JSONArray()
        document.steps.forEach { step ->
            steps.put(
                JSONObject()
                    .put("id", step.id)
                    .put("jobId", step.jobId)
                    .put("date", step.date?.let(SyncPayloadCodec::formatDate) ?: JSONObject.NULL)
                    .put("name", step.name)
                    .put("status", step.status.name)
                    .put("location", step.location.name)
            )
        }
        root.put("steps", steps)

        return root.toString(2)
    }

    fun decode(text: String): ParseResult {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_BACKUP_BYTES) {
            return ParseResult.Failure(LocalBackupError.TooLarge)
        }

        val root = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return ParseResult.Failure(LocalBackupError.Malformed)
        }

        val format = requiredString(root, "format")
            ?: return ParseResult.Failure(LocalBackupError.Malformed, "missing format")
        if (format != FORMAT) {
            return ParseResult.Failure(LocalBackupError.UnsupportedFormat, format)
        }

        val version = runCatching { root.getInt("version") }.getOrNull()
            ?: return ParseResult.Failure(LocalBackupError.Malformed, "missing version")
        if (version != VERSION) {
            return ParseResult.Failure(LocalBackupError.UnsupportedVersion, version.toString())
        }

        val jobArray = root.optJSONArray("jobs")
            ?: return ParseResult.Failure(LocalBackupError.InvalidStructure, "jobs")
        val stepArray = root.optJSONArray("steps")
            ?: return ParseResult.Failure(LocalBackupError.InvalidStructure, "steps")
        if (jobArray.length() > MAX_JOBS || stepArray.length() > MAX_STEPS) {
            return ParseResult.Failure(LocalBackupError.TooLarge)
        }

        val jobs = mutableListOf<LocalBackupJob>()
        for (index in 0 until jobArray.length()) {
            val json = jobArray.optJSONObject(index)
                ?: return ParseResult.Failure(LocalBackupError.InvalidStructure, "jobs[$index]")
            parseJob(json)?.let { jobs += it }
                ?: return ParseResult.Failure(LocalBackupError.InvalidStructure, "jobs[$index]")
        }

        val steps = mutableListOf<LocalBackupStep>()
        for (index in 0 until stepArray.length()) {
            val json = stepArray.optJSONObject(index)
                ?: return ParseResult.Failure(LocalBackupError.InvalidStructure, "steps[$index]")
            parseStep(json)?.let { steps += it }
                ?: return ParseResult.Failure(LocalBackupError.InvalidStructure, "steps[$index]")
        }

        val document = LocalBackupDocument(
            exportedAt = root.optLong("exportedAt", 0L),
            jobs = jobs,
            steps = steps
        )
        validate(document)?.let { error ->
            return ParseResult.Failure(error)
        }
        return ParseResult.Success(document)
    }

    /** Rechecks invariants for documents that did not come straight from [decode]. */
    fun validate(document: LocalBackupDocument): LocalBackupError? {
        if (document.format != FORMAT) return LocalBackupError.UnsupportedFormat
        if (document.version != VERSION) return LocalBackupError.UnsupportedVersion
        if (document.jobs.size > MAX_JOBS || document.steps.size > MAX_STEPS) {
            return LocalBackupError.TooLarge
        }

        val jobIds = hashSetOf<String>()
        document.jobs.forEach { job ->
            if (!validId(job.id)) return LocalBackupError.InvalidStructure
            if (!jobIds.add(job.id)) return LocalBackupError.DuplicateId
        }

        val stepIds = hashSetOf<String>()
        document.steps.forEach { step ->
            if (!validId(step.id) || !validId(step.jobId)) {
                return LocalBackupError.InvalidStructure
            }
            if (!stepIds.add(step.id)) return LocalBackupError.DuplicateId
            if (step.jobId !in jobIds) return LocalBackupError.MissingParent
        }
        return null
    }

    private fun parseJob(json: JSONObject): LocalBackupJob? {
        val id = requiredId(json, "id") ?: return null
        val companyName = requiredText(json, "companyName", FormValidation.COMPANY_NAME_MAX_LENGTH)
            ?: return null
        val contactName = optionalText(json, "contactName", FormValidation.CONTACT_NAME_MAX_LENGTH)
            ?: return null
        val description = optionalText(
            json,
            "description",
            FormValidation.JOB_DESCRIPTION_MAX_LENGTH
        ) ?: return null
        val status = enumValue<JobStatus>(json, "status") ?: return null
        val location = enumValue<JobLocation>(json, "location") ?: return null

        return LocalBackupJob(
            id = id,
            companyName = companyName,
            contactName = contactName,
            description = description,
            status = status,
            location = location
        )
    }

    private fun parseStep(json: JSONObject): LocalBackupStep? {
        val id = requiredId(json, "id") ?: return null
        val jobId = requiredId(json, "jobId") ?: return null
        val date = if (json.isNull("date") || !json.has("date")) {
            null
        } else {
            val text = requiredText(json, "date", DATE_MAX_LENGTH) ?: return null
            SyncPayloadCodec.parseDate(text) ?: return null
        }
        val name = requiredText(json, "name", FormValidation.STEP_DESCRIPTION_MAX_LENGTH)
            ?: return null
        val status = enumValue<StepStatus>(json, "status") ?: return null
        val location = enumValue<StepLocation>(json, "location") ?: return null

        return LocalBackupStep(
            id = id,
            jobId = jobId,
            date = date,
            name = name,
            status = status,
            location = location
        )
    }

    private fun requiredId(json: JSONObject, key: String): String? =
        requiredText(json, key, ID_MAX_LENGTH)?.takeIf { it.isNotBlank() }

    private fun requiredText(json: JSONObject, key: String, maxLength: Int): String? {
        val value = optionalText(json, key, maxLength) ?: return null
        return value.takeIf { it.isNotBlank() }
    }

    private fun optionalText(json: JSONObject, key: String, maxLength: Int): String? {
        if (!json.has(key) || json.isNull(key)) return ""
        val value = json.opt(key)
        if (value !is String) return null
        return value.takeIf { it.length <= maxLength }
    }

    private fun requiredString(json: JSONObject, key: String): String? {
        if (!json.has(key) || json.isNull(key)) return null
        return json.opt(key) as? String
    }

    private inline fun <reified T : Enum<T>> enumValue(json: JSONObject, key: String): T? {
        val raw = requiredString(json, key) ?: return null
        return enumValues<T>().firstOrNull { it.name == raw }
    }

    private fun validId(id: String): Boolean =
        id.isNotBlank() && id.length <= ID_MAX_LENGTH
}
