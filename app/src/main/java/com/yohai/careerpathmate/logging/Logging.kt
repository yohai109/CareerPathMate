package com.yohai.careerpathmate.logging

import com.yohai.careerpathmate.BuildConfig
import timber.log.Timber

object Logging {
    /**
     * Installs the logging trees for the current build.
     *
     * Debug builds keep Timber's [Timber.DebugTree] so developers retain the useful logs they
     * rely on. Release builds plant a tree that drops every message, which keeps personal
     * job-search data out of logcat and crash reports.
     */
    fun plantTrees() {
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        } else {
            Timber.plant(ReleaseLogTree())
        }
    }
}
