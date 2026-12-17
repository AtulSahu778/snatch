package com.linkgrabber.app.ui

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Configures transparent edge-to-edge system bars and applies system-bar + IME insets cleanly
 * onto wrapper containers so fixed-height child pills are never squished.
 */
object EdgeToEdgeHelper {
    fun enable(activity: Activity, lightBars: Boolean? = null) {
        val isNight = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val useLightBars = lightBars ?: !isNight
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
        controller.isAppearanceLightStatusBars = useLightBars
        controller.isAppearanceLightNavigationBars = useLightBars
    }

    fun applyTopAndBottomImeInsets(root: View, topView: View, bottomWrapper: View) {
        val baseTop = topView.paddingTop
        val baseBottom = bottomWrapper.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            topView.setPadding(
                topView.paddingLeft,
                baseTop + sysBars.top,
                topView.paddingRight,
                topView.paddingBottom
            )
            bottomWrapper.setPadding(
                bottomWrapper.paddingLeft,
                bottomWrapper.paddingTop,
                bottomWrapper.paddingRight,
                baseBottom + maxOf(sysBars.bottom, ime.bottom)
            )
            insets
        }
    }
}
