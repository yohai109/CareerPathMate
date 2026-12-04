package com.yohai.careerpathmate.local.dao

import android.content.Context
import androidx.room.Room
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.local.workspace.Workspace
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WorkspaceDaoIsolationTest {

    private lateinit var database: MainDatabase
    private lateinit var jobsDao: JobsDao
    private lateinit var stepsDao: StepsDao

    private val guest = Workspace.GUEST_ID
    private val accountA = Workspace.account("account-a").id
    private val accountB = Workspace.account("account-b").id

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, MainDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        jobsDao = database.jobsDao()
        stepsDao = database.stepsDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun jobsAndSteps_areReadOnlyFromTheirOwnWorkspace() = runBlocking {
        jobsDao.upsert(
            job("guest-job", guest),
            job("a-job", accountA),
            job("b-job", accountB)
        )
        stepsDao.upsert(
            step("guest-step", "guest-job", guest),
            step("a-step", "a-job", accountA),
            step("b-step", "b-job", accountB)
        )

        assertEquals(listOf("guest-job"), jobsDao.getAll(guest).first().map { it.id })
        assertEquals(listOf("a-job"), jobsDao.getAll(accountA).first().map { it.id })
        assertEquals(listOf("b-job"), jobsDao.getAll(accountB).first().map { it.id })

        assertEquals("a-job", jobsDao.getById(accountA, "a-job").first().id)
        assertEquals(
            emptyList<String>(),
            stepsDao.getStepsForJobId(accountA, "guest-job").first().map { it.id }
        )
        assertEquals(
            listOf("a-step"),
            stepsDao.getStepsForJobId(accountA, "a-job").first().map { it.id }
        )
    }

    @Test
    fun statusUpdatesAndDeletes_cannotCrossWorkspaces() = runBlocking {
        jobsDao.upsert(job("a-job", accountA))
        stepsDao.upsert(step("a-step", "a-job", accountA))

        jobsDao.updateStatus(accountB, "a-job", JobStatus.No)
        stepsDao.updateStatus(accountB, "a-step", StepStatus.Done)
        assertEquals(JobStatus.OnGoing, jobsDao.getById(accountA, "a-job").first().status)
        assertEquals(StepStatus.Current, stepsDao.getStepById(accountA, "a-step").status)

        jobsDao.deleteById(accountB, "a-job")
        stepsDao.deleteById(accountB, "a-step")
        assertEquals(1, jobsDao.getAll(accountA).first().size)
        assertEquals(1, stepsDao.getStepsForJobId(accountA, "a-job").first().size)

        jobsDao.updateStatus(accountA, "a-job", JobStatus.No)
        stepsDao.updateStatus(accountA, "a-step", StepStatus.Done)
        assertEquals(JobStatus.No, jobsDao.getById(accountA, "a-job").first().status)
        assertEquals(StepStatus.Done, stepsDao.getStepById(accountA, "a-step").status)

        jobsDao.deleteById(accountA, "a-job")
        assertEquals(0, jobsDao.getAll(accountA).first().size)
        // The step is removed by the existing cascade foreign key, not by another workspace.
        assertEquals(0, stepsDao.getStepsForJobId(accountA, "a-job").first().size)
    }

    @Test
    fun parentLookup_isScopedToWorkspace() = runBlocking {
        jobsDao.upsert(job("a-job", accountA))

        assertEquals(1, jobsDao.countById(accountA, "a-job"))
        assertEquals(0, jobsDao.countById(guest, "a-job"))
        assertEquals(0, jobsDao.countById(accountB, "a-job"))
    }

    private fun job(id: String, workspaceId: String) = JobEntity(
        id = id,
        companyName = "Acme",
        contactName = "",
        description = "",
        workspaceId = workspaceId
    )

    private fun step(id: String, jobId: String, workspaceId: String) = JobStepEntity(
        id = id,
        date = Calendar.getInstance(),
        name = "Applied",
        status = StepStatus.Current,
        location = StepLocation.Remote,
        jobId = jobId,
        workspaceId = workspaceId
    )
}
