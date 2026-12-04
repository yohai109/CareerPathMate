package com.yohai.careerpathmate.backup

import androidx.room.Room
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobLocation
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOperation
import com.yohai.careerpathmate.local.model.SyncOutboxEntity
import com.yohai.careerpathmate.local.model.SyncOutboxStatus
import com.yohai.careerpathmate.local.model.SyncRecordEntity
import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.sync.RoomTrackerWriter
import com.yohai.careerpathmate.sync.SyncClock
import com.yohai.careerpathmate.sync.SyncIdGenerator
import com.yohai.careerpathmate.sync.SyncMutationTrigger
import java.util.Calendar
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
class LocalBackupRepositoryTest {

    private lateinit var database: MainDatabase
    private lateinit var workspaceManager: WorkspaceManager
    private lateinit var repository: LocalBackupRepository
    private val extraDatabases = mutableListOf<MainDatabase>()

    @Before
    fun setUp() {
        database = newDatabase()
        workspaceManager = WorkspaceManager()
        repository = repository(database, workspaceManager)
    }

    @After
    fun tearDown() {
        database.close()
        extraDatabases.forEach { it.close() }
    }

    @Test
    fun exportIncludesOnlyTheActiveWorkspaceAndNoSyncInternals() = runBlocking {
        val account = workspaceManager.openAccount("user-1").workspace
        val guestJob = job("guest-job", "Guest Co")
        val accountJob = job("account-job", "Account Co")
        val accountStep = step("account-step", accountJob.id)
        database.jobsDao().upsert(guestJob)
        database.jobsDao().upsert(accountJob.copy(workspaceId = account.id))
        database.stepsDao().upsert(accountStep.copy(workspaceId = account.id))
        database.syncDao().upsertOutbox(
            SyncOutboxEntity(
                mutationId = "mutation-1",
                workspaceId = account.id,
                entityType = SyncEntityType.Job,
                entityId = accountJob.id,
                parentId = null,
                operation = SyncOperation.Create,
                payload = "{}",
                baseRevision = null,
                createdAt = 1L
            )
        )
        database.syncDao().upsertRecord(
            SyncRecordEntity(
                workspaceId = account.id,
                entityType = SyncEntityType.Job,
                entityId = accountJob.id,
                serverRevision = 3,
                deleted = false,
                payload = "{}",
                updatedAt = 1L
            )
        )

        val export = repository.export()

        assertEquals(1, export.jobCount)
        assertEquals(1, export.stepCount)
        val document = (LocalBackupCodec.decode(export.json)
            as LocalBackupCodec.ParseResult.Success).document
        assertEquals(listOf("account-job"), document.jobs.map { it.id })
        assertEquals(listOf("account-step"), document.steps.map { it.id })
        assertFalse(export.json.contains("guest-job"))
        assertFalse(export.json.contains("mutation-1"))
        assertFalse(export.json.contains(account.id))
        assertFalse(export.json.contains("sync_records"))
        assertFalse(export.json.contains("accessToken"))
    }

