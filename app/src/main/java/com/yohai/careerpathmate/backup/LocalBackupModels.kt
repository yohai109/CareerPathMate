package com.yohai.careerpathmate.backup

import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobLocation
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import java.util.Calendar

enum class LocalBackupError {
    Malformed,
    UnsupportedFormat,
    UnsupportedVersion,
    TooLarge,
    InvalidStructure,
    DuplicateId,
    MissingParent
}

/**
 * User-facing tracker data for one workspace only.
 *
 * The document deliberately has no owner id, workspace id, auth session, token, sync cursor,
 * outbox, tombstone or conflict fields. A backup is portable tracker content, never an
 * account snapshot.
 */
data class LocalBackupDocument(
    val format: String = LocalBackupCodec.FORMAT,
    val version: Int = LocalBackupCodec.VERSION,
    val exportedAt: Long = 0L,
    val jobs: List<LocalBackupJob> = emptyList(),
    val steps: List<LocalBackupStep> = emptyList()
) {
    val jobCount: Int
        get() = jobs.size

    val stepCount: Int
        get() = steps.size
}

data class LocalBackupJob(
    val id: String,
    val companyName: String,
    val contactName: String,
    val description: String,
    val status: JobStatus,
    val location: JobLocation
) {
    fun toEntity(workspaceId: String) = JobEntity(
        id = id,
        companyName = companyName,
        contactName = contactName,
        description = description,
        status = status,
        location = location,
        workspaceId = workspaceId
    )
}

data class LocalBackupStep(
    val id: String,
    val jobId: String,
    val date: Calendar?,
    val name: String,
    val status: StepStatus,
    val location: StepLocation
) {
    fun toEntity(workspaceId: String) = JobStepEntity(
        id = id,
        date = date,
        name = name,
        status = status,
        location = location,
        jobId = jobId,
        workspaceId = workspaceId
    )
}
