package com.yohai.careerpathmate.customviews

import android.view.ContextThemeWrapper
import android.view.View
import android.widget.TextView
import com.yohai.careerpathmate.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FormInputTextTest {

    private lateinit var view: FormInputText

    @Before
    fun setUp() {
        val context = ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_careerpathmate
        )
        view = FormInputText(context)
    }

    @Test
    fun setError_showsAccessibleInlineError() {
        view.setError("Company name is required")

        val errorView = view.findViewById<TextView>(R.id.formInputError)
        assertEquals(View.VISIBLE, errorView.visibility)
        assertEquals("Company name is required", errorView.text.toString())
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, errorView.accessibilityLiveRegion)
        assertEquals("Company name is required", view.input.error.toString())
    }

    @Test
    fun setError_null_clearsInlineAndAccessibilityError() {
        view.setError("Company name is required")

        view.setError(null)

        val errorView = view.findViewById<TextView>(R.id.formInputError)
        assertEquals(View.GONE, errorView.visibility)
        assertEquals("", errorView.text.toString())
        assertNull(view.input.error)
        assertNull(view.error)
    }

    @Test
    fun typingAfterError_clearsTheError() {
        view.setError("Company name is required")

        view.input.setText("Acme")

        val errorView = view.findViewById<TextView>(R.id.formInputError)
        assertEquals(View.GONE, errorView.visibility)
        assertNull(view.input.error)
    }

    @Test
    fun maxLength_truncatesTypedInput() {
        view.maxLength = 5

        view.input.setText("abcdefgh")

        assertEquals("abcde", view.input.text.toString())
    }

    @Test
    fun maxLength_zero_doesNotLimitInput() {
        view.maxLength = 0

        view.input.setText("abcdefgh")

        assertEquals("abcdefgh", view.input.text.toString())
    }

    @Test
    fun maxLength_isAppliedWithoutRemovingExistingFilters() {
        view.maxLength = 5

        assertTrue(view.input.filters.any { it is android.text.InputFilter.LengthFilter })
    }
}
