package com.yohai.careerpathmate.accountdata

import androidx.room.withTransaction
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.dao.GuestImportDao
import com.yohai.careerpathmate.local.dao.SyncDao
import com.yohai.careerpathmate.local.workspace.Workspace
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Clears one confirmed-deleted account's local workspace and durable sync queue.
 *
 * The guest workspace and every other account workspace are rejected/left untouched.
 */
@Singleton
class RoomAccountLocalDataPurger @Inject constructor(
    private val database: MainDatabase,
    private val syncDao: SyncDao,
    private val guestImportDao: GuestImportDao
) : AccountLocalDataPurger {

    override suspend fun purge(workspace: Workspace) {
        require(!workspace.isGuest) { "Guest data is never purged by account deletion" }
        require(workspace.accountId != null) { "Only an account workspace can be purged" }

        database.withTransaction {
            guestImportDao.deleteItemsForWorkspace(workspace.id)
            guestImportDao.deleteSessionsForWorkspace(workspace.id)
            syncDao.deleteAllStepsForWorkspace(workspace.id)
            syncDao.deleteAllJobsForWorkspace(workspace.id)
            syncDao.deleteOutboxForWorkspace(workspace.id)
            syncDao.deleteRecordsForWorkspace(workspace.id)
            syncDao.deleteTombstonesForWorkspace(workspace.id)
            syncDao.deleteCursorForWorkspace(workspace.id)
            syncDao.deleteConflictsForWorkspace(workspace.id)
        }
    }
}

@Singleton
class RoomDeletedAccountReconciler @Inject constructor(
    private val gateway: AccountDeletionGateway,
    private val purger: AccountLocalDataPurger
) : DeletedAccountReconciler {

    override suspend fun purgeIfVerifiedDeleted(accountId: String): Boolean {
        if (accountId.isBlank()) return false
        val requestId = AccountDeletionRequestId.forAccount(accountId)
        return when (gateway.status(requestId)) {
            AccountDeletionRemoteResult.Completed -> {
                purger.purge(Workspace.account(accountId))
                true
            }

            else -> false
        }
    }
}
