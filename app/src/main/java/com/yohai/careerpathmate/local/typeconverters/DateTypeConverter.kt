package com.yohai.careerpathmate.local.typeconverters

import androidx.room.TypeConverter
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class DateTypeConverter {
    private val formatter = SimpleDateFormat(TIMESTAMP_FORMAT, Locale.getDefault())
    @TypeConverter
    fun stringToCalender(date: String?): Calendar? {
        if (date == null) return null
        val cal = Calendar.getInstance()
        try {
            cal.time = formatter.parse(date) ?: cal.time
        } catch (e: Exception) {
            // Do not include the stored date or the exception message, both may contain
            // personal job-search data. The exception type is safe and still useful in debug.
            Timber.w("Can't parse stored date (${e.javaClass.simpleName}), using current time")
        }
        return cal
    }

    @TypeConverter
    fun calenderToString(date: Calendar?): String? {
        if (date == null) return null
        return formatter.format(date.time)
    }

    companion object {
        const val TIMESTAMP_FORMAT = "yyyy-MM-dd'T'HH:mm:ss'Z'"
    }
}