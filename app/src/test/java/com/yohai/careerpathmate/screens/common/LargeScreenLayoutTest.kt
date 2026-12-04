package com.yohai.careerpathmate.screens.common

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.annotation.LayoutRes
import com.yohai.careerpathmate.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LargeScreenLayoutTest {

    @Test
    @Config(qualifiers = "w1000dp-h900dp")
    fun formsAndContentAreConstrainedOnLargeWindows() {
        val context = themedContext()
        val widthPx = dp(context, 1000)
        val heightPx = dp(context, 900)
        val maxWidthPx = context.resources.getDimensionPixelSize(R.dimen.contentMaxWidth)

        constrainedLayouts.forEach { layoutRes ->
            val root = inflate(layoutRes, context)
            measure(root, widthPx, heightPx)
            val content = root.findViewById<View>(R.id.contentContainer)
                ?: error("Missing contentContainer in ${context.resources.getResourceEntryName(layoutRes)}")

            assertTrue(
                "${context.resources.getResourceEntryName(layoutRes)} width " +
                    "${content.measuredWidth}px exceeded max ${maxWidthPx}px",
                content.measuredWidth <= maxWidthPx + 1
            )
            val center = (content.left + content.right) / 2
            assertTrue(
                "${context.resources.getResourceEntryName(layoutRes)} should be centred",
                kotlin.math.abs(center - widthPx / 2) <= 2
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun narrowPhonesKeepFullWidthContent() {
        val context = themedContext()
        val widthPx = dp(context, 360)
        val heightPx = dp(context, 800)

        constrainedLayouts.forEach { layoutRes ->
            val root = inflate(layoutRes, context)
            measure(root, widthPx, heightPx)
            val content = root.findViewById<View>(R.id.contentContainer)
                ?: error("Missing contentContainer in ${context.resources.getResourceEntryName(layoutRes)}")

            assertTrue(
                "${context.resources.getResourceEntryName(layoutRes)} should fill the phone width",
                content.measuredWidth >= widthPx - 1
            )
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h1000dp")
    fun expandedWindowsUseListDetailTwoPane() {
        val context = themedContext()
        assertTrue(WindowSize.supportsTwoPane(context.resources.configuration))

        val root = inflate(R.layout.fragment_jobs_list, context)
        measure(root, dp(context, 840), dp(context, 1000))

        val listPane = root.findViewById<View>(R.id.listPane)
        val detailPane = root.findViewById<View>(R.id.detailPane)
        val divider = root.findViewById<View>(R.id.detailDivider)

        assertEquals(View.VISIBLE, detailPane.visibility)
        assertEquals(View.VISIBLE, divider.visibility)
        assertTrue("detail pane should have width", detailPane.measuredWidth > 0)
        assertTrue("list pane should have width", listPane.measuredWidth > 0)
        assertTrue(
            "detail pane should sit after the list pane",
            detailPane.left >= listPane.right
        )
        assertTrue(
            "the detail pane should be the larger pane",
            detailPane.measuredWidth > listPane.measuredWidth
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp")
    fun mediumWindowsKeepSinglePaneList() {
        val context = themedContext()
        assertFalse(WindowSize.supportsTwoPane(context.resources.configuration))

        val root = inflate(R.layout.fragment_jobs_list, context)
        measure(root, dp(context, 600), dp(context, 900))

        val listPane = root.findViewById<View>(R.id.listPane)
        val detailPane = root.findViewById<View>(R.id.detailPane)

        assertEquals(View.GONE, detailPane.visibility)
        assertTrue(
            "the list should fill a medium window",
            listPane.measuredWidth >= dp(context, 600) - 1
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h900dp")
    fun mediumWindowConstrainsSinglePaneListWidth() {
        val context = themedContext()
        val widthPx = dp(context, 800)
        val maxWidthPx = context.resources.getDimensionPixelSize(R.dimen.contentMaxWidth)

        val root = inflate(R.layout.fragment_jobs_list, context)
        measure(root, widthPx, dp(context, 900))

        val listPane = root.findViewById<View>(R.id.listPane)
        assertTrue(
            "single-pane list width ${listPane.measuredWidth}px exceeded max ${maxWidthPx}px",
            listPane.measuredWidth <= maxWidthPx + 1
        )
        val center = (listPane.left + listPane.right) / 2
        assertTrue(kotlin.math.abs(center - widthPx / 2) <= 2)
    }

    @Test
    @Config(qualifiers = "w1000dp-h900dp")
    fun jobDetailsAndItsStateAreConstrainedOnLargeWindows() {
        val context = themedContext()
        val maxWidthPx = context.resources.getDimensionPixelSize(R.dimen.contentMaxWidth)

        val root = inflate(R.layout.fragment_job_details, context)
        measure(root, dp(context, 1000), dp(context, 900))

        val content = root.findViewById<View>(R.id.jobContent)
        assertTrue(
            "job details width ${content.measuredWidth}px exceeded max ${maxWidthPx}px",
            content.measuredWidth <= maxWidthPx + 1
        )
        assertTrue(content.measuredWidth > 0)
    }

    @Test
    fun twoPaneBreakpointMatchesExpandedWindowClass() {
        assertEquals(840, WindowSize.TWO_PANE_MIN_WIDTH_DP)
        assertFalse(WindowSize.supportsTwoPane(839))
        assertTrue(WindowSize.supportsTwoPane(840))

        val configuration = Configuration()
        configuration.screenWidthDp = 900
        assertTrue(WindowSize.supportsTwoPane(configuration))
        configuration.screenWidthDp = 600
        assertFalse(WindowSize.supportsTwoPane(configuration))
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp")
    fun tabletSpacingIsLargerThanPhoneSpacing() {
        val tablet = themedContext()
        assertEquals(dp(tablet, 24), tablet.resources.getDimensionPixelSize(R.dimen.screenPadding))
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phoneSpacingIsUnchanged() {
        val phone = themedContext()
        assertEquals(dp(phone, 16), phone.resources.getDimensionPixelSize(R.dimen.screenPadding))
    }

    private fun themedContext(): Context = ContextThemeWrapper(
        RuntimeEnvironment.getApplication(),
        R.style.Theme_careerpathmate
    )

    private fun inflate(@LayoutRes layoutRes: Int, context: Context): View =
        LayoutInflater.from(context).inflate(layoutRes, null)

    private fun measure(root: View, widthPx: Int, heightPx: Int) {
        root.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, widthPx, heightPx)
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        val constrainedLayouts = listOf(
            R.layout.fragment_account,
            R.layout.fragment_sign_in,
            R.layout.fragment_sign_up,
            R.layout.fragment_forgot_password,
            R.layout.fragment_verify_email,
            R.layout.fragment_recovery,
            R.layout.fragment_guest_import,
            R.layout.fragment_local_backup,
            R.layout.fragment_auth_callback,
            R.layout.fragment_create_job,
            R.layout.fragment_create_job_step,
            R.layout.fragment_detail_placeholder
        )
    }
}
