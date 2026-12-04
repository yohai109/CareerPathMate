package com.yohai.careerpathmate.local.typeconverters

import androidx.room.TypeConverter
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class DateTypeConverter {
    @TypeConverter
    fun stringToCalender(date: String?): Calendar? {
        if (date == null) return null
        return try {
            Calendar.getInstance().apply {
                time = formatter().parse(date) ?: return null
            }
        } catch (e: Exception) {
            // Do not include the stored date or the exception message, both may contain
            // personal job-search data. The exception type is safe and still useful in debug.
            // Returning null keeps the stored value untouched and makes the unreadable date
            // visible to the UI instead of silently replacing it with today's date.
            Timber.w("Can't parse stored date (${e.javaClass.simpleName})")
            null
        }
    }

    @TypeConverter
    fun calenderToString(date: Calendar?): String? {
        if (date == null) return null
        return formatter().format(date.time)
    }

    private fun formatter() = SimpleDateFormat(TIMESTAMP_FORMAT, Locale.getDefault()).apply {
        isLenient = false
    }

    companion object {
        const val TIMESTAMP_FORMAT = "yyyy-MM-dd'T'HH:mm:ss'Z'"
    }
}
