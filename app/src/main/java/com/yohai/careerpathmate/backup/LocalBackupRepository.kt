package com.yohai.careerpathmate.backup

import androidx.room.withTransaction
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.dao.SyncDao
import com.yohai.careerpathmate.local.workspace.StaleWorkspaceException
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.sync.SyncClock
import com.yohai.careerpathmate.sync.TrackerWriter
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import timber.log.Timber

data class LocalBackupSummary(
    val jobCount: Int,
    val stepCount: Int,
    val workspaceIsGuest: Boolean
)

data class LocalBackupExport(
    val json: String,
    val jobCount: Int,
    val stepCount: Int
)

data class LocalBackupPreview(
    val jobCount: Int,
    val stepCount: Int,
    val conflictingJobs: Int,
    val conflictingSteps: Int
) {
    val hasConflicts: Boolean
        get() = conflictingJobs > 0 || conflictingSteps > 0
}

sealed interface LocalBackupRestoreResult {
    data class Success(
        val jobCount: Int,
        val stepCount: Int,
        val workspaceIsGuest: Boolean
    ) : LocalBackupRestoreResult

    data class Collisions(val collisions: LocalBackupCollisions) : LocalBackupRestoreResult

    data class Invalid(val error: LocalBackupError) : LocalBackupRestoreResult

    data object WorkspaceChanged : LocalBackupRestoreResult

    data class Failed(val message: String? = null) : LocalBackupRestoreResult
}

interface LocalBackupService {
    suspend fun summary(): LocalBackupSummary

    /** Serializes only the workspace that is active right now. */
    suspend fun export(): LocalBackupExport

    /** Reports counts and hard uuid collisions before the user confirms anything. */
    suspend fun preview(document: LocalBackupDocument): LocalBackupPreview

    /**
     * Restores a validated document into the active workspace in one transaction.
     *
     * Any existing id in any workspace aborts the whole restore before a row is written.
     */
    suspend fun restore(document: LocalBackupDocument): LocalBackupRestoreResult
}

@Singleton
class LocalBackupRepository @Inject constructor(
    private val database: MainDatabase,
    private val syncDao: SyncDao,
    private val workspaceManager: WorkspaceManager,
    private val writer: TrackerWriter,
    private val collisionChecker: LocalBackupCollisionChecker,
    private val clock: SyncClock
) : LocalBackupService {

    override suspend fun summary(): LocalBackupSummary {
        val workspace = workspaceManager.current().workspace
        return database.withTransaction {
            LocalBackupSummary(
                jobCount = syncDao.getJobs(workspace.id).size,
                stepCount = syncDao.getSteps(workspace.id).size,
                workspaceIsGuest = workspace.isGuest
            )
        }
    }

    override suspend fun export(): LocalBackupExport {
        val workspace = workspaceManager.current().workspace
        val document = database.withTransaction {
            LocalBackupDocument(
                exportedAt = clock.now(),
                jobs = syncDao.getJobs(workspace.id).map { job ->
                    LocalBackupJob(
                        id = job.id,
                        companyName = job.companyName,
                        contactName = job.contactName,
                        description = job.description,
                        status = job.status,
                        location = job.location
                    )
                },
                steps = syncDao.getSteps(workspace.id).map { step ->
                    LocalBackupStep(
                        id = step.id,
                        jobId = step.jobId,
                        date = step.date,
                        name = step.name,
                        status = step.status,
                        location = step.location
                    )
                }
            )
        }
        return LocalBackupExport(
            json = LocalBackupCodec.encode(document),
            jobCount = document.jobCount,
            stepCount = document.stepCount
        )
    }

    override suspend fun preview(document: LocalBackupDocument): LocalBackupPreview {
        LocalBackupCodec.validate(document)?.let { error ->
            throw IllegalArgumentException("invalid_local_backup:${error.name}")
        }
        val collisions = collisionChecker.find(
            jobIds = document.jobs.map { it.id },
            stepIds = document.steps.map { it.id }
        )
        return LocalBackupPreview(
            jobCount = document.jobCount,
            stepCount = document.stepCount,
            conflictingJobs = collisions.jobCount,
            conflictingSteps = collisions.stepCount
        )
    }

    override suspend fun restore(document: LocalBackupDocument): LocalBackupRestoreResult {
        LocalBackupCodec.validate(document)?.let { error ->
            return LocalBackupRestoreResult.Invalid(error)
        }

        val token = workspaceManager.current()
        val workspace = token.workspace
        val collisions = collisionChecker.find(
            jobIds = document.jobs.map { it.id },
            stepIds = document.steps.map { it.id }
        )
        if (collisions.hasCollisions) {
            return LocalBackupRestoreResult.Collisions(collisions)
        }

        return try {
            writer.restoreBackup(
                jobs = document.jobs.map { it.toEntity(workspace.id) },
                steps = document.steps.map { step -> step.toEntity(workspace.id) },
                token = token
            )
            LocalBackupRestoreResult.Success(
                jobCount = document.jobCount,
                stepCount = document.stepCount,
                workspaceIsGuest = workspace.isGuest
            )
        } catch (error: StaleWorkspaceException) {
            LocalBackupRestoreResult.WorkspaceChanged
        } catch (error: LocalBackupCollisionException) {
            LocalBackupRestoreResult.Collisions(error.collisions)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Timber.w(error, "Could not restore a local backup")
            LocalBackupRestoreResult.Failed(error.message)
        }
    }
}
