package com.yohai.careerpathmate.guestimport

import androidx.room.Room
import androidx.room.withTransaction
import com.yohai.careerpathmate.backup.LocalBackupCollisionChecker
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.dao.GuestImportDao
import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.dao.SyncDao
import com.yohai.careerpathmate.local.model.GuestImportItemStatus
import com.yohai.careerpathmate.local.model.GuestImportStatus
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobLocation
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.local.model.SyncCursorEntity
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOperation
import com.yohai.careerpathmate.local.model.SyncOutboxStatus
import com.yohai.careerpathmate.local.model.SyncRecordEntity
import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.local.workspace.WorkspaceToken
import com.yohai.careerpathmate.sync.OfflineSyncEngine
import com.yohai.careerpathmate.sync.OfflineSyncScheduler
import com.yohai.careerpathmate.sync.RoomTrackerWriter
import com.yohai.careerpathmate.sync.SyncChange
import com.yohai.careerpathmate.sync.SyncClock
import com.yohai.careerpathmate.sync.SyncMutation
import com.yohai.careerpathmate.sync.SyncPushResult
import com.yohai.careerpathmate.sync.SyncRemote
import com.yohai.careerpathmate.sync.SyncRunResult
import com.yohai.careerpathmate.sync.SyncSession
import com.yohai.careerpathmate.sync.SyncSessionProvider
import com.yohai.careerpathmate.sync.SyncIdGenerator
import com.yohai.careerpathmate.sync.SyncMutationTrigger
import com.yohai.careerpathmate.sync.SyncPermanentException
import com.yohai.careerpathmate.sync.SyncPayloadCodec
import com.yohai.careerpathmate.sync.SyncRecordExistsException
import com.yohai.careerpathmate.sync.SyncTransientException
import com.yohai.careerpathmate.sync.TrackerWriter
import java.util.Calendar
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GuestImportRepositoryTest {

    private lateinit var database: MainDatabase
    private lateinit var jobsDao: JobsDao
    private lateinit var stepsDao: StepsDao
    private lateinit var syncDao: SyncDao
    private lateinit var importDao: GuestImportDao
    private lateinit var workspaceManager: WorkspaceManager
    private lateinit var token: WorkspaceToken
    private lateinit var ids: TestIds
    private lateinit var scheduler: RecordingScheduler
    private lateinit var writer: ToggleWriter
    private lateinit var repository: GuestImportRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            MainDatabase::class.java
        ).allowMainThreadQueries().build()
        jobsDao = database.jobsDao()
        stepsDao = database.stepsDao()
        syncDao = database.syncDao()
        importDao = database.guestImportDao()
        workspaceManager = WorkspaceManager()
        token = workspaceManager.openAccount(ACCOUNT)
        ids = TestIds()
        scheduler = RecordingScheduler()
        writer = ToggleWriter(
            RoomTrackerWriter(
                database,
                jobsDao,
                stepsDao,
                syncDao,
                workspaceManager,
                SyncMutationTrigger { },
                SyncClock { 1_000L },
                ids,
                LocalBackupCollisionChecker(jobsDao, stepsDao, syncDao)
            )
        )
        repository = GuestImportRepository(
            database = database,
            importDao = importDao,
            jobsDao = jobsDao,
            syncDao = syncDao,
            workspaceManager = workspaceManager,
            writer = writer,
            scheduler = scheduler,
            clock = SyncClock { 2_000L },
            ids = ids
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun emptyGuestWorkspace_doesNotCreateASessionOrQueueAnything() = runBlocking {
        val overview = repository.loadOverview()

        assertEquals(0, overview.guestJobCount)
        assertEquals(0, overview.guestStepCount)
        assertNull(overview.session)
        assertEquals(GuestImportStartResult.NoGuestData, repository.startImport())
        assertNull(importDao.getLatestSession(token.workspace.id))
        assertTrue(pendingOutbox().isEmpty())
    }

    @Test
    fun declinedImport_leavesGuestRowsAndOutboxUntouched() = runBlocking {
        val guestJob = job("guest-job", "Guest Co")
        val guestStep = step("guest-step", guestJob.id)
        storeGuest(guestJob, guestStep)

        // The consent screen only reads: loading counts repeatedly must not snapshot/upload.
        repository.loadOverview()
        repository.loadOverview()

        assertNull(importDao.getLatestSession(token.workspace.id))
        assertTrue(pendingOutbox().isEmpty())
        assertEquals(listOf(guestJob), jobsDao.getAll(Workspace.GUEST_ID).first())
        assertEquals(
            listOf(guestStep),
            stepsDao.getStepsForJobId(Workspace.GUEST_ID, guestJob.id).first()
        )
    }

    @Test
    fun collidingGuestIds_getNewStableIdsAndNeverOverwriteAccountRows() = runBlocking {
        syncDao.upsertCursor(
            SyncCursorEntity(
                workspaceId = token.workspace.id,
                cursor = 10,
                bootstrapCompleted = true,
                updatedAt = 1L
            )
        )
        val accountJob = job("account-job", "Account Co")
        val accountStep = step("account-step", accountJob.id)
        jobsDao.upsert(accountJob.copy(workspaceId = token.workspace.id))
        stepsDao.upsert(accountStep.copy(workspaceId = token.workspace.id))
        // A pulled cloud row with the same UUID is represented by sync metadata even when
        // it has not been materialized as a local row. Import must still avoid that id.
        syncDao.upsertRecord(
            SyncRecordEntity(
                workspaceId = token.workspace.id,
                entityType = SyncEntityType.Job,
                entityId = "shared-job",
                serverRevision = 7,
                deleted = false,
                payload = SyncPayloadCodec.encodeJob(
                    job("shared-job", "Cloud Co").copy(workspaceId = token.workspace.id)
                ),
                updatedAt = 1L
            )
        )
        syncDao.upsertRecord(
            SyncRecordEntity(
                workspaceId = token.workspace.id,
                entityType = SyncEntityType.Step,
                entityId = "shared-step",
                serverRevision = 7,
                deleted = false,
                payload = "{}",
                updatedAt = 1L
            )
        )

        val guestJob = job("shared-job", "Guest Co")
        val guestStep = step("shared-step", guestJob.id)
        storeGuest(guestJob, guestStep)

        assertTrue(repository.startImport() is GuestImportStartResult.Started)
        val run = repository.resumePendingImport()
        assertEquals(GuestImportStatus.InProgress, run.status)

        val session = requireNotNull(importDao.getLatestSession(token.workspace.id))
        val items = importDao.getItems(session.id)
        val importedJob = items.single {
            it.entityType == SyncEntityType.Job && it.sourceId == guestJob.id
        }
        val importedStep = items.single {
            it.entityType == SyncEntityType.Step && it.sourceId == guestStep.id
        }

        assertNotEquals(guestJob.id, importedJob.targetId)
        assertNotEquals(guestStep.id, importedStep.targetId)
        assertEquals(importedJob.targetId, importedStep.parentTargetId)

        val accountJobs = jobsDao.getAll(token.workspace.id).first()
        assertEquals(2, accountJobs.size)
        assertEquals("Account Co", accountJobs.single { it.id == "account-job" }.companyName)
        assertEquals(
            "Guest Co",
            accountJobs.single { it.id == importedJob.targetId }.companyName
        )
        assertEquals(
            listOf(importedStep.targetId),
            stepsDao.getStepsForJobId(token.workspace.id, importedJob.targetId)
                .first()
                .map { it.id }
        )

        val queued = pendingOutbox()
        assertEquals(
            setOf(importedJob.targetId, importedStep.targetId),
            queued.map { it.entityId }.toSet()
        )
        assertTrue(queued.all { it.operation == SyncOperation.Create })

        // The guest source is still exactly as it was.
        assertEquals("Guest Co", jobsDao.getById(Workspace.GUEST_ID, guestJob.id).first().companyName)
        assertEquals(
            listOf(guestStep.id),
            stepsDao.getStepsForJobId(Workspace.GUEST_ID, guestJob.id).first().map { it.id }
        )
    }

    @Test
    fun nonCollidingIdsMayBeReusedAfterACompleteBootstrap() = runBlocking {
        syncDao.upsertCursor(
            SyncCursorEntity(
                workspaceId = token.workspace.id,
                cursor = 1,
                bootstrapCompleted = true,
                updatedAt = 1L
            )
        )
        val guestJob = job("guest-only", "Guest Co")
        storeGuest(guestJob)

        assertTrue(repository.startImport() is GuestImportStartResult.Started)
        repository.resumePendingImport()

        val session = requireNotNull(importDao.getLatestSession(token.workspace.id))
        val item = importDao.getItems(session.id).single {
            it.entityType == SyncEntityType.Job
        }
        assertEquals("guest-only", item.targetId)
        assertNotNull(syncDao.findJob(token.workspace.id, "guest-only"))
    }

    @Test
    fun partialFailure_keepsSuccessfulGroupAndRetriesOnlyTheFailedOne() = runBlocking {
        val goodJob = job("good-job", "Good Co")
        val goodStep = step("good-step", goodJob.id)
        val badJob = job("bad-job", "Fail Co")
        val badStep = step("bad-step", badJob.id)
        storeGuest(goodJob, goodStep, badJob, badStep)
        writer.failCompany = "Fail Co"

        assertTrue(repository.startImport() is GuestImportStartResult.Started)
        val failed = repository.resumePendingImport()
        assertEquals(GuestImportStatus.Failed, failed.status)

        val session = requireNotNull(importDao.getLatestSession(token.workspace.id))
        val items = importDao.getItems(session.id)
        assertEquals(
            GuestImportItemStatus.Enqueued,
            items.single { it.sourceId == "good-job" }.status
        )
        assertEquals(
            GuestImportItemStatus.Failed,
            items.single { it.sourceId == "bad-job" }.status
        )
        assertNotNull(syncDao.findJob(token.workspace.id, items.single {
            it.sourceId == "good-job"
        }.targetId))
        assertNull(syncDao.findJob(token.workspace.id, items.single {
            it.sourceId == "bad-job"
        }.targetId))
        assertEquals(2, pendingOutbox().size)

        writer.failCompany = null
        val retried = repository.retryImport()
        assertEquals(GuestImportStatus.InProgress, retried.status)

        val retriedItems = importDao.getItems(session.id)
        assertTrue(retriedItems.none { it.status == GuestImportItemStatus.Failed })
        assertNotNull(syncDao.findJob(token.workspace.id, retriedItems.single {
            it.sourceId == "bad-job"
        }.targetId))
        // The first group was not copied twice.
        assertEquals(1, retriedItems.count { it.sourceId == "good-job" })
        assertEquals(4, pendingOutbox().size)
    }

    @Test
    fun processDeathAfterGroupCopy_resumesWithoutDuplicates() = runBlocking {
        val guestJob = job("guest-job", "Guest Co")
        val guestStep = step("guest-step", guestJob.id)
        storeGuest(guestJob, guestStep)

        assertTrue(repository.startImport() is GuestImportStartResult.Started)
        repository.resumePendingImport()
        val session = requireNotNull(importDao.getLatestSession(token.workspace.id))
        val before = importDao.getItems(session.id)
        val beforeOutbox = pendingOutbox()
        assertEquals(2, beforeOutbox.size)

        // Simulate process death after the group transaction committed but before the
        // progress row was updated.
        importDao.upsertItems(
            before.map { it.copy(status = GuestImportItemStatus.Pending) }
        )

        repository.resumePendingImport()

        val after = importDao.getItems(session.id)
        assertEquals(before.map { it.targetId }, after.map { it.targetId })
        assertTrue(after.all { it.status == GuestImportItemStatus.Enqueued })
        assertEquals(2, pendingOutbox().size)
        assertEquals(
            beforeOutbox.map { it.mutationId }.toSet(),
            pendingOutbox().map { it.mutationId }.toSet()
        )
        assertEquals(1, jobsDao.getAll(token.workspace.id).first().size)
        assertEquals(
            1,
            stepsDao.getStepsForJobId(
                token.workspace.id,
                after.single { it.entityType == SyncEntityType.Job }.targetId
            ).first().size
        )
    }

    @Test
    fun completedImportIsReportedOnlyAfterServerAcknowledgement() = runBlocking {
        val guestJob = job("guest-job", "Guest Co")
        val guestStep = step("guest-step", guestJob.id)
        storeGuest(guestJob, guestStep)

        assertTrue(repository.startImport() is GuestImportStartResult.Started)
        repository.resumePendingImport()
        val session = requireNotNull(importDao.getLatestSession(token.workspace.id))
        val items = importDao.getItems(session.id)

        // A queued mutation is not completion.
        assertEquals(GuestImportStatus.InProgress, repository.loadOverview().session?.status)

        database.withTransaction {
            items.forEach { item ->
                syncDao.upsertRecord(
                    SyncRecordEntity(
                        workspaceId = token.workspace.id,
                        entityType = item.entityType,
                        entityId = item.targetId,
                        serverRevision = 1,
                        deleted = false,
                        payload = item.payload,
                        updatedAt = 3L
                    )
                )
                syncDao.deleteOutboxForEntity(
                    token.workspace.id,
                    item.entityType,
                    item.targetId
                )
            }
        }

        val completed = requireNotNull(repository.loadOverview().session)
        assertEquals(GuestImportStatus.Completed, completed.status)
        assertEquals(1, completed.syncedJobs)
        assertEquals(1, completed.syncedSteps)
        assertEquals(GuestImportStartResult.AlreadyCompleted, repository.startImport())
    }

    @Test
    fun guestDataStaysGuestAfterImportAndLaterEditsNeverQueue() = runBlocking {
        val guestJob = job("guest-job", "Guest Co")
        val guestStep = step("guest-step", guestJob.id)
        storeGuest(guestJob, guestStep)
        assertTrue(repository.startImport() is GuestImportStartResult.Started)
        repository.resumePendingImport()

        val session = requireNotNull(importDao.getLatestSession(token.workspace.id))
        val importedJobId = importDao.getItems(session.id).single {
            it.entityType == SyncEntityType.Job
        }.targetId
        val outboxBefore = pendingOutbox().size

        val editedGuest = guestJob.copy(companyName = "Edited Guest Co")
        jobsDao.upsert(editedGuest)

        assertEquals(
            "Edited Guest Co",
            jobsDao.getById(Workspace.GUEST_ID, guestJob.id).first().companyName
        )
        assertEquals(
            "Guest Co",
            jobsDao.getById(token.workspace.id, importedJobId).first().companyName
        )
        assertEquals(outboxBefore, pendingOutbox().size)
        assertTrue(syncDao.getOutbox(Workspace.GUEST_ID, SyncOutboxStatus.Pending).isEmpty())

        workspaceManager.signOut()
        assertEquals(
            "Edited Guest Co",
            jobsDao.getById(Workspace.GUEST_ID, guestJob.id).first().companyName
        )
        // Account rows are not converted to guest rows by sign-out.
        assertNull(syncDao.findJob(Workspace.GUEST_ID, importedJobId))
        assertEquals(
            1,
            jobsDao.getAll(Workspace.account(ACCOUNT).id).first()
                .count { it.id == importedJobId }
        )
        assertFalse(jobsDao.getAll(Workspace.GUEST_ID).first().any { it.id == importedJobId })
    }

    @Test
    fun lostUploadResponseIsRetriedWithTheSameImportMutationIds() = runBlocking {
        val guestJob = job("guest-job", "Guest Co")
        val guestStep = step("guest-step", guestJob.id)
        storeGuest(guestJob, guestStep)
        assertTrue(repository.startImport() is GuestImportStartResult.Started)
        repository.resumePendingImport()

        val remote = FakeRemote()
        val engine = OfflineSyncEngine(
            database,
            jobsDao,
            stepsDao,
            syncDao,
            workspaceManager,
            remote,
            object : SyncSessionProvider {
                override suspend fun session(): SyncSession =
                    SyncSession(ACCOUNT, "token")
            },
            SyncClock { 3_000L },
            ids
        )
        remote.loseNextResponse = true

        assertTrue(engine.syncActiveAccount() is SyncRunResult.RetryableFailure)
        assertEquals(2, pendingOutbox().size)

        assertTrue(engine.syncActiveAccount() is SyncRunResult.Success)
        assertTrue(pendingOutbox().isEmpty())
        assertEquals(1, remote.recordCount(SyncEntityType.Job))
        assertEquals(1, remote.recordCount(SyncEntityType.Step))
        assertEquals(2, remote.pushes.map { it.mutationId }.distinct().size)
        assertEquals(
            GuestImportStatus.Completed,
            repository.loadOverview().session?.status
        )
    }

    @Test
    fun resumingWithoutAConfirmedSessionDoesNothing() = runBlocking {
        storeGuest(job("guest-job", "Guest Co"))

        workspaceManager.signOut()
        assertEquals(
            GuestImportStartResult.NotSignedIn,
            repository.startImport()
        )
        assertNull(importDao.getLatestSession(Workspace.account(ACCOUNT).id))
        assertTrue(pendingOutbox().isEmpty())
    }

    private suspend fun storeGuest(vararg entities: Any) {
        entities.forEach { entity ->
            when (entity) {
                is JobEntity -> {
                    jobsDao.upsert(entity.copy(workspaceId = Workspace.GUEST_ID))
                }

                is JobStepEntity -> {
                    stepsDao.upsert(entity.copy(workspaceId = Workspace.GUEST_ID))
                }
            }
        }
    }

    private suspend fun pendingOutbox() =
        syncDao.getOutbox(token.workspace.id, SyncOutboxStatus.Pending)

    private fun job(id: String, company: String) = JobEntity(
        id = id,
        companyName = company,
        contactName = "Pat",
        description = "Backend role",
        status = JobStatus.OnGoing,
        location = JobLocation.Hybrid,
        workspaceId = Workspace.GUEST_ID
    )

    private fun step(id: String, jobId: String) = JobStepEntity(
        id = id,
        date = Calendar.getInstance().apply {
            clear()
            set(2026, Calendar.MARCH, 1)
        },
        name = "Applied",
        status = StepStatus.Current,
        location = StepLocation.Remote,
        jobId = jobId,
        workspaceId = Workspace.GUEST_ID
    )

    private class TestIds : SyncIdGenerator {
        private var next = 0

        override fun newId(): String {
            next += 1
            return "generated-$next"
        }
    }

    private class RecordingScheduler : OfflineSyncScheduler {
        val triggered = mutableListOf<String>()

        override fun trigger(workspaceId: String) {
            triggered += workspaceId
        }

        override fun cancel(workspaceId: String) = Unit
    }

    private class FakeRemote : SyncRemote {
        private val records = mutableMapOf<Pair<SyncEntityType, String>, Long>()
        private val processed = mutableMapOf<String, SyncPushResult>()
        val pushes = mutableListOf<SyncMutation>()
        var loseNextResponse = false

        fun recordCount(type: SyncEntityType): Int = records.keys.count { it.first == type }

        override suspend fun push(
            session: SyncSession,
            mutation: SyncMutation
        ): SyncPushResult {
            pushes += mutation
            val replayed = processed[mutation.mutationId]
            if (replayed != null) return replayed.copy(replayed = true)

            if (mutation.operation != SyncOperation.Create) {
                throw SyncPermanentException("unsupported_in_test")
            }
            val key = mutation.entityType to mutation.entityId
            if (records.containsKey(key)) throw SyncRecordExistsException()
            records[key] = 1L
            val result = SyncPushResult(revision = 1L, changeSeq = null, deleted = false)
            processed[mutation.mutationId] = result

            if (loseNextResponse) {
                loseNextResponse = false
                throw SyncTransientException("response lost")
            }
            return result
        }

        override suspend fun pull(
            session: SyncSession,
            sinceSeq: Long,
            limit: Int
        ): List<SyncChange> = emptyList()
    }

    private class ToggleWriter(
        private val delegate: TrackerWriter
    ) : TrackerWriter by delegate {
        var failCompany: String? = null

        override suspend fun importJobGroup(
            job: JobEntity,
            steps: List<JobStepEntity>,
            token: WorkspaceToken
        ) {
            if (job.companyName == failCompany) {
                throw IllegalStateException("partial_failure")
            }
            delegate.importJobGroup(job, steps, token)
        }
    }

    private companion object {
        const val ACCOUNT = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
    }
}
