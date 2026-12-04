package com.yohai.careerpathmate.local.model

import androidx.room.Entity
import androidx.room.Index

/**
 * A collision that could not be merged without losing one of two different edits.
 *
 * Both snapshots are kept so the UI can show the local and cloud values side by side. The
 * conflict stays here until the user explicitly chooses a value for every conflicting field
 * and the resulting mutation is accepted (or the conflict is deliberately discarded).
 */
@Entity(
    tableName = "sync_conflicts",
    primaryKeys = ["workspaceId", "entityType", "entityId"],
    indices = [Index(value = ["workspaceId", "entityType"])]
)
data class SyncConflictEntity(
    val workspaceId: String,
    val entityType: SyncEntityType,
    val entityId: String,
    /** Job id for a step conflict; null for a job. */
    val parentId: String?,
    /** The latest local snapshot, including every independent field already merged. */
    val localPayload: String,
    /** The server snapshot at [serverRevision]. Null when the server record was deleted. */
    val serverPayload: String?,
    /** The last server snapshot the local edit was based on. May be null for legacy rows. */
    val basePayload: String?,
    val serverRevision: Long,
    /** True for edit-vs-delete: deletion remains effective until the user restores a copy. */
    val serverDeleted: Boolean,
    val createdAt: Long,
    val updatedAt: Long
)
