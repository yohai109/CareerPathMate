package com.yohai.careerpathmate.uiformatting

import android.content.Context
import android.text.BidiFormatter
import java.util.Locale

/**
 * Isolates a dynamic value before it is inserted into a localized sentence.
 *
 * Names and email addresses are commonly written in a different direction from the
 * surrounding UI. Directional isolation keeps punctuation and neighbouring labels in the
 * right visual order in both left-to-right and right-to-left layouts.
 */
fun Context.bidiIsolated(value: CharSequence): CharSequence =
    BidiFormatter.getInstance(resources.configuration.locales[0]).unicodeWrap(value)

fun CharSequence.bidiIsolated(locale: Locale): CharSequence =
    BidiFormatter.getInstance(locale).unicodeWrap(this)
