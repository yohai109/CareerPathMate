package com.yohai.careerpathmate.local.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One explicit, consent-based copy of the guest workspace into a signed-in account.
 *
 * The rows are account-scoped metadata only. They never make guest data part of an account;
 * they remember which immutable guest snapshot was copied and which generated account ids
 * belong to it so an interrupted run can resume without duplicating records.
 */
@Entity(
    tableName = "guest_import_sessions",
    indices = [Index("accountWorkspaceId")]
)
data class GuestImportSessionEntity(
    @PrimaryKey val id: String,
    val accountWorkspaceId: String,
    val sourceWorkspaceId: String,
    val status: GuestImportStatus,
    val totalJobs: Int,
    val totalSteps: Int,
    val copiedJobs: Int = 0,
    val copiedSteps: Int = 0,
    val syncedJobs: Int = 0,
    val syncedSteps: Int = 0,
    val lastError: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)

enum class GuestImportStatus {
    /** Snapshot committed; local groups are waiting to be copied and queued. */
    Queued,

    /** Groups are being copied/queued or queued mutations are still uploading. */
    InProgress,

    /** Every snapshot record was acknowledged by the server. */
    Completed,

    /** At least one group could not be copied or a queued mutation was rejected. */
    Failed
}

/**
 * An immutable snapshot of one guest job or step.
 *
 * [payload] is the server-shaped JSON captured at confirmation. Later guest edits therefore
 * never leak into an already-confirmed import. [targetId] is the stable account id generated
 * for this snapshot; a guest UUID is never trusted to be globally unique.
 */
@Entity(
    tableName = "guest_import_items",
    primaryKeys = ["sessionId", "entityType", "sourceId"],
    indices = [
        Index(value = ["sessionId", "status"]),
        Index(value = ["sessionId", "entityType", "sourceId"])
    ]
)
data class GuestImportItemEntity(
    val sessionId: String,
    val entityType: SyncEntityType,
    val sourceId: String,
    val targetId: String,
    /** Source job id for a step; null for jobs. */
    val parentSourceId: String? = null,
    /** Generated account job id for a step; null for jobs. */
    val parentTargetId: String? = null,
    val payload: String,
    /** Original row order, so job steps keep their guest display order. */
    val position: Long,
    val status: GuestImportItemStatus = GuestImportItemStatus.Pending,
    val lastError: String? = null,
    val updatedAt: Long
)

enum class GuestImportItemStatus {
    /** Snapshot recorded, not yet copied into the account workspace. */
    Pending,

    /** Copied locally and a create mutation is in the durable account outbox. */
    Enqueued,

    /** The server acknowledged the copied record. */
    Synced,

    /** This group needs an explicit retry before it can be copied. */
    Failed
}
