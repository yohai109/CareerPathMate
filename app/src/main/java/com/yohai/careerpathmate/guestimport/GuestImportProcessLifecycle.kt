package com.yohai.careerpathmate.guestimport

import android.app.Application
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Resumes a confirmed but unfinished import when a verified account workspace becomes active,
 * including after process death. It never starts an import on its own.
 */
object GuestImportProcessLifecycle {
    fun install(application: Application) {
        val entryPoint = EntryPointAccessors.fromApplication(
            application,
            GuestImportEntryPoint::class.java
        )
        val service = entryPoint.guestImportService()
        val workspaceManager = entryPoint.workspaceManager()

        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            var previousAccountId: String? = null
            workspaceManager.active.collect { token ->
                val workspace = token.workspace
                val accountId = workspace.accountId
                if (accountId == null) {
                    previousAccountId = null
                    return@collect
                }
                if (accountId == previousAccountId) return@collect
                previousAccountId = accountId
                try {
                    service.resumePendingImport()
                } catch (error: Exception) {
                    Timber.w(error, "Guest import resume failed; durable progress is kept")
                }
            }
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface GuestImportEntryPoint {
    fun guestImportService(): GuestImportService

    fun workspaceManager(): WorkspaceManager
}
