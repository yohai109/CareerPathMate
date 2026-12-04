package com.yohai.careerpathmate

import android.app.Application
import com.yohai.careerpathmate.logging.Logging
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class JobLoggerApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        Logging.plantTrees()
    }
}
