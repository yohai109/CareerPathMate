package com.yohai.careerpathmate.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.yohai.careerpathmate.local.dao.JobsDao
import com.yohai.careerpathmate.local.dao.StepsDao
import com.yohai.careerpathmate.local.dao.SyncDao
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.SyncConflictEntity
import com.yohai.careerpathmate.local.model.SyncCursorEntity
import com.yohai.careerpathmate.local.model.SyncOutboxEntity
import com.yohai.careerpathmate.local.model.SyncRecordEntity
import com.yohai.careerpathmate.local.model.SyncTombstoneEntity
import com.yohai.careerpathmate.local.typeconverters.DateTypeConverter
import com.yohai.careerpathmate.local.typeconverters.SyncTypeConverters

@Database(
    version = 4,
    entities = [
        JobEntity::class,
        JobStepEntity::class,
        SyncOutboxEntity::class,
        SyncRecordEntity::class,
        SyncTombstoneEntity::class,
        SyncCursorEntity::class,
        SyncConflictEntity::class
    ],
    autoMigrations = [
    ]
)
@TypeConverters(
    DateTypeConverter::class,
    SyncTypeConverters::class
)
abstract class MainDatabase : RoomDatabase() {
    abstract fun jobsDao(): JobsDao

    abstract fun stepsDao(): StepsDao

    abstract fun syncDao(): SyncDao
}
