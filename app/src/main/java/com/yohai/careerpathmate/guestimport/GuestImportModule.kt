package com.yohai.careerpathmate.guestimport

import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.dao.GuestImportDao
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class GuestImportModule {
    @Binds
    @Singleton
    abstract fun guestImportService(implementation: GuestImportRepository): GuestImportService

    companion object {
        @Provides
        @Singleton
        fun guestImportDao(database: MainDatabase): GuestImportDao = database.guestImportDao()
    }
}
