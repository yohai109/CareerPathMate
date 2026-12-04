package com.yohai.careerpathmate.logging

import timber.log.Timber

/**
 * No-op logging tree used in release builds.
 *
 * CareerPathMate stores personal job-search data (company and contact names, notes and dates),
 * so release builds must never write log messages that could end up in logcat, bug reports or
 * crash tooling. This tree deliberately drops every log entry.
 */
class ReleaseLogTree : Timber.Tree() {
    public override fun isLoggable(tag: String?, priority: Int): Boolean = false

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        // Intentionally empty: release builds emit no Timber output.
    }
}
