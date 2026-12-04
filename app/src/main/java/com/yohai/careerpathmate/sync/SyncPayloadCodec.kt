package com.yohai.careerpathmate.sync

import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobLocation
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import org.json.JSONObject
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Converts Room rows to the server-shaped JSON used by the #64 RPC payloads.
 *
 * Step dates are calendar days. They are formatted from the selected local calendar fields,
 * never by interpreting the legacy Room literal "Z" as UTC.
 */
object SyncPayloadCodec {
    fun encodeJob(job: JobEntity): String = JSONObject()
        .put("id", job.id)
        .put("company_name", job.companyName)
        .put("contact_name", job.contactName)
        .put("description", job.description)
        .put("status", job.status.name)
        .put("location", job.location.name)
        .toString()

    fun encodeStep(step: JobStepEntity): String {
        val json = JSONObject()
            .put("id", step.id)
            .put("job_id", step.jobId)
            .put("name", step.name)
            .put("status", step.status.name)
            .put("location", step.location.name)
        step.date?.let { json.put("step_date", formatDate(it)) }
        return json.toString()
    }

    fun decodeJob(payload: String?, workspaceId: String): JobEntity? {
        if (payload.isNullOrBlank()) return null
        return try {
            val json = JSONObject(payload)
            val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
            JobEntity(
                id = id,
                companyName = json.optString("company_name"),
                contactName = json.optString("contact_name"),
                description = json.optString("description"),
                status = runCatching { JobStatus.valueOf(json.getString("status")) }
                    .getOrNull() ?: return null,
                location = runCatching { JobLocation.valueOf(json.getString("location")) }
                    .getOrNull() ?: return null,
                workspaceId = workspaceId
            )
        } catch (_: Exception) {
            null
        }
    }

    fun decodeStep(payload: String?, workspaceId: String): JobStepEntity? {
        if (payload.isNullOrBlank()) return null
        return try {
            val json = JSONObject(payload)
            val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
            val jobId = json.optString("job_id").takeIf { it.isNotBlank() } ?: return null
            val dateText = json.optString("step_date").takeIf { it.isNotBlank() } ?: return null
            JobStepEntity(
                id = id,
                date = parseDate(dateText) ?: return null,
                name = json.optString("name"),
                status = runCatching { StepStatus.valueOf(json.getString("status")) }
                    .getOrNull() ?: return null,
                location = runCatching { StepLocation.valueOf(json.getString("location")) }
                    .getOrNull() ?: return null,
                jobId = jobId,
                workspaceId = workspaceId
            )
        } catch (_: Exception) {
            null
        }
    }

    fun stepDateOrNull(payload: String?): String? {
        if (payload.isNullOrBlank()) return null
        return runCatching {
            val value = JSONObject(payload).optString("step_date")
            if (value.isBlank() || parseDate(value) == null) null else value
        }.getOrNull()
    }

    fun jobFromPayload(json: JSONObject, workspaceId: String): JobEntity? =
        decodeJob(json.toString(), workspaceId)

    fun stepFromPayload(json: JSONObject, workspaceId: String): JobStepEntity? =
        decodeStep(json.toString(), workspaceId)

    fun formatDate(calendar: Calendar): String = dateFormatter().format(calendar.time)

    fun parseDate(value: String): Calendar? = try {
        val parsed = dateFormatter().parse(value) ?: return null
        Calendar.getInstance().apply { time = parsed }
    } catch (_: ParseException) {
        null
    }

    private fun dateFormatter() = SimpleDateFormat(DATE_FORMAT, Locale.US).apply {
        isLenient = false
    }

    private const val DATE_FORMAT = "yyyy-MM-dd"
}
