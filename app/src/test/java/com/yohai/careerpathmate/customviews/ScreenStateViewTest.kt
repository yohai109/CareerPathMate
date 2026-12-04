package com.yohai.careerpathmate.customviews

import android.content.res.Configuration
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.yohai.careerpathmate.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScreenStateViewTest {

    @Test
    fun showMessage_displaysContentAndRunsAction() {
        val view = createView()
        var clicked = false

        view.showMessage(
            iconRes = R.drawable.ic_plus,
            titleRes = R.string.jobs_list_empty_title,
            messageRes = R.string.jobs_list_empty_message,
            actionLabelRes = R.string.jobs_list_add_first_job
        ) {
            clicked = true
        }

        val context = view.context
        assertEquals(View.VISIBLE, view.visibility)
        assertEquals(context.getString(R.string.jobs_list_empty_title), text(view, R.id.stateTitle))
        assertEquals(context.getString(R.string.jobs_list_empty_message), text(view, R.id.stateMessage))
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.stateIcon).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.stateProgress).visibility)

        val action = view.findViewById<MaterialButton>(R.id.stateAction)
        assertEquals(View.VISIBLE, action.visibility)
        assertEquals(context.getString(R.string.jobs_list_add_first_job), action.text.toString())

        action.performClick()
        assertTrue(clicked)
    }

    @Test
    fun showLoading_displaysProgressWithoutAction() {
        val view = createView()

        view.showLoading(
            titleRes = R.string.jobs_list_loading_title,
            messageRes = R.string.jobs_list_loading_message
        )

        val context = view.context
        assertEquals(text(view, R.id.stateTitle), context.getString(R.string.jobs_list_loading_title))
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.stateProgress).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.stateIcon).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.stateAction).visibility)
    }

    @Test
    fun showError_displaysRetryAction() {
        val view = createView()
        var retried = false

        view.showError(
            titleRes = R.string.screen_state_error_title,
            messageRes = R.string.screen_state_error_message,
            actionLabelRes = R.string.action_retry
        ) {
            retried = true
        }

        val action = view.findViewById<MaterialButton>(R.id.stateAction)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.stateIcon).visibility)
        assertEquals(view.context.getString(R.string.action_retry), action.text.toString())

        action.performClick()
        assertTrue(retried)
    }

    @Test
    fun hide_makesTheStateInvisible() {
        val view = createView()
        view.showLoading(
            titleRes = R.string.jobs_list_loading_title,
            messageRes = R.string.jobs_list_loading_message
        )

        view.hide()

        assertEquals(View.GONE, view.visibility)
    }

    @Test
    fun state_centresTextAndUsesScaledSpTextForRtlAndLargeFonts() {
        val app = RuntimeEnvironment.getApplication()
        val configuration = Configuration(app.resources.configuration).apply {
            val locale = Locale.forLanguageTag("iw-IL")
            setLocale(locale)
            setLayoutDirection(locale)
            fontScale = 2f
        }
        val rtlContext = ContextThemeWrapper(
            app.createConfigurationContext(configuration),
            R.style.Theme_careerpathmate
        )
        val view = ScreenStateView(rtlContext)

        view.showMessage(
            iconRes = R.drawable.ic_plus,
            titleRes = R.string.jobs_list_empty_title,
            messageRes = R.string.jobs_list_empty_message,
            actionLabelRes = R.string.jobs_list_add_first_job
        ) {}

        val title = view.findViewById<TextView>(R.id.stateTitle)
        val message = view.findViewById<TextView>(R.id.stateMessage)
        assertEquals(Gravity.CENTER_HORIZONTAL, title.gravity and Gravity.CENTER_HORIZONTAL)
        assertEquals(Gravity.CENTER_HORIZONTAL, message.gravity and Gravity.CENTER_HORIZONTAL)

        view.layoutDirection = View.LAYOUT_DIRECTION_RTL
        assertEquals(View.LAYOUT_DIRECTION_RTL, view.layoutDirection)

        val expectedTitleSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            20f,
            rtlContext.resources.displayMetrics
        )
        assertEquals(expectedTitleSize, title.textSize, 0.5f)
    }

    @Test
    @Config(qualifiers = "night")
    fun darkTheme_usesOnSurfaceTextColor() {
        val context = ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_careerpathmate
        )
        val view = ScreenStateView(context)

        view.showMessage(
            iconRes = R.drawable.ic_plus,
            titleRes = R.string.jobs_list_empty_title,
            messageRes = R.string.jobs_list_empty_message,
            actionLabelRes = R.string.jobs_list_add_first_job
        ) {}

        val title = view.findViewById<TextView>(R.id.stateTitle)
        assertEquals(
            ContextCompat.getColor(context, R.color.dark_on_surface),
            title.currentTextColor
        )
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.stateAction).visibility)
    }

    private fun createView(): ScreenStateView {
        val context = ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_careerpathmate
        )
        return ScreenStateView(context)
    }

    private fun text(view: View, id: Int): String =
        view.findViewById<TextView>(id).text.toString()
}
