package com.yohai.careerpathmate.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.yohai.careerpathmate.local.migrations.MainDatabaseMigrations
import com.yohai.careerpathmate.local.model.JobLocation
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.local.workspace.Workspace
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainDatabaseMigrationTest {

    private lateinit var context: Context
    private val databaseNames = mutableListOf<String>()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    @After
    fun tearDown() {
        databaseNames.forEach { name ->
            context.deleteDatabase(name)
        }
    }

    @Test
    fun emptyV1Database_migratesToV5WithoutRows() = runBlocking {
        val name = newDatabaseName()
        createV1Database(name)

        val database = openMigrated(name)
        try {
            assertEquals(5, database.openHelper.readableDatabase.version)
            assertEquals(
                emptyList<String>(),
                database.jobsDao().getAll(Workspace.GUEST_ID).first().map { it.id }
            )
            assertEquals(
                emptyList<String>(),
                database.stepsDao().getStepsForJobId(Workspace.GUEST_ID, "job-1").first()
                    .map { it.id }
            )
            database.openHelper.readableDatabase.query(
                "SELECT lastSuccessAt FROM sync_cursors LIMIT 1"
            ).use { cursor -> assertEquals(0, cursor.count) }
            database.openHelper.readableDatabase.query(
                "SELECT * FROM sync_conflicts LIMIT 1"
            ).use { cursor -> assertEquals(0, cursor.count) }
            assertNull(
                database.guestImportDao()
                    .getLatestSession(Workspace.account("account-a").id)
            )
        } finally {
            database.close()
        }
    }

    @Test
    fun populatedV1Database_preservesIdsLinksEnumsAndCalendarDaysInGuestWorkspaceAfterV5Migration() =
        runBlocking {
            val name = newDatabaseName()
            createV1Database(name) {
                execSQL(
                    """
                    INSERT INTO jobs
                        (id, companyName, contactName, description, status, location)
                    VALUES
                        ('job-1', 'Acme', 'Jane', 'Backend role', 'Old', 'Remote'),
                        ('job-2', 'Globex', 'Sam', 'Mobile role', 'Yes', 'OnSite')
                    """.trimIndent()
                )
                execSQL(
                    """
                    INSERT INTO JobSteps
                        (id, date, name, status, location, jobId)
                    VALUES
                        ('step-valid', '2024-05-17T09:15:00Z', 'Interview', 'Done', 'OnSite', 'job-1'),
                        ('step-invalid', 'not-a-date', 'Follow up', 'Future', 'Remote', 'job-1'),
                        ('step-second', '2023-12-01T18:45:00Z', 'Offer', 'Current', 'Remote', 'job-2')
                    """.trimIndent()
                )
            }

            val database = openMigrated(name)
            try {
                val jobs = database.jobsDao().getAll(Workspace.GUEST_ID).first()
                assertEquals(listOf("job-1", "job-2"), jobs.map { it.id })
                assertEquals("Acme", jobs[0].companyName)
                assertEquals(JobStatus.Old, jobs[0].status)
                assertEquals(JobLocation.Remote, jobs[0].location)
                assertEquals(Workspace.GUEST_ID, jobs[0].workspaceId)
                assertEquals(JobStatus.Yes, jobs[1].status)
                assertEquals(JobLocation.OnSite, jobs[1].location)

                val firstJobSteps =
                    database.stepsDao().getStepsForJobId(Workspace.GUEST_ID, "job-1").first()
                assertEquals(listOf("step-valid", "step-invalid"), firstJobSteps.map { it.id })
                assertEquals("job-1", firstJobSteps[0].jobId)
                assertEquals("job-1", firstJobSteps[1].jobId)
                assertEquals(StepStatus.Done, firstJobSteps[0].status)
                assertEquals(StepLocation.OnSite, firstJobSteps[0].location)
                assertEquals(Workspace.GUEST_ID, firstJobSteps[0].workspaceId)

                val validDate = requireNotNull(firstJobSteps[0].date)
                assertEquals(2024, validDate.get(Calendar.YEAR))
                assertEquals(Calendar.MAY, validDate.get(Calendar.MONTH))
                assertEquals(17, validDate.get(Calendar.DAY_OF_MONTH))

                // An unreadable legacy value stays unreadable instead of becoming today.
                assertNull(firstJobSteps[1].date)

                assertEquals(
                    listOf("step-second"),
                    database.stepsDao()
                        .getStepsForJobId(Workspace.GUEST_ID, "job-2")
                        .first()
                        .map { it.id }
                )
                assertEquals(
                    emptyList<String>(),
                    database.stepsDao()
                        .getStepsForJobId(
                            Workspace.account("account-a").id,
                            "job-1"
                        )
                        .first()
                        .map { it.id }
                )

                // The raw malformed text is preserved in SQLite, not rewritten during migration.
                database.openHelper.readableDatabase.query(
                    "SELECT date FROM JobSteps WHERE id = ?",
                    arrayOf("step-invalid")
                ).use { cursor ->
                    cursor.moveToFirst()
                    assertEquals("not-a-date", cursor.getString(0))
                }
            } finally {
                database.close()
            }
        }

    private fun newDatabaseName(): String =
        "main-database-migration-${System.nanoTime()}.db".also(databaseNames::add)

    private fun createV1Database(
        name: String,
        beforeClose: SQLiteDatabase.() -> Unit = {}
    ) {
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        val database = SQLiteDatabase.openOrCreateDatabase(file, null)
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `jobs` (
                `id` TEXT NOT NULL,
                `companyName` TEXT NOT NULL,
                `contactName` TEXT NOT NULL,
                `description` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `location` TEXT NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `JobSteps` (
                `id` TEXT NOT NULL,
                `date` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `location` TEXT NOT NULL,
                `jobId` TEXT NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`jobId`) REFERENCES `jobs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)"
        )
        database.execSQL(
            "INSERT OR REPLACE INTO room_master_table (id,identity_hash) " +
                "VALUES(42, '9d021794031acf572af3cca03c630080')"
        )
        database.version = 1
        database.beforeClose()
        database.close()
    }

    private fun openMigrated(name: String): MainDatabase =
        Room.databaseBuilder(context, MainDatabase::class.java, name)
            .addMigrations(*MainDatabaseMigrations.ALL)
            .allowMainThreadQueries()
            .build()
}
