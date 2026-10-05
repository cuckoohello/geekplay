package com.shilapi.xcertplay

import android.view.Window
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal data class ProjectionSystemBarPolicy(
    val hideStatusBar: Boolean,
    val hideNavigationBar: Boolean,
    val decorFitsSystemWindows: Boolean,
)

internal fun projectionSystemBarPolicy(
    hideTopBar: Boolean,
    hideBottomBar: Boolean,
): ProjectionSystemBarPolicy = ProjectionSystemBarPolicy(
    hideStatusBar = hideTopBar,
    hideNavigationBar = hideBottomBar,
    decorFitsSystemWindows = !(hideTopBar && hideBottomBar),
)

internal fun applyProjectionSystemBars(
    window: Window,
    hideTopBar: Boolean,
    hideBottomBar: Boolean,
    visibleBarColor: Int,
) {
    val policy = projectionSystemBarPolicy(hideTopBar, hideBottomBar)
    WindowCompat.setDecorFitsSystemWindows(window, policy.decorFitsSystemWindows)
    window.statusBarColor = visibleBarColor
    window.navigationBarColor = visibleBarColor
    WindowInsetsControllerCompat(window, window.decorView).apply {
        if (policy.hideStatusBar) hide(WindowInsetsCompat.Type.statusBars())
        else show(WindowInsetsCompat.Type.statusBars())
        if (policy.hideNavigationBar) hide(WindowInsetsCompat.Type.navigationBars())
        else show(WindowInsetsCompat.Type.navigationBars())
        systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
}
