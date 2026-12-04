package com.yohai.careerpathmate.sync

import android.content.Context
import androidx.room.Room
import com.yohai.careerpathmate.backup.LocalBackupCollisionChecker
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.dao.SyncDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobLocation
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOperation
import com.yohai.careerpathmate.local.model.SyncOutboxStatus
import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import java.util.Calendar
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfflineSyncEngineTest {

    private lateinit var database: MainDatabase
    private lateinit var syncDao: SyncDao
    private lateinit var workspaceManager: WorkspaceManager
    private lateinit var writer: RoomTrackerWriter
    private lateinit var engine: OfflineSyncEngine
    private lateinit var server: FakeSyncServer
    private lateinit var sessions: TestSessionProvider
    private lateinit var ids: TestIds
    private lateinit var trigger: RecordingTrigger
    private lateinit var token: com.yohai.careerpathmate.local.workspace.WorkspaceToken

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, MainDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        syncDao = database.syncDao()
        workspaceManager = WorkspaceManager()
        token = workspaceManager.openAccount(ACCOUNT_A)
        server = FakeSyncServer(ACCOUNT_A)
        sessions = TestSessionProvider(SyncSession(ACCOUNT_A, "token-a"))
        ids = TestIds()
        trigger = RecordingTrigger()
        writer = writer(database, workspaceManager, trigger, ids)
        engine = engine(database, workspaceManager, server, sessions, ids)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun dependencyOrder_pushesJobBeforeStepsAndPreservesCalendarDay(): Unit = runBlocking {
        val job = job("job-1")
        val step1 = step("step-1", job.id, day(2026, Calendar.FEBRUARY, 28))
        val step2 = step("step-2", job.id, day(2026, Calendar.MARCH, 1))

        writer.saveJob(job, token)
        writer.createStep(step1, token)
        writer.createStep(step2, token)

        assertEquals(3, pendingOutbox().size)
        val result = engine.syncActiveAccount()

        assertTrue(result is SyncRunResult.Success)
        assertEquals(
            listOf(
                SyncEntityType.Job to SyncOperation.Create,
                SyncEntityType.Step to SyncOperation.Create,
                SyncEntityType.Step to SyncOperation.Create
            ),
            server.pushes.map { it.entityType to it.operation }
        )
        assertEquals(setOf("job-1"), server.jobIds())
        assertEquals(listOf("2026-02-28", "2026-03-01"), server.stepDates())
        assertTrue(pendingOutbox().isEmpty())
        assertEquals(
            listOf("step-1", "step-2"),
            database.stepsDao().getStepsForJobId(token.workspace.id, job.id).first().map { it.id }
        )
    }

    @Test
    fun bootstrap_pagesFromZeroAndResumesFromTheSavedCursor(): Unit = runBlocking {
        server.seedJob(job("remote-1"))
        server.seedJob(job("remote-2"))
        server.seedJob(job("remote-3"))
        server.seedJob(job("remote-4"))
        server.seedJob(job("remote-5"))
        server.forcedPageSize = 2

        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        val cursor = syncDao.getCursor(token.workspace.id)
        assertNotNull(cursor)
        assertEquals(5, cursor!!.cursor)
        assertTrue(cursor.bootstrapCompleted)
        assertEquals(
            listOf("remote-1", "remote-2", "remote-3", "remote-4", "remote-5"),
            database.jobsDao().getAll(token.workspace.id).first().map { it.id }
        )

        server.seedJob(job("remote-6"))
        server.pullCalls.clear()

        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        assertEquals(5, server.pullCalls.first())
        assertEquals(6, syncDao.getCursor(token.workspace.id)!!.cursor)
        assertEquals(
            6,
            database.jobsDao().getAll(token.workspace.id).first().size
        )
    }

    @Test
    fun transientPullFailure_leavesCursorAndRowsUnchangedThenResumes(): Unit = runBlocking {
        server.seedJob(job("remote-1"))
        server.seedJob(job("remote-2"))
        server.failNextPull = SyncTransientException("offline")

        val failed = engine.syncActiveAccount()

        assertTrue(failed is SyncRunResult.RetryableFailure)
        assertEquals(0, syncDao.getCursor(token.workspace.id)?.cursor ?: 0)
        assertTrue(database.jobsDao().getAll(token.workspace.id).first().isEmpty())

        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)
        assertEquals(2, syncDao.getCursor(token.workspace.id)!!.cursor)
        assertEquals(2, database.jobsDao().getAll(token.workspace.id).first().size)
    }

    @Test
    fun lostResponse_retriesTheSameMutationIdWithoutDuplicatingTheRow(): Unit = runBlocking {
        writer.saveJob(job("job-1"), token)
        var lost = false
        server.pushInterceptor = { _, apply ->
            if (!lost) {
                lost = true
                apply()
                throw SyncTransientException("response lost")
            }
            apply()
        }

        assertTrue(engine.syncActiveAccount() is SyncRunResult.RetryableFailure)
        assertEquals(1, pendingOutbox().size)
        assertEquals(1, server.jobIds().size)

        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        assertEquals(2, server.pushes.size)
        assertEquals(server.pushes[0].mutationId, server.pushes[1].mutationId)
        assertEquals(1, server.jobIds().size)
        assertEquals(1L, server.revisionOfJob("job-1"))
        assertTrue(pendingOutbox().isEmpty())
        assertEquals(1, database.jobsDao().getAll(token.workspace.id).first().size)
    }

    @Test
    fun deletion_convergesAndTombstonesPreventResurrection(): Unit = runBlocking {
        val job = job("job-1")
        val step = step("step-1", job.id, day(2026, Calendar.MARCH, 1))
        writer.saveJob(job, token)
        writer.createStep(step, token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        writer.deleteStep(step.id, token)
        writer.deleteJobs(listOf(job.id), token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        assertTrue(database.jobsDao().getAll(token.workspace.id).first().isEmpty())
        assertTrue(
            database.stepsDao().getStepsForJobId(token.workspace.id, job.id).first().isEmpty()
        )
        assertTrue(server.jobIds().isEmpty())
        assertTrue(server.stepIds().isEmpty())
        assertNotNull(syncDao.getTombstone(token.workspace.id, SyncEntityType.Job, job.id))
        assertNotNull(syncDao.getTombstone(token.workspace.id, SyncEntityType.Step, step.id))

        // A fresh device boots from cursor zero and must observe create -> delete, not rows.
        val freshDatabase = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            MainDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val freshManager = WorkspaceManager()
            val freshToken = freshManager.openAccount(ACCOUNT_A)
            val freshWriter = writer(freshDatabase, freshManager, RecordingTrigger(), TestIds())
            val freshEngine = engine(freshDatabase, freshManager, server, sessions, TestIds())

            assertTrue(freshEngine.syncActiveAccount() is SyncRunResult.Success)
            assertTrue(
                freshDatabase.jobsDao().getAll(freshToken.workspace.id).first().isEmpty()
            )
            assertNotNull(
                freshDatabase.syncDao().getTombstone(
                    freshToken.workspace.id,
                    SyncEntityType.Job,
                    job.id
                )
            )

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { freshWriter.saveJob(job, freshToken) }
            }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { freshWriter.createStep(step, freshToken) }
            }
        } finally {
            freshDatabase.close()
        }
    }

    @Test
    fun authExpiry_keepsTheDurableOutboxUntilTheSameAccountSignsInAgain(): Unit = runBlocking {
        writer.saveJob(job("job-1"), token)
        sessions.session = null

        val result = engine.syncActiveAccount()

        assertTrue(result is SyncRunResult.NeedsReauthentication)
        assertEquals(1, pendingOutbox().size)
        assertTrue(syncDao.getCursor(token.workspace.id)!!.needsReauthentication)
        assertTrue(server.pushes.isEmpty())

        sessions.session = SyncSession(ACCOUNT_A, "token-a")
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        assertTrue(pendingOutbox().isEmpty())
        assertFalse(syncDao.getCursor(token.workspace.id)!!.needsReauthentication)
        assertEquals(setOf("job-1"), server.jobIds())
    }

    @Test
    fun permanentValidationFailure_marksOnlyThatRecordAndOtherRecordsStillSync(): Unit = runBlocking {
        writer.saveJob(job("job-invalid"), token)
        writer.saveJob(job("job-valid"), token)
        var rejected = false
        server.pushInterceptor = { mutation, apply ->
            if (mutation.entityId == "job-invalid" && !rejected) {
                rejected = true
                throw SyncPermanentException("invalid_status")
            }
            apply()
        }

        val result = engine.syncActiveAccount()

        assertTrue(result is SyncRunResult.Success)
        assertEquals(1, (result as SyncRunResult.Success).failed)
        val failed = syncDao.getOutbox(token.workspace.id, SyncOutboxStatus.Failed)
        val pending = syncDao.getOutbox(token.workspace.id, SyncOutboxStatus.Pending)
        assertEquals(listOf("job-invalid"), failed.map { it.entityId })
        assertEquals("invalid_status", failed.single().lastError)
        assertTrue(pending.isEmpty())
        assertTrue(server.jobIds().contains("job-valid"))
        assertFalse(server.jobIds().contains("job-invalid"))

        // A later local edit supersedes the rejected draft and is retried.
        writer.saveJob(job("job-invalid").copy(companyName = "Fixed"), token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)
        assertTrue(server.jobIds().contains("job-invalid"))
    }

    @Test
    fun independentFieldEdits_mergeAutomaticallyWithoutAConflict(): Unit = runBlocking {
        val job = job("job-1")
        writer.saveJob(job, token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        server.updateJobExternally(job.id, "Server value")
        writer.saveJob(
            job.copy(description = "Local description"),
            token
        )

        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        val merged = server.currentJob(job.id)!!
        assertEquals("Server value", merged.companyName)
        assertEquals("Local description", merged.description)
        assertNull(
            syncDao.getConflict(token.workspace.id, SyncEntityType.Job, job.id)
        )
        assertTrue(pendingOutbox().isEmpty())
    }

    @Test
    fun identicalFieldValues_areTreatedAsAlreadyApplied(): Unit = runBlocking {
        val job = job("job-1")
        writer.saveJob(job, token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        server.updateJobExternally(job.id, "Same value")
        writer.saveJob(job.copy(companyName = "Same value"), token)

        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        assertEquals("Same value", server.currentJob(job.id)!!.companyName)
        assertNull(
            syncDao.getConflict(token.workspace.id, SyncEntityType.Job, job.id)
        )
        assertTrue(pendingOutbox().isEmpty())
    }

    @Test
    fun sameFieldConflict_keepsBothValuesUntilExplicitChoice(): Unit = runBlocking {
        val job = job("job-1")
        writer.saveJob(job, token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        server.updateJobExternally(job.id, "Server value")
        writer.saveJob(job.copy(companyName = "Local value"), token)

        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        val local = syncDao.findJob(token.workspace.id, job.id)
        val conflict = syncDao.getConflict(token.workspace.id, SyncEntityType.Job, job.id)
        assertEquals("Local value", local!!.companyName)
        assertNotNull(conflict)
        assertEquals("Local value", SyncPayloadMerger.value(conflict!!.localPayload, "company_name"))
        assertEquals("Server value", SyncPayloadMerger.value(conflict.serverPayload, "company_name"))
        assertEquals(2L, conflict.serverRevision)
        assertEquals("Server value", server.currentJob(job.id)!!.companyName)
        assertTrue(pendingOutbox().isEmpty())

        val resolution = statusRepository().resolveConflict(
            SyncEntityType.Job,
            job.id,
            conflict.serverRevision,
            mapOf("company_name" to SyncConflictChoice.Local)
        )
        assertEquals(ConflictResolutionResult.Applied, resolution)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        assertEquals("Local value", server.currentJob(job.id)!!.companyName)
        assertEquals(3L, syncDao.getRecord(
            token.workspace.id,
            SyncEntityType.Job,
            job.id
        )!!.serverRevision)
    }

    @Test
    fun stepConflictStaysLinkedToItsJobAndResolvesPerField(): Unit = runBlocking {
        val job = job("job-1")
        val step = step("step-1", job.id, day(2026, Calendar.MARCH, 1))
        writer.saveJob(job, token)
        writer.createStep(step, token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        server.updateStepExternally(step.id, "Cloud step")
        writer.createStep(step.copy(name = "Local step"), token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        val conflict = syncDao.getConflict(token.workspace.id, SyncEntityType.Step, step.id)
        assertNotNull(conflict)
        assertEquals(job.id, conflict!!.parentId)
        assertEquals("Local step", SyncPayloadMerger.value(conflict.localPayload, "name"))
        assertEquals("Cloud step", SyncPayloadMerger.value(conflict.serverPayload, "name"))

        assertEquals(
            ConflictResolutionResult.Applied,
            statusRepository().resolveConflict(
                SyncEntityType.Step,
                step.id,
                conflict.serverRevision,
                mapOf("name" to SyncConflictChoice.Local)
            )
        )
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)
        assertEquals("Local step", server.currentStep(step.id)!!.name)
    }

    @Test
    fun choosingCloudValue_keepsCloudFieldAndLocalIndependentEdits(): Unit = runBlocking {
        val job = job("job-1")
        writer.saveJob(job, token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        server.updateJobExternally(job.id, "Server value")
        writer.saveJob(
            job.copy(companyName = "Local value", description = "Local description"),
            token
        )
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)
        val conflict = syncDao.getConflict(token.workspace.id, SyncEntityType.Job, job.id)!!

        val resolution = statusRepository().resolveConflict(
            SyncEntityType.Job,
            job.id,
            conflict.serverRevision,
            mapOf("company_name" to SyncConflictChoice.Cloud)
        )
        assertEquals(ConflictResolutionResult.Applied, resolution)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        val resolved = server.currentJob(job.id)!!
        assertEquals("Server value", resolved.companyName)
        assertEquals("Local description", resolved.description)
    }

    @Test
    fun staleResolutionRevision_requiresReviewAndKeepsBothSides(): Unit = runBlocking {
        val job = job("job-1")
        writer.saveJob(job, token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        server.updateJobExternally(job.id, "Server value")
        writer.saveJob(job.copy(companyName = "Local value"), token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)
        val conflict = syncDao.getConflict(token.workspace.id, SyncEntityType.Job, job.id)!!

        server.updateJobExternally(job.id, "Newer server value")
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        val resolution = statusRepository().resolveConflict(
            SyncEntityType.Job,
            job.id,
            conflict.serverRevision,
            mapOf("company_name" to SyncConflictChoice.Local)
        )
        assertEquals(ConflictResolutionResult.NeedsReview, resolution)
        val updated = syncDao.getConflict(token.workspace.id, SyncEntityType.Job, job.id)!!
        assertEquals(
            "Newer server value",
            SyncPayloadMerger.value(updated.serverPayload, "company_name")
        )
        assertEquals("Local value", SyncPayloadMerger.value(updated.localPayload, "company_name"))
        assertTrue(pendingOutbox().isEmpty())
    }

    @Test
    fun serverDeleteVsLocalEdit_keepsDeletionAndOffersDiscardOrRestore(): Unit = runBlocking {
        val job = job("job-1")
        writer.saveJob(job, token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        server.deleteJobExternally(job.id)
        writer.saveJob(job.copy(companyName = "Local draft"), token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        val conflict = syncDao.getConflict(token.workspace.id, SyncEntityType.Job, job.id)
        assertNotNull(conflict)
        assertTrue(conflict!!.serverDeleted)
        assertNull(syncDao.findJob(token.workspace.id, job.id))
        assertNotNull(syncDao.getTombstone(token.workspace.id, SyncEntityType.Job, job.id))
        assertEquals("Local draft", SyncPayloadMerger.value(conflict.localPayload, "company_name"))
        assertTrue(pendingOutbox().isEmpty())

        val repository = statusRepository()
        assertEquals(
            ConflictResolutionResult.Discarded,
            repository.discardConflict(SyncEntityType.Job, job.id)
        )
        assertNull(syncDao.getConflict(token.workspace.id, SyncEntityType.Job, job.id))
        assertNull(server.currentJob(job.id))
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)
        assertNull(server.currentJob(job.id))
    }

    @Test
    fun restoreAsNew_createsASeparateJobWithoutResurrectingTheOriginal(): Unit = runBlocking {
        val job = job("job-1")
        writer.saveJob(job, token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        server.deleteJobExternally(job.id)
        writer.saveJob(job.copy(companyName = "Local draft"), token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        assertEquals(
            ConflictResolutionResult.RestoredAsNew,
            statusRepository().restoreAsNew(SyncEntityType.Job, job.id)
        )
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)

        val restored = database.jobsDao().getAll(token.workspace.id).first()
        assertEquals(1, restored.size)
        assertEquals("Local draft", restored.single().companyName)
        assertTrue(restored.single().id != job.id)
        assertNull(server.currentJob(job.id))
        assertNotNull(server.currentJob(restored.single().id))
    }

    @Test
    fun statusScreen_distinguishesPendingSyncedFailedReauthAndGuests(): Unit = runBlocking {
        val repo = statusRepository()

        workspaceManager.signOut()
        assertFalse(repo.observeStatus().first().visible)

        token = workspaceManager.openAccount(ACCOUNT_A)
        writer.saveJob(job("job-1"), token)
        val pending = withTimeout(5_000) {
            repo.observeStatus().first { it.overall == SyncOverallStatus.Pending }
        }
        assertEquals(1, pending.pendingCount)

        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)
        val synced = withTimeout(5_000) {
            repo.observeStatus().first { it.overall == SyncOverallStatus.Synced }
        }
        assertNotNull(synced.lastSuccessAt)

        var rejected = false
        server.pushInterceptor = { mutation, apply ->
            if (!rejected) {
                rejected = true
                throw SyncPermanentException("invalid_status")
            }
            apply()
        }
        writer.saveJob(job("job-2"), token)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)
        val failed = withTimeout(5_000) {
            repo.observeStatus().first { it.overall == SyncOverallStatus.Failed }
        }
        assertEquals(1, failed.failureCount)
        assertEquals("invalid_status", failed.failures.single().failureCode)

        sessions.session = null
        writer.saveJob(job("job-3"), token)
        val reauth = engine.syncActiveAccount()
        assertTrue(reauth is SyncRunResult.NeedsReauthentication)
        val reauthState = withTimeout(5_000) {
            repo.observeStatus().first {
                it.overall == SyncOverallStatus.NeedsReauthentication
            }
        }
        assertTrue(reauthState.reauthenticationRequired)
        assertEquals(1, reauthState.pendingCount)
    }

    @Test
    fun guestWritesNeverQueueAndAccountQueuesAreIsolated(): Unit = runBlocking {
        val guestToken = workspaceManager.signOut()
        writer.saveJob(job("guest-job"), guestToken)
        assertEquals(0, syncDao.getOutbox(Workspace.GUEST_ID, SyncOutboxStatus.Pending).size)

        val accountToken = workspaceManager.openAccount(ACCOUNT_A)
        writer.saveJob(job("a-job"), accountToken)
        assertEquals(
            listOf("a-job"),
            syncDao.getOutbox(accountToken.workspace.id, SyncOutboxStatus.Pending)
                .map { it.entityId }
        )

        workspaceManager.openAccount(ACCOUNT_B)
        val other = engine.syncActiveAccount()
        assertTrue(other is SyncRunResult.NeedsReauthentication)
        assertTrue(server.pushes.isEmpty())
        assertEquals(
            0,
            syncDao.getOutbox(Workspace.account(ACCOUNT_B).id, SyncOutboxStatus.Pending).size
        )
        assertEquals(
            1,
            syncDao.getOutbox(Workspace.account(ACCOUNT_A).id, SyncOutboxStatus.Pending).size
        )

        workspaceManager.openAccount(ACCOUNT_A)
        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)
        assertEquals(setOf("a-job"), server.jobIds())
        assertTrue(
            syncDao.getOutbox(Workspace.account(ACCOUNT_A).id, SyncOutboxStatus.Pending).isEmpty()
        )
        assertTrue(trigger.workspaces.contains(Workspace.account(ACCOUNT_A).id))
    }

    @Test
    fun pendingOutboxSurvivesEngineRecreationAndSyncsOnTheNextRun(): Unit = runBlocking {
        writer.saveJob(job("job-1"), token)
        assertEquals(1, pendingOutbox().size)

        val recreated = engine(database, workspaceManager, server, sessions, ids)
        assertTrue(recreated.syncActiveAccount() is SyncRunResult.Success)

        assertTrue(pendingOutbox().isEmpty())
        assertEquals(setOf("job-1"), server.jobIds())
    }

    @Test
    fun aStepCannotBeCreatedUnderALocallyDeletedParent(): Unit = runBlocking {
        val job = job("job-1")
        writer.saveJob(job, token)
        writer.deleteJobs(listOf(job.id), token)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                writer.createStep(step("step-1", job.id, day(2026, 1, 1)), token)
            }
        }
    }

    private suspend fun pendingOutbox() =
        syncDao.getOutbox(token.workspace.id, SyncOutboxStatus.Pending)

    private fun writer(
        db: MainDatabase,
        manager: WorkspaceManager,
        trigger: RecordingTrigger,
        ids: TestIds
    ) = RoomTrackerWriter(
        db,
        db.jobsDao(),
        db.stepsDao(),
        db.syncDao(),
        manager,
        trigger,
        SyncClock { 1_000L },
        ids,
        LocalBackupCollisionChecker(db.jobsDao(), db.stepsDao(), db.syncDao())
    )

    private fun engine(
        db: MainDatabase,
        manager: WorkspaceManager,
        remote: SyncRemote,
        sessions: TestSessionProvider,
        ids: TestIds
    ) = OfflineSyncEngine(
        db,
        db.jobsDao(),
        db.stepsDao(),
        db.syncDao(),
        manager,
        remote,
        sessions,
        SyncClock { 2_000L },
        ids
    )

    private fun statusRepository() = RoomSyncStatusRepository(
        database,
        syncDao,
        database.jobsDao(),
        database.stepsDao(),
        workspaceManager,
        engine,
        trigger,
        SyncClock { 3_000L },
        ids
    )

    private fun job(id: String) = JobEntity(
        id = id,
        companyName = "Acme",
        contactName = "Pat",
        description = "Backend role",
        status = JobStatus.OnGoing,
        location = JobLocation.Hybrid
    )

    private fun step(id: String, jobId: String, date: Calendar) = JobStepEntity(
        id = id,
        date = date,
        name = "Applied",
        status = StepStatus.Current,
        location = StepLocation.Remote,
        jobId = jobId
    )

    private fun day(year: Int, month: Int, day: Int): Calendar = Calendar.getInstance().apply {
        clear()
        set(year, month, day)
    }

    private class RecordingTrigger : SyncMutationTrigger {
        val workspaces = mutableListOf<String>()

        override fun onLocalMutation(workspaceId: String) {
            workspaces += workspaceId
        }
    }

    private class TestIds : SyncIdGenerator {
        private var next = 0

        override fun newId(): String {
            next += 1
            return "00000000-0000-4000-8000-${next.toString().padStart(12, '0')}"
        }
    }

    private class TestSessionProvider(var session: SyncSession?) : SyncSessionProvider {
        override suspend fun session(): SyncSession =
            session ?: throw SyncAuthExpiredException("Signed out")
    }

    private class FakeSyncServer(private val accountId: String) : SyncRemote {
        private data class StoredJob(
            val entity: JobEntity,
            val revision: Long,
            val deleted: Boolean
        )

        private data class StoredStep(
            val entity: JobStepEntity,
            val revision: Long,
            val deleted: Boolean
        )

        private val jobs = mutableMapOf<String, StoredJob>()
        private val steps = mutableMapOf<String, StoredStep>()
        private val processed = mutableMapOf<String, SyncPushResult>()
        private val feed = mutableListOf<SyncChange>()
        private var nextSeq = 0L

        val pushes = mutableListOf<SyncMutation>()
        val pullCalls = mutableListOf<Long>()
        var forcedPageSize: Int? = null
        var failNextPull: Exception? = null
        var pushInterceptor: ((SyncMutation, () -> SyncPushResult) -> SyncPushResult)? = null

        fun seedJob(job: JobEntity, revision: Long = 1L) {
            jobs[job.id] = StoredJob(job, revision, false)
            append(SyncEntityType.Job, job.id, revision, false, SyncPayloadCodec.encodeJob(job))
        }

        fun updateJobExternally(id: String, companyName: String) {
            val current = jobs[id] ?: error("missing job $id")
            val updated = current.entity.copy(companyName = companyName)
            val revision = current.revision + 1
            jobs[id] = current.copy(entity = updated, revision = revision)
            append(
                SyncEntityType.Job,
                id,
                revision,
                false,
                SyncPayloadCodec.encodeJob(updated)
            )
        }

        fun deleteJobExternally(id: String) {
            val current = jobs[id] ?: error("missing job $id")
            val revision = current.revision + 1
            jobs[id] = current.copy(revision = revision, deleted = true)
            append(SyncEntityType.Job, id, revision, true, null)
        }

        fun updateStepExternally(id: String, name: String) {
            val current = steps[id] ?: error("missing step $id")
            val updated = current.entity.copy(name = name)
            val revision = current.revision + 1
            steps[id] = current.copy(entity = updated, revision = revision)
            append(
                SyncEntityType.Step,
                id,
                revision,
                false,
                SyncPayloadCodec.encodeStep(updated)
            )
        }

        fun currentStep(id: String): JobStepEntity? = steps[id]?.takeUnless { it.deleted }?.entity

        fun jobIds(): Set<String> = jobs.values.filterNot { it.deleted }.map { it.entity.id }.toSet()

        fun stepIds(): Set<String> =
            steps.values.filterNot { it.deleted }.map { it.entity.id }.toSet()

        fun revisionOfJob(id: String): Long = jobs.getValue(id).revision

        fun currentJob(id: String): JobEntity? = jobs[id]?.takeUnless { it.deleted }?.entity

        fun stepDates(): List<String> =
            steps.values.filterNot { it.deleted }
                .map { SyncPayloadCodec.formatDate(it.entity.date!!) }
                .sorted()

        override suspend fun push(
            session: SyncSession,
            mutation: SyncMutation
        ): SyncPushResult {
            if (session.accountId != accountId) {
                throw SyncAuthExpiredException("wrong account")
            }
            pushes += mutation
            val action = { applyPush(mutation) }
            return pushInterceptor?.invoke(mutation, action) ?: action()
        }

        override suspend fun pull(
            session: SyncSession,
            sinceSeq: Long,
            limit: Int
        ): List<SyncChange> {
            if (session.accountId != accountId) {
                throw SyncAuthExpiredException("wrong account")
            }
            pullCalls += sinceSeq
            failNextPull?.let {
                failNextPull = null
                throw it
            }
            val pageSize = minOf(limit, forcedPageSize ?: limit)
            return feed.filter { it.seq > sinceSeq }.take(pageSize)
        }

        private fun applyPush(mutation: SyncMutation): SyncPushResult {
            processed[mutation.mutationId]?.let {
                return it.copy(replayed = true)
            }
            val result = when (mutation.entityType) {
                SyncEntityType.Job -> applyJob(mutation)
                SyncEntityType.Step -> applyStep(mutation)
            }
            processed[mutation.mutationId] = result
            return result
        }

        private fun applyJob(mutation: SyncMutation): SyncPushResult {
            return when (mutation.operation) {
            SyncOperation.Create -> {
                val existing = jobs[mutation.entityId]
                if (existing?.deleted == true) throw SyncPermanentException("record_deleted")
                if (existing != null) throw SyncRecordExistsException()
                val job = SyncPayloadCodec.decodeJob(mutation.payload, "server")
                    ?: throw SyncPermanentException("invalid_payload")
                jobs[job.id] = StoredJob(job, 1, false)
                val seq = append(
                    SyncEntityType.Job,
                    job.id,
                    1,
                    false,
                    SyncPayloadCodec.encodeJob(job)
                )
                SyncPushResult(1, seq, false)
            }

            SyncOperation.Update -> {
                val current = jobs[mutation.entityId]
                    ?: throw SyncPermanentException("record_not_found")
                if (current.deleted) throw SyncPermanentException("record_deleted")
                val base = mutation.baseRevision
                    ?: throw SyncPermanentException("missing_base_revision")
                if (base != current.revision) throw SyncConflictException(current.revision)
                val payload = SyncPayloadCodec.decodeJob(mutation.payload, "server")
                    ?: throw SyncPermanentException("invalid_payload")
                val revision = current.revision + 1
                jobs[payload.id] = StoredJob(
                    payload.copy(id = current.entity.id),
                    revision,
                    false
                )
                val seq = append(
                    SyncEntityType.Job,
                    payload.id,
                    revision,
                    false,
                    SyncPayloadCodec.encodeJob(payload)
                )
                SyncPushResult(revision, seq, false)
            }

            SyncOperation.Delete -> {
                val current = jobs[mutation.entityId]
                    ?: throw SyncPermanentException("record_not_found")
                if (current.deleted) return SyncPushResult(current.revision, null, true)
                val base = mutation.baseRevision
                    ?: throw SyncPermanentException("missing_base_revision")
                if (base != current.revision) throw SyncConflictException(current.revision)

                val deletedSteps = mutableListOf<SyncDeletedStep>()
                steps.values.filter {
                    !it.deleted && it.entity.jobId == current.entity.id
                }.toList().forEach { stored ->
                    val stepRevision = stored.revision + 1
                    steps[stored.entity.id] = stored.copy(
                        revision = stepRevision,
                        deleted = true
                    )
                    append(
                        SyncEntityType.Step,
                        stored.entity.id,
                        stepRevision,
                        true,
                        null
                    )
                    deletedSteps += SyncDeletedStep(stored.entity.id, stepRevision)
                }
                val revision = current.revision + 1
                jobs[current.entity.id] = current.copy(revision = revision, deleted = true)
                val seq = append(
                    SyncEntityType.Job,
                    current.entity.id,
                    revision,
                    true,
                    null
                )
                SyncPushResult(revision, seq, true, deletedSteps)
            }
        }
        }

        private fun applyStep(mutation: SyncMutation): SyncPushResult {
            return when (mutation.operation) {
                SyncOperation.Create -> {
                    val payload = SyncPayloadCodec.decodeStep(mutation.payload, "server")
                        ?: throw SyncPermanentException("invalid_step_date")
                    val parent = jobs[payload.jobId]
                        ?: throw SyncPermanentException("parent_not_found")
                    if (parent.deleted) throw SyncPermanentException("parent_deleted")
                    val existing = steps[payload.id]
                    if (existing?.deleted == true) {
                        throw SyncPermanentException("record_deleted")
                    }
                    if (existing != null) throw SyncRecordExistsException()
                    steps[payload.id] = StoredStep(payload, 1, false)
                    val seq = append(
                        SyncEntityType.Step,
                        payload.id,
                        1,
                        false,
                        SyncPayloadCodec.encodeStep(payload)
                    )
                    SyncPushResult(1, seq, false)
                }

                SyncOperation.Update -> {
                    val current = steps[mutation.entityId]
                        ?: throw SyncPermanentException("record_not_found")
                    val parent = jobs[current.entity.jobId]
                    if (parent?.deleted == true) throw SyncPermanentException("parent_deleted")
                    if (current.deleted) throw SyncPermanentException("record_deleted")
                    val base = mutation.baseRevision
                        ?: throw SyncPermanentException("missing_base_revision")
                    if (base != current.revision) throw SyncConflictException(current.revision)
                    val payload = SyncPayloadCodec.decodeStep(mutation.payload, "server")
                        ?: throw SyncPermanentException("invalid_step_date")
                    val revision = current.revision + 1
                    steps[payload.id] = StoredStep(payload, revision, false)
                    val seq = append(
                        SyncEntityType.Step,
                        payload.id,
                        revision,
                        false,
                        SyncPayloadCodec.encodeStep(payload)
                    )
                    SyncPushResult(revision, seq, false)
                }

                SyncOperation.Delete -> {
                    val current = steps[mutation.entityId]
                        ?: throw SyncPermanentException("record_not_found")
                    if (current.deleted) return SyncPushResult(current.revision, null, true)
                    val base = mutation.baseRevision
                        ?: throw SyncPermanentException("missing_base_revision")
                    if (base != current.revision) throw SyncConflictException(current.revision)
                    val revision = current.revision + 1
                    steps[current.entity.id] = current.copy(revision = revision, deleted = true)
                    val seq = append(
                        SyncEntityType.Step,
                        current.entity.id,
                        revision,
                        true,
                        null
                    )
                    SyncPushResult(revision, seq, true)
                }
            }
        }

        private fun append(
            entityType: SyncEntityType,
            id: String,
            revision: Long,
            deleted: Boolean,
            payload: String?
        ): Long {
            nextSeq += 1
            feed += SyncChange(
                seq = nextSeq,
                entityType = entityType,
                recordId = id,
                revision = revision,
                deleted = deleted,
                payload = payload
            )
            return nextSeq
        }
    }

    private companion object {
        const val ACCOUNT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        const val ACCOUNT_B = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
    }
}
