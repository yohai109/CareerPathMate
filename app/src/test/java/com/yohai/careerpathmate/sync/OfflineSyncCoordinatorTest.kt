package com.yohai.careerpathmate.sync

import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineSyncCoordinatorTest {
    private val scheduler = RecordingScheduler()
    private val manager = WorkspaceManager()
    private val coordinator = OfflineSyncCoordinator(scheduler, manager)

    @Test
    fun guestLocalWriteNeverSchedulesCloudWork() {
        coordinator.onLocalMutation(Workspace.GUEST_ID)
        coordinator.onForeground()

        assertTrue(scheduler.triggered.isEmpty())
    }

    @Test
    fun accountLocalWriteAndForegroundScheduleTheAccount() {
        val account = manager.openAccount("account-a")

        coordinator.onLocalMutation(account.workspace.id)
        coordinator.onForeground()
        coordinator.onSignedIn("account-b")

        assertEquals(
            listOf(account.workspace.id, account.workspace.id, Workspace.account("account-b").id),
            scheduler.triggered
        )
    }

    @Test
    fun signOutAndWorkspaceSwitchCancelThePreviousAccountChain() {
        val account = manager.openAccount("account-a")
        coordinator.onSignOut()
        coordinator.onWorkspaceChanged(account.workspace.id, Workspace.GUEST_ID)

        assertEquals(
            listOf(account.workspace.id, account.workspace.id),
            scheduler.cancelled
        )
    }

    @Test
    fun switchingToAnAccountSchedulesItImmediately() {
        val account = manager.openAccount("account-a")
        coordinator.onWorkspaceChanged(Workspace.GUEST_ID, account.workspace.id)

        assertEquals(listOf(account.workspace.id), scheduler.triggered)
    }

    private class RecordingScheduler : OfflineSyncScheduler {
        val triggered = mutableListOf<String>()
        val cancelled = mutableListOf<String>()

        override fun trigger(workspaceId: String) {
            triggered += workspaceId
        }

        override fun cancel(workspaceId: String) {
            cancelled += workspaceId
        }
    }
}
