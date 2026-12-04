package com.yohai.careerpathmate.screens.common

import android.content.res.Configuration

/**
 * Window-width breakpoints for responsive layouts.
 *
 * [TWO_PANE_MIN_WIDTH_DP] matches Material's expanded window size class and the
 * `layout-w840dp` resource qualifier. Using the current window width (rather
 * than the device's smallest width) keeps split-screen and resizable-window
 * behaviour predictable: the two-pane layout appears only while the window is
 * actually wide enough.
 */
object WindowSize {
    const val TWO_PANE_MIN_WIDTH_DP = 840

    fun supportsTwoPane(configuration: Configuration): Boolean =
        supportsTwoPane(configuration.screenWidthDp)

    fun supportsTwoPane(screenWidthDp: Int): Boolean =
        screenWidthDp >= TWO_PANE_MIN_WIDTH_DP
}
