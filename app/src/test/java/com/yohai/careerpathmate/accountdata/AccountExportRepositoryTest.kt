package com.yohai.careerpathmate.accountdata

import android.content.Context
import androidx.room.Room
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.model.SyncConflictEntity
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOperation
import com.yohai.careerpathmate.local.model.SyncOutboxEntity
import com.yohai.careerpathmate.local.model.SyncOutboxStatus
import com.yohai.careerpathmate.local.model.SyncRecordEntity
import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountExportRepositoryTest {

    private lateinit var database: MainDatabase
    private lateinit var workspaceManager: WorkspaceManager
    private lateinit var exporter: RoomAccountExporter

    private val accountA = Workspace.account("account-a")
    private val accountB = Workspace.account("account-b")

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, MainDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        workspaceManager = WorkspaceManager()
        workspaceManager.openAccount("account-a")
        exporter = RoomAccountExporter(
            database = database,
            syncDao = database.syncDao(),
            workspaceManager = workspaceManager,
            clock = { 1_800_000_000_000L },
            context = context
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun exportContainsOnlyTheActiveAccountsSyncedLinkedRecords() = kotlinx.coroutines.runBlocking {
        val syncDao = database.syncDao()
        syncDao.upsertRecord(record(accountA.id, SyncEntityType.Job, job("job-a", "Acme")))
        syncDao.upsertRecord(record(accountA.id, SyncEntityType.Step, step("step-a", "job-a")))

        // A pending parent and its otherwise-synced child are both excluded.
        syncDao.upsertRecord(record(accountA.id, SyncEntityType.Job, job("job-pending", "Draft")))
        syncDao.upsertRecord(
            record(accountA.id, SyncEntityType.Step, step("step-under-pending", "job-pending"))
        )
        syncDao.upsertOutbox(outbox(accountA.id, SyncEntityType.Job, "job-pending"))

        // A conflict is excluded even though a server snapshot exists.
        syncDao.upsertRecord(record(accountA.id, SyncEntityType.Job, job("job-conflict", "Conflict")))
        syncDao.upsertConflict(conflict(accountA.id, SyncEntityType.Job, "job-conflict"))

        // Other accounts and guest data must never be queried.
        syncDao.upsertRecord(record(accountB.id, SyncEntityType.Job, job("job-b", "Other")))
        syncDao.upsertRecord(record(Workspace.GUEST_ID, SyncEntityType.Job, job("job-guest", "Guest")))

        val result = exporter.prepare()
        assertTrue(result is AccountExportOutcome.Ready)
        val snapshot = (result as AccountExportOutcome.Ready).snapshot

        assertEquals(1, snapshot.jobCount)
        assertEquals(1, snapshot.stepCount)
        assertEquals(1, snapshot.excludedPendingEdits)
        assertEquals(1, snapshot.excludedConflicts)

        val root = JSONObject(snapshot.json)
        assertEquals("careerpathmate-account-export", root.getString("format"))
        assertEquals(1, root.getInt("version"))
        assertFalse(root.has("account_id"))
        assertFalse(snapshot.json.contains("account-a"))
        assertFalse(snapshot.json.contains("job-b"))
        assertFalse(snapshot.json.contains("job-guest"))

        val jobs = root.getJSONArray("jobs")
        assertEquals(1, jobs.length())
        val job = jobs.getJSONObject(0)
        assertEquals("job-a", job.getString("id"))
        assertEquals("Acme", job.getString("company_name"))
        assertFalse(job.has("revision"))
        assertFalse(job.has("workspaceId"))

        val steps = root.getJSONArray("steps")
        assertEquals(1, steps.length())
        val step = steps.getJSONObject(0)
        assertEquals("step-a", step.getString("id"))
        assertEquals("job-a", step.getString("job_id"))
        assertEquals("2026-05-01", step.getString("step_date"))

        assertEquals(
            RuntimeEnvironment.getApplication().getString(R.string.account_export_notice),
            root.getString("notice")
        )
        val exclusions = root.getJSONObject("exclusions")
        assertEquals(1, exclusions.getInt("pending_local_edits"))
        assertEquals(1, exclusions.getInt("conflicts"))
    }

    @Test
    fun failedOutboxEditsAreExcludedAndCounted() = kotlinx.coroutines.runBlocking {
        val syncDao = database.syncDao()
        syncDao.upsertRecord(record(accountA.id, SyncEntityType.Job, job("job-a", "Acme")))
        syncDao.upsertRecord(record(accountA.id, SyncEntityType.Job, job("job-failed", "Failed")))
        syncDao.upsertOutbox(
            outbox(
                accountA.id,
                SyncEntityType.Job,
                "job-failed",
                status = SyncOutboxStatus.Failed
            )
        )

        val result = exporter.prepare() as AccountExportOutcome.Ready

        assertEquals(1, result.snapshot.jobCount)
        assertEquals(1, result.snapshot.excludedPendingEdits)
    }

    @Test
    fun guestWorkspaceCannotExport() = kotlinx.coroutines.runBlocking {
        workspaceManager.signOut()

        assertEquals(AccountExportOutcome.NotSignedIn, exporter.prepare())
    }

    @Test
    fun deletingStepLinksAreNotInventedForMissingParents() = kotlinx.coroutines.runBlocking {
        database.syncDao().upsertRecord(
            record(accountA.id, SyncEntityType.Step, step("orphan", "missing-job"))
        )

        val snapshot = (exporter.prepare() as AccountExportOutcome.Ready).snapshot

        assertEquals(0, snapshot.jobCount)
        assertEquals(0, snapshot.stepCount)
        assertEquals(0, JSONObject(snapshot.json).getJSONArray("steps").length())
    }

    private fun record(
        workspaceId: String,
        type: SyncEntityType,
        payload: String
    ) = SyncRecordEntity(
        workspaceId = workspaceId,
        entityType = type,
        entityId = JSONObject(payload).getString("id"),
        serverRevision = 1,
        deleted = false,
        payload = payload,
        updatedAt = 1
    )

    private fun outbox(
        workspaceId: String,
        type: SyncEntityType,
        entityId: String,
        status: SyncOutboxStatus = SyncOutboxStatus.Pending
    ) = SyncOutboxEntity(
        mutationId = "mutation-$entityId",
        workspaceId = workspaceId,
        entityType = type,
        entityId = entityId,
        parentId = null,
        operation = SyncOperation.Update,
        payload = "{}",
        baseRevision = 1,
        status = status,
        createdAt = 1
    )

    private fun conflict(
        workspaceId: String,
        type: SyncEntityType,
        entityId: String
    ) = SyncConflictEntity(
        workspaceId = workspaceId,
        entityType = type,
        entityId = entityId,
        parentId = null,
        localPayload = "{}",
        serverPayload = "{}",
        basePayload = "{}",
        serverRevision = 1,
        serverDeleted = false,
        createdAt = 1,
        updatedAt = 1
    )

    private fun job(id: String, company: String) = JSONObject()
        .put("id", id)
        .put("company_name", company)
        .put("contact_name", "")
        .put("description", "")
        .put("status", "OnGoing")
        .put("location", "Hybrid")
        .toString()

    private fun step(id: String, jobId: String) = JSONObject()
        .put("id", id)
        .put("job_id", jobId)
        .put("name", "Applied")
        .put("status", "Current")
        .put("location", "Remote")
        .put("step_date", "2026-05-01")
        .toString()
}
