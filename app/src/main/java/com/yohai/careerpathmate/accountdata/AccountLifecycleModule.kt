package com.yohai.careerpathmate.accountdata

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AccountLifecycleModule {
    @Binds
    @Singleton
    abstract fun accountExporter(implementation: RoomAccountExporter): AccountExporter

    @Binds
    @Singleton
    abstract fun accountExportWriter(
        implementation: AndroidAccountExportWriter
    ): AccountExportWriter

    @Binds
    @Singleton
    abstract fun accountDeletionGateway(
        implementation: SupabaseAccountDeletionGateway
    ): AccountDeletionGateway

    @Binds
    @Singleton
    abstract fun accountLocalDataPurger(
        implementation: RoomAccountLocalDataPurger
    ): AccountLocalDataPurger

    @Binds
    @Singleton
    abstract fun accountDeletionService(
        implementation: AccountDeletionRepository
    ): AccountDeletionService

    @Binds
    @Singleton
    abstract fun deletedAccountReconciler(
        implementation: RoomDeletedAccountReconciler
    ): DeletedAccountReconciler
}
