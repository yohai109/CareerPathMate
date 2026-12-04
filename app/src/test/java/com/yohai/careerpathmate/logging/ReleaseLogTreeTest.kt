package com.yohai.careerpathmate.logging

import android.util.Log
import org.junit.Assert.assertFalse
import org.junit.Test

class ReleaseLogTreeTest {

    @Test
    fun isLoggable_returnsFalseForEveryPriority() {
        val tree = ReleaseLogTree()

        listOf(Log.VERBOSE, Log.DEBUG, Log.INFO, Log.WARN, Log.ERROR, Log.ASSERT)
            .forEach { priority ->
                assertFalse("Priority $priority must be dropped in release", tree.isLoggable(null, priority))
            }
    }
}
