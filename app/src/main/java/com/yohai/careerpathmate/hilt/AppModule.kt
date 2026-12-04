package com.yohai.careerpathmate.hilt

import android.app.Application
import androidx.room.Room
import com.yohai.careerpathmate.local.MainDatabase
import com.yohai.careerpathmate.local.migrations.MainDatabaseMigrations
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
class AppModule {
    @Provides
    @Singleton
    fun provideDatabase(application: Application): MainDatabase = Room.databaseBuilder(
        application,
        MainDatabase::class.java,
        "main_database"
    )
        .addMigrations(*MainDatabaseMigrations.ALL)
        .build()

    @Provides
    @Singleton
    fun provideJobsDao(db: MainDatabase) = db.jobsDao()

    @Provides
    @Singleton
    fun provideStepsDao(db: MainDatabase) = db.stepsDao()
}