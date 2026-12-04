package com.yohai.careerpathmate.validation

import android.content.Context
import androidx.annotation.StringRes
import com.yohai.careerpathmate.R

fun FieldError.toUserMessage(context: Context, @StringRes labelRes: Int): String = when (this) {
    FieldError.Required -> context.getString(R.string.error_field_required)
    is FieldError.TooLong -> context.resources.getQuantityString(
        R.plurals.error_field_too_long,
        maxLength,
        context.getString(labelRes),
        maxLength
    )
}
