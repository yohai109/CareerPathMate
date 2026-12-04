package com.yohai.careerpathmate.backup

import com.yohai.careerpathmate.local.model.JobLocation
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import java.util.Calendar
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalBackupCodecTest {

    @Test
    fun roundTripPreservesIdsParentLinksAndFields() {
        val document = validDocument()

        val decoded = LocalBackupCodec.decode(LocalBackupCodec.encode(document))

        assertTrue(decoded is LocalBackupCodec.ParseResult.Success)
        val restored = (decoded as LocalBackupCodec.ParseResult.Success).document
        assertEquals(1, restored.jobCount)
        assertEquals(2, restored.stepCount)
        assertEquals("job-1", restored.jobs.single().id)
        assertEquals(listOf("step-1", "step-2"), restored.steps.map { it.id })
        assertTrue(restored.steps.all { it.jobId == "job-1" })
        assertEquals("Acme", restored.jobs.single().companyName)
        assertEquals(JobStatus.OnGoing, restored.jobs.single().status)
        assertEquals(StepStatus.Current, restored.steps.first().status)
    }

    @Test
    fun malformedJsonIsRejected() {
        val result = LocalBackupCodec.decode("{not json")

        assertEquals(
            LocalBackupCodec.ParseResult.Failure(LocalBackupError.Malformed),
            result
        )
    }

    @Test
    fun unsupportedVersionIsRejectedBeforeAnyImport() {
        val json = JSONObject(LocalBackupCodec.encode(validDocument()))
            .put("version", LocalBackupCodec.VERSION + 1)
            .toString()

        val result = LocalBackupCodec.decode(json)

        assertTrue(result is LocalBackupCodec.ParseResult.Failure)
        assertEquals(
            LocalBackupError.UnsupportedVersion,
            (result as LocalBackupCodec.ParseResult.Failure).error
        )
    }

    @Test
    fun wrongFormatIsRejected() {
        val json = JSONObject(LocalBackupCodec.encode(validDocument()))
            .put("format", "some-other-app")
            .toString()

        val result = LocalBackupCodec.decode(json) as LocalBackupCodec.ParseResult.Failure
        assertEquals(LocalBackupError.UnsupportedFormat, result.error)
    }

    @Test
    fun duplicateJobIdsAreRejected() {
        val document = validDocument().copy(
            jobs = listOf(validDocument().jobs.single(), validDocument().jobs.single())
        )

        assertEquals(LocalBackupError.DuplicateId, LocalBackupCodec.validate(document))
    }

    @Test
    fun duplicateStepIdsAreRejected() {
        val step = validDocument().steps.first()
        val document = validDocument().copy(steps = listOf(step, step))

        assertEquals(LocalBackupError.DuplicateId, LocalBackupCodec.validate(document))
    }

    @Test
    fun stepWithoutParentJobIsRejected() {
        val orphan = validDocument().steps.first().copy(jobId = "missing-job")

        assertEquals(
            LocalBackupError.MissingParent,
            LocalBackupCodec.validate(validDocument().copy(steps = listOf(orphan)))
        )
    }

    @Test
    fun invalidEnumAndDateAreRejectedAsStructureErrors() {
        val invalidStatus = JSONObject(LocalBackupCodec.encode(validDocument())).apply {
            getJSONArray("jobs").getJSONObject(0).put("status", "NotAStatus")
        }.toString()
        val invalidDate = JSONObject(LocalBackupCodec.encode(validDocument())).apply {
            getJSONArray("steps").getJSONObject(0).put("date", "2026-02-31")
        }.toString()

        assertEquals(
            LocalBackupError.InvalidStructure,
            (LocalBackupCodec.decode(invalidStatus) as LocalBackupCodec.ParseResult.Failure).error
        )
        assertEquals(
            LocalBackupError.InvalidStructure,
            (LocalBackupCodec.decode(invalidDate) as LocalBackupCodec.ParseResult.Failure).error
        )
    }

    @Test
    fun encodedFileContainsNoWorkspaceAccountOrSyncFields() {
        val json = LocalBackupCodec.encode(validDocument())

        assertFalse(json.contains("workspaceId"))
        assertFalse(json.contains("account:"))
        assertFalse(json.contains("accessToken"))
        assertFalse(json.contains("refreshToken"))
        assertFalse(json.contains("sync"))
        assertFalse(json.contains("outbox"))
        assertTrue(json.contains("\"format\": \"${LocalBackupCodec.FORMAT}\""))
    }

    private fun validDocument() = LocalBackupDocument(
        exportedAt = 1_700_000_000_000L,
        jobs = listOf(
            LocalBackupJob(
                id = "job-1",
                companyName = "Acme",
                contactName = "Pat",
                description = "Role",
                status = JobStatus.OnGoing,
                location = JobLocation.Hybrid
            )
        ),
        steps = listOf(
            LocalBackupStep(
                id = "step-1",
                jobId = "job-1",
                date = Calendar.getInstance().apply {
                    set(2026, Calendar.JANUARY, 2, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                },
                name = "Applied",
                status = StepStatus.Current,
                location = StepLocation.Remote
            ),
            LocalBackupStep(
                id = "step-2",
                jobId = "job-1",
                date = null,
                name = "Interview",
                status = StepStatus.Future,
                location = StepLocation.OnSite
            )
        )
    )
}
