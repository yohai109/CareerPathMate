package com.yohai.careerpathmate.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.yohai.careerpathmate.JobLoggerApplication
import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

interface OfflineSyncScheduler {
    fun trigger(workspaceId: String)

    fun cancel(workspaceId: String)
}

/**
 * One network-constrained, unique work chain per account. APPEND_OR_REPLACE ensures a write
 * that arrives while a sync is running still gets a follow-up run instead of being dropped.
 */
@Singleton
class WorkManagerSyncScheduler @Inject constructor(
    @ApplicationContext context: Context
) : OfflineSyncScheduler {
    private val appContext = context.applicationContext
    private val workManager by lazy { WorkManager.getInstance(appContext) }

    override fun trigger(workspaceId: String) {
        if (workspaceId == Workspace.GUEST_ID) return
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                MIN_BACKOFF_SECONDS,
                TimeUnit.SECONDS
            )
            .addTag(SYNC_TAG)
            .build()
        workManager.enqueueUniqueWork(
            workName(workspaceId),
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request
        )
    }

    override fun cancel(workspaceId: String) {
        if (workspaceId == Workspace.GUEST_ID) return
        workManager.cancelUniqueWork(workName(workspaceId))
    }

    companion object {
        const val SYNC_TAG = "careerpathmate-sync"
        private const val MIN_BACKOFF_SECONDS = 30L

        fun workName(workspaceId: String): String = "sync:$workspaceId"
    }
}

class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val entryPoint = EntryPointAccessors.fromApplication(
            applicationContext,
            SyncWorkerEntryPoint::class.java
        )
        val result = try {
            entryPoint.syncEngine().syncActiveAccount()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // WorkManager owns the backoff; the durable outbox and cursor are unchanged.
            return Result.retry()
        }

        return when (result) {
            is SyncRunResult.Success -> Result.success()
            SyncRunResult.NoAccount -> Result.success()
            is SyncRunResult.NeedsReauthentication -> {
                // Keep the outbox. The account layer triggers a fresh run after sign-in.
                Result.success()
            }

            is SyncRunResult.RetryableFailure -> Result.retry()
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SyncWorkerEntryPoint {
    fun syncEngine(): OfflineSyncEngine

    fun syncCoordinator(): OfflineSyncCoordinator

    fun workspaceManager(): WorkspaceManager
}

/** Applies foreground/sign-in/local-write triggers from the process layer. */
@Singleton
class OfflineSyncCoordinator @Inject constructor(
    private val scheduler: OfflineSyncScheduler,
    private val workspaceManager: WorkspaceManager
) : SyncMutationTrigger {
    override fun onLocalMutation(workspaceId: String) {
        if (workspaceId == Workspace.GUEST_ID) return
        scheduler.trigger(workspaceId)
    }

    fun onSignedIn(accountId: String) {
        scheduler.trigger(Workspace.account(accountId).id)
    }

    fun onForeground() {
        val workspace = workspaceManager.current().workspace
        if (!workspace.isGuest) scheduler.trigger(workspace.id)
    }

    fun onWorkspaceChanged(previousWorkspaceId: String?, activeWorkspaceId: String) {
        if (activeWorkspaceId == Workspace.GUEST_ID) {
            previousWorkspaceId?.let(scheduler::cancel)
        } else {
            scheduler.trigger(activeWorkspaceId)
        }
    }

    fun onSignOut() {
        val workspace = workspaceManager.current().workspace
        if (!workspace.isGuest) scheduler.cancel(workspace.id)
    }
}

/**
 * Observes process foreground/background and the WorkspaceManager switch point. This keeps
 * the sync triggers wired without making any account UI or navigation change.
 */
object SyncProcessLifecycle {
    fun install(application: JobLoggerApplication) {
        val entryPoint = EntryPointAccessors.fromApplication(
            application,
            SyncWorkerEntryPoint::class.java
        )
        val coordinator = entryPoint.syncCoordinator()
        val workspaceManager = entryPoint.workspaceManager()
        var startedActivities = 0

        application.registerActivityLifecycleCallbacks(
            object : android.app.Application.ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: android.app.Activity) {
                    if (startedActivities == 0) coordinator.onForeground()
                    startedActivities += 1
                }

                override fun onActivityStopped(activity: android.app.Activity) {
                    startedActivities = (startedActivities - 1).coerceAtLeast(0)
                }

                override fun onActivityCreated(
                    activity: android.app.Activity,
                    savedInstanceState: android.os.Bundle?
                ) = Unit

                override fun onActivityResumed(activity: android.app.Activity) = Unit
                override fun onActivityPaused(activity: android.app.Activity) = Unit
                override fun onActivitySaveInstanceState(
                    activity: android.app.Activity,
                    outState: android.os.Bundle
                ) = Unit

                override fun onActivityDestroyed(activity: android.app.Activity) = Unit
            }
        )

        kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default
        ).launch {
            var previous = workspaceManager.current().workspace.id
            workspaceManager.active.collect { token ->
                val active = token.workspace.id
                if (active != previous) {
                    val old = previous
                    previous = active
                    coordinator.onWorkspaceChanged(old, active)
                }
            }
        }
    }
}
