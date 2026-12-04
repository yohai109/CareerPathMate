package com.yohai.careerpathmate.uiformatting

import android.content.Context
import java.text.DateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Formats a calendar date with the locale that the current resources resolved to.
 *
 * Using the resource configuration rather than a fixed pattern keeps the field order,
 * separators, month names and numerals correct in every supported language, including
 * per-app language changes made in Android Settings.
 */
fun Context.formatLocalizedDate(calendar: Calendar): String =
    formatLocalizedDate(calendar, resources.configuration.locales[0])

fun formatLocalizedDate(calendar: Calendar, locale: Locale): String =
    DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(calendar.time)
