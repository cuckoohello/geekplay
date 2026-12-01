package com.geekplay

import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal data class PreRSystemBarsPlan(
    val addedWindowFlags: Int,
    val clearedWindowFlags: Int,
    val systemUiVisibility: Int,
)

internal data class HostSystemBarsVisibility(
    val hideTopBar: Boolean,
    val hideBottomBar: Boolean,
)

internal fun resolveHostSystemBarsVisibility(
    settingsOpen: Boolean,
    configuredHideTopBar: Boolean,
    configuredHideBottomBar: Boolean,
    /**
     * Whether a projection attempt or session currently owns the screen.
     *
     * Only the connecting and projecting experiences are full-screen. The idle connection home is
     * a normal window, so the system bars stay visible even when the configured policy hides them
     * for projection; that keeps the home usable next to the vehicle's own system UI.
     */
    connectionActive: Boolean = true,
): HostSystemBarsVisibility =
    when {
        !connectionActive || settingsOpen ->
            HostSystemBarsVisibility(hideTopBar = false, hideBottomBar = false)
        else ->
            HostSystemBarsVisibility(configuredHideTopBar, configuredHideBottomBar)
    }

@Suppress("DEPRECATION")
internal fun preRSystemBarsPlan(
    hideTopBar: Boolean,
    hideBottomBar: Boolean,
): PreRSystemBarsPlan {
    val hideBothBars = hideTopBar && hideBottomBar
    var systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    if (hideTopBar) {
        systemUiVisibility =
            systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_FULLSCREEN
    }
    if (hideBottomBar) {
        systemUiVisibility =
            systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }
    return PreRSystemBarsPlan(
        addedWindowFlags =
            (if (hideTopBar) WindowManager.LayoutParams.FLAG_FULLSCREEN else 0) or
                (if (hideBothBars) WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS else 0),
        clearedWindowFlags =
            (if (hideTopBar) 0 else WindowManager.LayoutParams.FLAG_FULLSCREEN) or
                (if (hideBothBars) 0 else WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS),
        systemUiVisibility = systemUiVisibility,
    )
}

internal object HostSystemBars {
    @Suppress("DEPRECATION")
    fun apply(
        window: Window,
        hideTopBar: Boolean,
        hideBottomBar: Boolean,
        darkBackground: Boolean,
    ) {
        val barColor =
            if (darkBackground) Color.rgb(12, 16, 15) else Color.rgb(244, 247, 245)
        window.statusBarColor = barColor
        window.navigationBarColor = barColor
        WindowCompat.setDecorFitsSystemWindows(window, !(hideTopBar && hideBottomBar))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            val preRPlan = preRSystemBarsPlan(hideTopBar, hideBottomBar)
            window.addFlags(preRPlan.addedWindowFlags)
            window.clearFlags(preRPlan.clearedWindowFlags)
            window.decorView.systemUiVisibility = preRPlan.systemUiVisibility
        }

        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !darkBackground
        controller.isAppearanceLightNavigationBars = !darkBackground
        if (hideTopBar) {
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
        if (hideBottomBar) {
            controller.hide(WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.show(WindowInsetsCompat.Type.navigationBars())
        }
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
}
