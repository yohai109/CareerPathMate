package com.yohai.careerpathmate.accessibility

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import androidx.annotation.AttrRes
import androidx.appcompat.R as AppCompatR
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as MaterialR
import com.yohai.careerpathmate.R
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccessibilityContrastTest {

    @Test
    fun lightThemeTextAndControlColorsMeetWcagAa() {
        assertThemeContrast(Configuration.UI_MODE_NIGHT_NO)
    }

    @Test
    @Config(qualifiers = "night")
    fun darkThemeTextAndControlColorsMeetWcagAa() {
        assertThemeContrast(Configuration.UI_MODE_NIGHT_YES)
    }

    private fun assertThemeContrast(nightMode: Int) {
        val app = RuntimeEnvironment.getApplication()
        val configuration = Configuration(app.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
        }
        val context = ContextThemeWrapper(
            app.createConfigurationContext(configuration),
            R.style.Theme_careerpathmate
        )

        val surface = color(context, MaterialR.attr.colorSurface)
        val background = color(context, android.R.attr.colorBackground)
        val onSurface = color(context, MaterialR.attr.colorOnSurface)
        val onSurfaceVariant = color(context, MaterialR.attr.colorOnSurfaceVariant)
        val primary = color(context, AppCompatR.attr.colorPrimary)
        val onPrimary = color(context, MaterialR.attr.colorOnPrimary)
        val error = color(context, AppCompatR.attr.colorError)

        assertContrastAtLeast("onSurface/surface", onSurface, surface, TEXT_CONTRAST)
        assertContrastAtLeast("onSurface/background", onSurface, background, TEXT_CONTRAST)
        assertContrastAtLeast(
            "onSurfaceVariant/surface",
            onSurfaceVariant,
            surface,
            TEXT_CONTRAST
        )
        assertContrastAtLeast("onPrimary/primary", onPrimary, primary, TEXT_CONTRAST)
        assertContrastAtLeast("error/surface", error, surface, TEXT_CONTRAST)
    }

    private fun assertContrastAtLeast(
        label: String,
        foreground: Int,
        background: Int,
        minimum: Double
    ) {
        val ratio = ColorUtils.calculateContrast(foreground, background)
        assertTrue(
            "$label contrast ratio was $ratio, expected at least $minimum",
            ratio >= minimum
        )
    }

    private fun color(context: Context, @AttrRes attr: Int): Int {
        val attributes = context.obtainStyledAttributes(intArrayOf(attr))
        return try {
            attributes.getColor(0, 0)
        } finally {
            attributes.recycle()
        }
    }

    private companion object {
        const val TEXT_CONTRAST = 4.5
    }
}
