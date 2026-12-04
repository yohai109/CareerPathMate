package com.yohai.careerpathmate.sync

import com.yohai.careerpathmate.local.model.SyncEntityType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncPayloadMergerTest {

    @Test
    fun independentChangesMergeAndIdenticalValuesAreAlreadyApplied() {
        val base = jobPayload(company = "Acme", description = "Old")
        val local = jobPayload(company = "Acme", description = "Local description")
        val server = jobPayload(company = "Server Acme", description = "Old")

        assertTrue(
            SyncPayloadMerger.conflictingFields(
                SyncEntityType.Job,
                base,
                local,
                server
            ).isEmpty()
        )

        val merged = SyncPayloadMerger.merge(SyncEntityType.Job, base, local, server)
        assertEquals("Server Acme", SyncPayloadMerger.value(merged, "company_name"))
        assertEquals("Local description", SyncPayloadMerger.value(merged, "description"))

        val identicalLocal = jobPayload(company = "Same", description = "Old")
        val identicalServer = jobPayload(company = "Same", description = "Old")
        assertTrue(
            SyncPayloadMerger.conflictingFields(
                SyncEntityType.Job,
                base,
                identicalLocal,
                identicalServer
            ).isEmpty()
        )
    }

    @Test
    fun differentChangesToTheSameFieldRemainAConflict() {
        val base = jobPayload(company = "Acme", description = "Old")
        val local = jobPayload(company = "Local Acme", description = "Old")
        val server = jobPayload(company = "Cloud Acme", description = "Old")

        assertEquals(
            listOf("company_name"),
            SyncPayloadMerger.conflictingFields(
                SyncEntityType.Job,
                base,
                local,
                server
            )
        )
    }

    @Test
    fun choicesKeepIndependentEditsAndApplyOnlyTheSelectedFields() {
        val base = jobPayload(company = "Acme", description = "Old")
        val local = jobPayload(
            company = "Local Acme",
            description = "Local description"
        )
        val server = jobPayload(
            company = "Cloud Acme",
            description = "Old"
        )

        val keepLocal = SyncPayloadMerger.applyChoices(
            SyncEntityType.Job,
            base,
            local,
            server,
            mapOf("company_name" to SyncConflictChoice.Local)
        )!!
        assertEquals("Local Acme", SyncPayloadMerger.value(keepLocal, "company_name"))
        assertEquals("Local description", SyncPayloadMerger.value(keepLocal, "description"))

        val keepCloud = SyncPayloadMerger.applyChoices(
            SyncEntityType.Job,
            base,
            local,
            server,
            mapOf("company_name" to SyncConflictChoice.Cloud)
        )!!
        assertEquals("Cloud Acme", SyncPayloadMerger.value(keepCloud, "company_name"))
        assertEquals("Local description", SyncPayloadMerger.value(keepCloud, "description"))
    }

    @Test
    fun stepDatesMergeAndBlankDatesAreOmitted() {
        val base = stepPayload(date = "2026-01-01")
        val local = stepPayload(date = "2026-02-01")
        val server = stepPayload(name = "Cloud name")
        val merged = SyncPayloadMerger.merge(SyncEntityType.Step, base, local, server)

        assertEquals("2026-02-01", SyncPayloadMerger.value(merged, "step_date"))
        assertEquals("Cloud name", SyncPayloadMerger.value(merged, "name"))
    }

    private fun jobPayload(
        company: String = "Acme",
        description: String = "Role"
    ) = JSONObject()
        .put("id", "job-1")
        .put("company_name", company)
        .put("contact_name", "Pat")
        .put("description", description)
        .put("status", "OnGoing")
        .put("location", "Hybrid")
        .toString()

    private fun stepPayload(
        name: String = "Applied",
        date: String = "2026-01-01"
    ) = JSONObject()
        .put("id", "step-1")
        .put("job_id", "job-1")
        .put("name", name)
        .put("step_date", date)
        .put("status", "Current")
        .put("location", "Remote")
        .toString()
}
