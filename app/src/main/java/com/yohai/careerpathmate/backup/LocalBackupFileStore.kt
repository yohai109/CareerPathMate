package com.yohai.careerpathmate.backup

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LocalBackupFileTooLargeException : Exception("local_backup_file_too_large")

class LocalBackupFileException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

/** ContentResolver-backed Storage Access Framework reader/writer. No storage permission. */
interface LocalBackupFileStore {
    suspend fun read(uri: Uri): String

    suspend fun write(uri: Uri, text: String)
}

class SafLocalBackupFileStore @Inject constructor(
    @ApplicationContext private val context: Context
) : LocalBackupFileStore {

    override suspend fun read(uri: Uri): String = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        try {
            resolver.openInputStream(uri)?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > LocalBackupCodec.MAX_BACKUP_BYTES) {
                        throw LocalBackupFileTooLargeException()
                    }
                    output.write(buffer, 0, read)
                }
                output.toByteArray().toString(Charsets.UTF_8)
            } ?: throw LocalBackupFileException("backup_file_unreadable")
        } catch (error: LocalBackupFileTooLargeException) {
            throw error
        } catch (error: Exception) {
            throw LocalBackupFileException("backup_file_unreadable", error)
        }
    }

    override suspend fun write(uri: Uri, text: String) = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        try {
            resolver.openOutputStream(uri, "wt")?.use { output ->
                output.write(text.toByteArray(Charsets.UTF_8))
            } ?: throw LocalBackupFileException("backup_file_unwritable")
        } catch (error: LocalBackupFileException) {
            throw error
        } catch (error: Exception) {
            throw LocalBackupFileException("backup_file_unwritable", error)
        }
    }
}
