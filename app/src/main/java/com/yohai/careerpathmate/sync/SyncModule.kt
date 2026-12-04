package com.yohai.careerpathmate.sync

import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.dao.SyncDao
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.UUID
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class SyncModule {
    @Binds
    @Singleton
    abstract fun trackerWriter(implementation: RoomTrackerWriter): TrackerWriter

    @Binds
    @Singleton
    abstract fun scheduler(implementation: WorkManagerSyncScheduler): OfflineSyncScheduler

    @Binds
    @Singleton
    abstract fun remote(implementation: SupabaseSyncRemote): SyncRemote

    @Binds
    @Singleton
    abstract fun mutationTrigger(implementation: OfflineSyncCoordinator): SyncMutationTrigger

    @Binds
    @Singleton
    abstract fun syncStatusRepository(
        implementation: RoomSyncStatusRepository
    ): SyncStatusRepository

    companion object {
        @Provides
        @Singleton
        fun syncDao(database: MainDatabase): SyncDao = database.syncDao()

        @Provides
        @Singleton
        fun endpoint(): SupabaseEndpoint = SupabaseEndpoint.fromBuildConfig()

        @Provides
        @Singleton
        fun clock(): SyncClock = SyncClock { System.currentTimeMillis() }

        @Provides
        @Singleton
        fun ids(): SyncIdGenerator = SyncIdGenerator { UUID.randomUUID().toString() }
    }
}
