package com.yohai.careerpathmate.local.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceManagerTest {

    @Test
    fun startsInGuestWorkspace() {
        val manager = WorkspaceManager()

        assertEquals(Workspace.Guest, manager.current().workspace)
        assertTrue(manager.current().workspace.isGuest)
    }

    @Test
    fun eachAccountGetsADistinctWorkspace() {
        val manager = WorkspaceManager()

        val a = manager.openAccount("account-a")
        val b = manager.openAccount("account-b")

        assertNotEquals(a.workspace.id, b.workspace.id)
        assertNotEquals(Workspace.GUEST_ID, a.workspace.id)
        assertFalse(a.workspace.isGuest)
        assertEquals(Workspace.account("account-b"), manager.current().workspace)
    }

    @Test
    fun signOutReturnsToGuestAndKeepsAccountRowsAddressableOnlyByTheirWorkspace() {
        val manager = WorkspaceManager()
        val account = manager.openAccount("account-a")

        val guest = manager.signOut()

        assertEquals(Workspace.Guest, guest.workspace)
        assertEquals(Workspace.Guest, manager.current().workspace)
        assertNotEquals(account.workspace.id, Workspace.GUEST_ID)
    }

    @Test
    fun switchingBackToTheSameWorkspaceDoesNotInvalidateInFlightWork() {
        val manager = WorkspaceManager()
        val first = manager.openAccount("account-a")

        val second = manager.openAccount("account-a")

        assertEquals(first, second)
        assertTrue(manager.isActive(first))
    }

    @Test
    fun tokenCapturedBeforeSwitchCannotBeAppliedAfterwards() {
        val manager = WorkspaceManager()
        val captured = manager.current()

        manager.openAccount("account-a")

        assertFalse(manager.isActive(captured))
        try {
            manager.requireActive(captured)
            throw AssertionError("Expected a stale workspace token to be rejected")
        } catch (_: StaleWorkspaceException) {
            // Expected: an in-flight response from guest cannot be written into account A.
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun blankAccountIdIsRejected() {
        WorkspaceManager().openAccount("   ")
    }
}
