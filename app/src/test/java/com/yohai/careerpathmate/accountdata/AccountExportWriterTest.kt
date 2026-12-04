package com.yohai.careerpathmate.accountdata

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountExportWriterTest {

    @Test
    fun unusableDestinationReturnsASafeFailureInsteadOfThrowing() = runBlocking {
        val writer = AndroidAccountExportWriter(RuntimeEnvironment.getApplication())

        val result = writer.write(
            Uri.parse("content://com.yohai.careerpathmate.missing/export.json"),
            "{}"
        )

        assertTrue(result is AccountExportWriteResult.Failed)
    }
}
