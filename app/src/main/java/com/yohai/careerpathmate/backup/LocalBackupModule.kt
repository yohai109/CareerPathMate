package com.yohai.careerpathmate.backup

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class LocalBackupModule {
    @Binds
    @Singleton
    abstract fun localBackupService(implementation: LocalBackupRepository): LocalBackupService

    @Binds
    @Singleton
    abstract fun localBackupFileStore(implementation: SafLocalBackupFileStore): LocalBackupFileStore
}
