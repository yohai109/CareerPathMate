package com.yohai.careerpathmate

import android.app.Application
import com.yohai.careerpathmate.guestimport.GuestImportProcessLifecycle
import com.yohai.careerpathmate.logging.Logging
import com.yohai.careerpathmate.sync.SyncProcessLifecycle
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class JobLoggerApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        Logging.plantTrees()
        SyncProcessLifecycle.install(this)
        GuestImportProcessLifecycle.install(this)
    }
}
