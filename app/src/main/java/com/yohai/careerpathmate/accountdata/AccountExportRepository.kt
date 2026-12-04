package com.yohai.careerpathmate.accountdata

import android.net.Uri
import androidx.room.withTransaction
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.dao.SyncDao
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.sync.SyncClock
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

interface AccountExporter {
    suspend fun prepare(): AccountExportOutcome
}

interface AccountExportWriter {
    suspend fun write(uri: Uri, content: String): AccountExportWriteResult
}

/**
 * Builds the account export from Room's server snapshots, not from the mutable local rows.
 *
 * Pending/failed outbox mutations and conflicts therefore cannot leak into an export. The
 * whole read runs in one Room transaction, so a concurrent sync cannot produce a job list
 * from one moment and a step list from another. Guest data and other account workspaces are
 * never queried.
 */
@Singleton
class RoomAccountExporter @Inject constructor(
    private val database: MainDatabase,
    private val syncDao: SyncDao,
    private val workspaceManager: WorkspaceManager,
    private val clock: SyncClock
) : AccountExporter {

    override suspend fun prepare(): AccountExportOutcome {
        val token = workspaceManager.current()
        val workspace = token.workspace
        if (workspace.isGuest) return AccountExportOutcome.NotSignedIn
        val accountId = workspace.accountId ?: return AccountExportOutcome.NotSignedIn

        val outcome = database.withTransaction {
            val records = syncDao.getRecords(workspace.id)
            val unsynced = syncDao.getUnsyncedOutbox(workspace.id)
            val conflicts = syncDao.getConflicts(workspace.id)

            val excluded = buildSet {
                unsynced.forEach { add(it.entityType to it.entityId) }
                conflicts.forEach { add(it.entityType to it.entityId) }
            }

            val jobs = records
                .asSequence()
                .filter { it.entityType == SyncEntityType.Job && !it.deleted }
                .filter { (it.entityType to it.entityId) !in excluded }
                .mapNotNull { record ->
                    record.payload?.let { payload ->
                        jobJson(payload)?.let { record.entityId to it }
                    }
                }
                .sortedBy { it.first }
                .toList()

            val jobIds = jobs.mapTo(mutableSetOf()) { it.first }
            val steps = records
                .asSequence()
                .filter { it.entityType == SyncEntityType.Step && !it.deleted }
                .filter { (it.entityType to it.entityId) !in excluded }
                .mapNotNull { record ->
                    record.payload?.let { payload ->
                        stepJson(payload)
                    }
                }
                // A step is only useful if its parent job is in the same export.
                .filter { jobIds.contains(it.optString("job_id")) }
                .sortedBy { it.optString("id") }
                .toList()

            val root = JSONObject()
                .put("format", EXPORT_FORMAT)
                .put("version", EXPORT_VERSION)
                .put(
                    "exported_at",
                    Instant.ofEpochMilli(clock.now()).toString()
                )
                .put(
                    "notice",
                    "Only jobs and steps already synced to this signed-in account are " +
                        "included. Pending or conflicting local edits, guest data, " +
                        "sign-in tokens and sync metadata are excluded."
                )
                .put(
                    "exclusions",
                    JSONObject()
                        .put("pending_local_edits", unsynced
                            .map { it.entityType to it.entityId }
                            .distinct()
                            .size)
                        .put("conflicts", conflicts
                            .map { it.entityType to it.entityId }
                            .distinct()
                            .size)
                )
                .put("jobs", JSONArray(jobs.map { it.second }))
                .put("steps", JSONArray(steps))

            AccountExportSnapshot(
                fileName = exportFileName(),
                json = root.toString(2),
                jobCount = jobs.size,
                stepCount = steps.size,
                excludedPendingEdits = unsynced
                    .map { it.entityType to it.entityId }
                    .distinct()
                    .size,
                excludedConflicts = conflicts
                    .map { it.entityType to it.entityId }
                    .distinct()
                    .size
            ).also {
                // The account id is intentionally not written into the file.
                check(accountId.isNotBlank())
            }
        }

        if (!workspaceManager.isActive(token)) {
            return AccountExportOutcome.WorkspaceChanged
        }
        return AccountExportOutcome.Ready(outcome)
    }

    private fun jobJson(payload: String): JSONObject? = runCatching {
        val source = JSONObject(payload)
        val id = source.optString("id").takeIf { it.isNotBlank() } ?: return null
        JSONObject()
            .put("id", id)
            .put("company_name", source.optString("company_name"))
            .put("contact_name", source.optString("contact_name"))
            .put("description", source.optString("description"))
            .put("status", source.optString("status"))
            .put("location", source.optString("location"))
    }.getOrNull()

    private fun stepJson(payload: String): JSONObject? = runCatching {
        val source = JSONObject(payload)
        val id = source.optString("id").takeIf { it.isNotBlank() } ?: return null
        val jobId = source.optString("job_id").takeIf { it.isNotBlank() } ?: return null
        JSONObject()
            .put("id", id)
            .put("job_id", jobId)
            .put("name", source.optString("name"))
            .put("status", source.optString("status"))
            .put("location", source.optString("location"))
            .put("step_date", source.optString("step_date"))
    }.getOrNull()

    private fun exportFileName(): String =
        "careerpathmate-account-${fileNameDateFormatter().format(
            Instant.ofEpochMilli(clock.now()).atZone(ZoneOffset.UTC)
        )}.json"

    private fun fileNameDateFormatter() = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    private companion object {
        const val EXPORT_FORMAT = "careerpathmate-account-export"
        const val EXPORT_VERSION = 1
    }
}

@Singleton
class AndroidAccountExportWriter @Inject constructor(
    @ApplicationContext private val context: android.content.Context
) : AccountExportWriter {
    override suspend fun write(uri: Uri, content: String): AccountExportWriteResult =
        withContext(Dispatchers.IO) {
            try {
                val stream = context.contentResolver.openOutputStream(uri, "wt")
                    ?: return@withContext AccountExportWriteResult.Failed("stream_unavailable")
                stream.bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.write(content)
                }
                AccountExportWriteResult.Success
            } catch (_: SecurityException) {
                AccountExportWriteResult.Failed("permission_denied")
            } catch (_: Exception) {
                AccountExportWriteResult.Failed("write_failed")
            }
        }
}
