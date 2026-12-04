package com.yohai.careerpathmate.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy

/**
 * Shared insert behaviour only.
 *
 * Deletes are intentionally not part of this base contract: every delete must name the
 * workspace it belongs to so an id from one account can never remove another account's row.
 */
@Dao
interface BaseDao<T> {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(vararg obj: T)
}
