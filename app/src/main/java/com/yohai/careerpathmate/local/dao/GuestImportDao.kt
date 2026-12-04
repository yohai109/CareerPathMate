package com.yohai.careerpathmate.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.yohai.careerpathmate.local.model.GuestImportItemEntity
import com.yohai.careerpathmate.local.model.GuestImportSessionEntity

@Dao
abstract class GuestImportDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertSession(session: GuestImportSessionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertItems(items: List<GuestImportItemEntity>)

    @Query("SELECT * FROM guest_import_sessions WHERE id = :id")
    abstract suspend fun getSession(id: String): GuestImportSessionEntity?

    @Query(
        "SELECT * FROM guest_import_sessions " +
            "WHERE accountWorkspaceId = :workspaceId ORDER BY createdAt DESC LIMIT 1"
    )
    abstract suspend fun getLatestSession(workspaceId: String): GuestImportSessionEntity?

    @Query(
        "SELECT * FROM guest_import_items WHERE sessionId = :sessionId " +
            "ORDER BY position, entityType, sourceId"
    )
    abstract suspend fun getItems(sessionId: String): List<GuestImportItemEntity>

    @Query(
        "DELETE FROM guest_import_items WHERE sessionId = :sessionId"
    )
    abstract suspend fun deleteItems(sessionId: String)

    @Query(
        "DELETE FROM guest_import_items WHERE sessionId IN (" +
            "SELECT id FROM guest_import_sessions WHERE accountWorkspaceId = :workspaceId)"
    )
    abstract suspend fun deleteItemsForWorkspace(workspaceId: String)

    @Query(
        "DELETE FROM guest_import_sessions WHERE accountWorkspaceId = :workspaceId"
    )
    abstract suspend fun deleteSessionsForWorkspace(workspaceId: String)
}
