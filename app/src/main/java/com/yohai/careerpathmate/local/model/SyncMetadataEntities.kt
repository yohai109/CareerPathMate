package com.yohai.careerpathmate.local.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The last state the server reported for one record, kept separately from the local row.
 *
 * A pending local edit must never be overwritten by a pull. The server snapshot stays here
 * so conflicts can be inspected, rebased, or shown later without losing either side.
 */
@Entity(
    tableName = "sync_records",
    primaryKeys = ["workspaceId", "entityType", "entityId"],
    indices = [Index(value = ["workspaceId", "entityType"])]
)
data class SyncRecordEntity(
    val workspaceId: String,
    val entityType: SyncEntityType,
    val entityId: String,
    val serverRevision: Long,
    val deleted: Boolean,
    /** Server-shaped JSON snapshot. Null for a tombstone. */
    val payload: String?,
    val updatedAt: Long
)

/**
 * A durable deletion marker. Tombstones prevent a stale pull or a long-offline retry from
 * resurrecting a record after either device deleted it.
 */
@Entity(
    tableName = "sync_tombstones",
    primaryKeys = ["workspaceId", "entityType", "entityId"]
)
data class SyncTombstoneEntity(
    val workspaceId: String,
    val entityType: SyncEntityType,
    val entityId: String,
    val revision: Long,
    val deletedAt: Long
)

/**
 * Per-account pull cursor and session state. Cursor allocation on the server is serialized
 * with mutation commits, so a cursor only moves after the matching page was applied locally.
 */
@Entity(tableName = "sync_cursors")
data class SyncCursorEntity(
    @PrimaryKey val workspaceId: String,
    val cursor: Long = 0,
    val bootstrapCompleted: Boolean = false,
    val needsReauthentication: Boolean = false,
    val lastError: String? = null,
    /** Wall-clock time of the last fully successful push and pull. Null means never synced. */
    val lastSuccessAt: Long? = null,
    val updatedAt: Long
)
