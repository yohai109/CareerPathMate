package com.yohai.careerpathmate.screens.common

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeleteWithUndoTest {

    @Test
    fun request_waitsForUndoWindowBeforeDeleting() = runTest {
        val deleted = mutableListOf<PendingDeletion>()
        val deleteWithUndo = DeleteWithUndo(
            scope = this,
            undoWindowMillis = 100L,
            delete = { deleted.add(it) }
        )

        deleteWithUndo.request("job-1", "Acme")

        assertEquals(PendingDeletion("job-1", "Acme"), deleteWithUndo.pending.value)
        assertTrue(deleted.isEmpty())

        advanceTimeBy(100L)
        runCurrent()

        assertEquals(listOf(PendingDeletion("job-1", "Acme")), deleted)
        assertNull(deleteWithUndo.pending.value)
    }

    @Test
    fun undo_cancelsScheduledDelete() = runTest {
        val deleted = mutableListOf<PendingDeletion>()
        val deleteWithUndo = DeleteWithUndo(
            scope = this,
            undoWindowMillis = 100L,
            delete = { deleted.add(it) }
        )

        deleteWithUndo.request("step-1", "Send application")
        deleteWithUndo.undo()

        advanceTimeBy(1_000L)
        runCurrent()

        assertTrue(deleted.isEmpty())
        assertNull(deleteWithUndo.pending.value)
    }

    @Test
    fun requestWhilePending_commitsPreviousDeleteImmediately() = runTest {
        val deleted = mutableListOf<PendingDeletion>()
        val deleteWithUndo = DeleteWithUndo(
            scope = this,
            undoWindowMillis = 100L,
            delete = { deleted.add(it) }
        )

        deleteWithUndo.request("job-1", "Acme")
        deleteWithUndo.request("job-2", "Beta")
        runCurrent()

        assertEquals(listOf(PendingDeletion("job-1", "Acme")), deleted)
        assertEquals(PendingDeletion("job-2", "Beta"), deleteWithUndo.pending.value)

        advanceTimeBy(100L)
        runCurrent()

        assertEquals(
            listOf(
                PendingDeletion("job-1", "Acme"),
                PendingDeletion("job-2", "Beta")
            ),
            deleted
        )
        assertNull(deleteWithUndo.pending.value)
    }
}
