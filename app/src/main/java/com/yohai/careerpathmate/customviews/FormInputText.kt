package com.yohai.careerpathmate.customviews

import android.content.Context
import android.text.InputFilter
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.EditText
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.databinding.FormInputTextBinding

/**
 * A labelled text input with a built-in, accessible inline error area.
 */
class FormInputText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : ConstraintLayout(context, attrs, defStyle) {
    var label: String? = null
    var placeholder: String? = null

    /**
     * Maximum number of characters accepted by the input. A value of 0 means no limit.
     * The length filter is a UX guard; callers must still validate the value.
     */
    var maxLength: Int = 0
        set(value) {
            if (field == value) return
            field = value
            applyMaxLength()
        }

    var error: CharSequence? = null
        private set

    private val binding = FormInputTextBinding.inflate(
        LayoutInflater.from(context),
        this,
        true
    )

    val input: EditText
        get() = binding.formInputText

    init {
        loadAttrs(context, attrs, defStyle)
        initUI()
    }

    private fun initUI() {
        binding.apply {
            formInputLabel.text = label
            formInputText.hint = placeholder
            formInputText.doAfterTextChanged {
                if (error != null) setError(null)
            }
        }
        applyMaxLength()
    }

    /**
     * Shows [message] below the input and as the input's accessibility error.
     * Passing null (or a blank message) clears the error.
     */
    fun setError(message: CharSequence?) {
        val newError = message?.takeIf { it.isNotBlank() }
        error = newError

        binding.apply {
            formInputError.text = newError ?: ""
            formInputError.isVisible = newError != null
            formInputText.error = newError
        }
    }

    private fun applyMaxLength() {
        val currentFilters = binding.formInputText.filters
            .filterNot { it is InputFilter.LengthFilter }
        binding.formInputText.filters = if (maxLength > 0) {
            (currentFilters + InputFilter.LengthFilter(maxLength)).toTypedArray()
        } else {
            currentFilters.toTypedArray()
        }
    }

    private fun loadAttrs(
        context: Context,
        attrs: AttributeSet?,
        defStyle: Int
    ) {
        val loadedAttrs = context.obtainStyledAttributes(
            attrs,
            R.styleable.FormInputText,
            defStyle,
            0
        )

        label = loadedAttrs.getString(
            R.styleable.FormInputText_label
        )
        placeholder = loadedAttrs.getString(
            R.styleable.FormInputText_placeholder
        )
        maxLength = loadedAttrs.getInt(
            R.styleable.FormInputText_maxLength,
            0
        )
        loadedAttrs.recycle()
    }
}
