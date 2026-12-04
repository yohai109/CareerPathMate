package com.yohai.careerpathmate.local.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Durable, account-scoped queue of local tracker writes that still need to reach Supabase.
 *
 * [workspaceId] is the full [com.yohai.careerpathmate.local.workspace.Workspace.id]. Guest
 * writes never create rows here, so one account can never push another account's (or the
 * guest workspace's) changes.
 *
 * A row is one mutation and keeps its [mutationId] across process death and retries. The
 * server uses that ID as an idempotency key, so a lost response can be retried without
 * applying the same create/update/delete twice.
 */
@Entity(
    tableName = "sync_outbox",
    indices = [
        Index(value = ["workspaceId", "status", "sequence"]),
        Index(value = ["workspaceId", "entityType", "entityId"]),
        Index(value = ["workspaceId", "entityType", "parentId"])
    ]
)
data class SyncOutboxEntity(
    @PrimaryKey(autoGenerate = true)
    val sequence: Long = 0,
    val mutationId: String,
    val workspaceId: String,
    val entityType: SyncEntityType,
    val entityId: String,
    /** Job id for steps; null for jobs. Used to order step work after its parent job. */
    val parentId: String?,
    val operation: SyncOperation,
    /** Server-shaped JSON snapshot for creates/updates; "{}" for deletes. */
    val payload: String,
    /**
     * Server revision the local edit was based on. Null means "resolve after an earlier
     * create/update for this entity has been acknowledged". A null base is never sent as 0.
     */
    val baseRevision: Long?,
    val attempts: Int = 0,
    val status: SyncOutboxStatus = SyncOutboxStatus.Pending,
    val lastError: String? = null,
    val createdAt: Long
)

enum class SyncEntityType(val wireName: String) {
    Job("job"),
    Step("step");

    companion object {
        fun fromWire(value: String?): SyncEntityType? =
            values().firstOrNull { it.wireName == value }
    }
}

enum class SyncOperation(val wireName: String) {
    Create("create"),
    Update("update"),
    Delete("delete");

    companion object {
        fun fromWire(value: String?): SyncOperation? =
            values().firstOrNull { it.wireName == value }
    }
}

enum class SyncOutboxStatus {
    Pending,
    Failed
}