    @Test
    fun roundTripIntoFreshDatabasePreservesIdsAndParentLinks() = runBlocking {
        val job = job("job-1", "Acme")
        val step = step("step-1", job.id)
        database.jobsDao().upsert(job)
        database.stepsDao().upsert(step)

        val export = repository.export()
        val document = (LocalBackupCodec.decode(export.json)
            as LocalBackupCodec.ParseResult.Success).document

        val freshDatabase = newDatabase()
        extraDatabases += freshDatabase
        val freshManager = WorkspaceManager()
        val freshRepository = repository(freshDatabase, freshManager)

        val result = freshRepository.restore(document)

        assertTrue(result is LocalBackupRestoreResult.Success)
        val restoredJob = freshDatabase.jobsDao().getAll(Workspace.GUEST_ID).first().single()
        assertEquals("job-1", restoredJob.id)
        assertEquals("Acme", restoredJob.companyName)
        val restoredStep = freshDatabase.stepsDao()
            .getStepsForJobId(Workspace.GUEST_ID, "job-1")
            .first()
            .single()
        assertEquals("step-1", restoredStep.id)
        assertEquals("job-1", restoredStep.jobId)
        assertEquals(2026, restoredStep.date?.get(Calendar.YEAR))
        assertEquals(Calendar.JANUARY, restoredStep.date?.get(Calendar.MONTH))
        assertEquals(2, restoredStep.date?.get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun duplicateUuidInActiveWorkspaceRejectsRestoreWithoutOverwriting() = runBlocking {
        database.jobsDao().upsert(job("job-1", "Existing Co"))
        val backup = LocalBackupDocument(
            jobs = listOf(backupJob("job-1", "Replacement Co")),
            steps = emptyList()
        )

        val preview = repository.preview(backup)
        val result = repository.restore(backup)

        assertEquals(1, preview.conflictingJobs)
        assertTrue(result is LocalBackupRestoreResult.Collisions)
        assertEquals(
            "Existing Co",
            database.jobsDao().getAll(Workspace.GUEST_ID).first().single().companyName
        )
        assertEquals(0, database.syncDao().getSteps(Workspace.GUEST_ID).size)
    }

    @Test
    fun collisionInAnotherWorkspaceIsRejectedAndThatWorkspaceIsUntouched() = runBlocking {
        val account = workspaceManager.openAccount("user-1").workspace
        database.jobsDao().upsert(
            job("shared-job", "Account Co").copy(workspaceId = account.id)
        )
        workspaceManager.switchTo(Workspace.Guest)
        val backup = LocalBackupDocument(
            jobs = listOf(backupJob("shared-job", "Guest Co")),
            steps = emptyList()
        )

        val preview = repository.preview(backup)
        val result = repository.restore(backup)

        assertEquals(1, preview.conflictingJobs)
        assertTrue(result is LocalBackupRestoreResult.Collisions)
        assertEquals(
            "Account Co",
            database.jobsDao().getAll(account.id).first().single().companyName
        )
        assertEquals(0, database.jobsDao().getAll(Workspace.GUEST_ID).first().size)
    }

    @Test
    fun accountRestoreWritesOnlyTheActiveWorkspaceAndQueuesCreates() = runBlocking {
        val account = workspaceManager.openAccount("user-1").workspace
        val otherAccount = Workspace.account("user-2")
        database.jobsDao().upsert(job("other-job", "Other Co").copy(workspaceId = otherAccount.id))
        val backup = LocalBackupDocument(
            jobs = listOf(backupJob("restored-job", "Restored Co")),
            steps = listOf(backupStep("restored-step", "restored-job"))
        )

        val result = repository.restore(backup)

        assertTrue(result is LocalBackupRestoreResult.Success)
        assertEquals(
            "Restored Co",
            database.jobsDao().getAll(account.id).first().single().companyName
        )
        assertEquals(
            listOf("restored-step"),
            database.stepsDao().getStepsForJobId(account.id, "restored-job")
                .first()
                .map { it.id }
        )
        assertEquals(0, database.jobsDao().getAll(Workspace.GUEST_ID).first().size)
        assertEquals(1, database.jobsDao().getAll(otherAccount.id).first().size)
        val outbox = database.syncDao().getOutbox(account.id, SyncOutboxStatus.Pending)
        assertEquals(setOf("restored-job", "restored-step"), outbox.map { it.entityId }.toSet())
        assertTrue(outbox.all { it.operation == SyncOperation.Create })
    }

    @Test
    fun failureDuringRestoreRollsBackEveryPartialWrite() = runBlocking {
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_backup_insert
            BEFORE INSERT ON jobs
            WHEN NEW.companyName = 'Fail Co'
            BEGIN
                SELECT RAISE(ABORT, 'forced backup failure');
            END
            """.trimIndent()
        )
        val backup = LocalBackupDocument(
            jobs = listOf(
                backupJob("good-job", "Good Co"),
                backupJob("fail-job", "Fail Co")
            ),
            steps = listOf(
                backupStep("good-step", "good-job"),
                backupStep("fail-step", "fail-job")
            )
        )

        val result = repository.restore(backup)

        assertTrue(result is LocalBackupRestoreResult.Failed)
        assertEquals(0, database.jobsDao().getAll(Workspace.GUEST_ID).first().size)
        assertEquals(0, database.syncDao().getSteps(Workspace.GUEST_ID).size)
        assertTrue(database.syncDao().getOutbox(Workspace.GUEST_ID, SyncOutboxStatus.Pending).isEmpty())
    }

    @Test
    fun restoreDoesNotLeaveOutboxRowsWhenTheTransactionFails() = runBlocking {
        val account = workspaceManager.openAccount("user-1").workspace
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_backup_step
            BEFORE INSERT ON JobSteps
            WHEN NEW.name = 'Fail step'
            BEGIN
                SELECT RAISE(ABORT, 'forced step failure');
            END
            """.trimIndent()
        )
        val backup = LocalBackupDocument(
            jobs = listOf(backupJob("good-job", "Good Co")),
            steps = listOf(
                backupStep("good-step", "good-job"),
                backupStep("fail-step", "good-job").copy(name = "Fail step")
            )
        )

        val result = repository.restore(backup)

        assertTrue(result is LocalBackupRestoreResult.Failed)
        assertEquals(0, database.jobsDao().getAll(account.id).first().size)
        assertEquals(0, database.syncDao().getSteps(account.id).size)
        assertTrue(database.syncDao().getOutbox(account.id, SyncOutboxStatus.Pending).isEmpty())
    }

    @Test
    fun syncMetadataCollisionAlsoBlocksRestore() = runBlocking {
        database.syncDao().upsertTombstone(
            com.yohai.careerpathmate.local.model.SyncTombstoneEntity(
                workspaceId = Workspace.GUEST_ID,
                entityType = SyncEntityType.Job,
                entityId = "deleted-job",
                revision = 2,
                deletedAt = 1L
            )
        )
        val backup = LocalBackupDocument(
            jobs = listOf(backupJob("deleted-job", "Deleted Co")),
            steps = emptyList()
        )

        val result = repository.restore(backup)

        assertTrue(result is LocalBackupRestoreResult.Collisions)
        assertEquals(0, database.jobsDao().getAll(Workspace.GUEST_ID).first().size)
    }

    @Test
    fun summaryUsesOnlyTheActiveWorkspace() = runBlocking {
        database.jobsDao().upsert(job("guest-job", "Guest Co"))
        val account = workspaceManager.openAccount("user-1").workspace

        val accountSummary = repository.summary()
        assertEquals(0, accountSummary.jobCount)
        assertFalse(accountSummary.workspaceIsGuest)

        workspaceManager.switchTo(Workspace.Guest)
        val guestSummary = repository.summary()
        assertEquals(1, guestSummary.jobCount)
        assertTrue(guestSummary.workspaceIsGuest)
        assertEquals(0, database.jobsDao().getAll(account.id).first().size)
    }

    private fun repository(
        db: MainDatabase,
        manager: WorkspaceManager
    ): LocalBackupRepository {
        val jobsDao = db.jobsDao()
        val stepsDao = db.stepsDao()
        val syncDao = db.syncDao()
        val collisionChecker = LocalBackupCollisionChecker(jobsDao, stepsDao, syncDao)
        val writer = RoomTrackerWriter(
            db,
            jobsDao,
            stepsDao,
            syncDao,
            manager,
            SyncMutationTrigger { },
            SyncClock { 1_000L },
            SyncIdGenerator { "generated-id" },
            collisionChecker
        )
        return LocalBackupRepository(
            database = db,
            syncDao = syncDao,
            workspaceManager = manager,
            writer = writer,
            collisionChecker = collisionChecker,
            clock = SyncClock { 1_700_000_000_000L }
        )
    }

    private fun newDatabase(): MainDatabase = Room.inMemoryDatabaseBuilder(
        RuntimeEnvironment.getApplication(),
        MainDatabase::class.java
    ).allowMainThreadQueries().build()

    private fun job(id: String, company: String) = JobEntity(
        id = id,
        companyName = company,
        contactName = "Pat",
        description = "Role",
        status = JobStatus.OnGoing,
        location = JobLocation.Hybrid
    )

    private fun step(id: String, jobId: String) = JobStepEntity(
        id = id,
        date = Calendar.getInstance().apply {
            set(2026, Calendar.JANUARY, 2, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        },
        name = "Applied",
        status = StepStatus.Current,
        location = StepLocation.Remote,
        jobId = jobId
    )

    private fun backupJob(id: String, company: String) = LocalBackupJob(
        id = id,
        companyName = company,
        contactName = "Pat",
        description = "Role",
        status = JobStatus.OnGoing,
        location = JobLocation.Hybrid
    )

    private fun backupStep(id: String, jobId: String) = LocalBackupStep(
        id = id,
        jobId = jobId,
        date = null,
        name = "Applied",
        status = StepStatus.Current,
        location = StepLocation.Remote
    )
}
