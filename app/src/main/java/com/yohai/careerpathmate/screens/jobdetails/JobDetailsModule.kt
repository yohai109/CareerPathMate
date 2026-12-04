package com.yohai.careerpathmate.screens.jobdetails

import android.content.Context
import com.yohai.careerpathmate.R
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Named

@Module
@InstallIn(SingletonComponent::class)
object JobDetailsModule {
    const val AUTO_CREATED_STEP_NAME = "auto_created_step_name"

    @Provides
    @Named(AUTO_CREATED_STEP_NAME)
    fun provideAutoCreatedStepName(@ApplicationContext context: Context): String =
        context.getString(R.string.auto_created_step_name)
}
