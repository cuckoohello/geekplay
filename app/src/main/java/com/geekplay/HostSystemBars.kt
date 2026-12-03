package com.geekplay

import android.os.Build
import android.view.View
import android.view.Window
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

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
     * Projection and settings follow the configured visibility. The idle connection home is
     * a normal window, so the system bars stay visible even when the configured policy hides them
     * for projection; that keeps the home usable next to the vehicle's own system UI.
     */
    connectionActive: Boolean = true,
): HostSystemBarsVisibility =
    when {
        settingsOpen -> HostSystemBarsVisibility(configuredHideTopBar, configuredHideBottomBar)
        !connectionActive ->
            HostSystemBarsVisibility(hideTopBar = false, hideBottomBar = false)
        else ->
            HostSystemBarsVisibility(configuredHideTopBar, configuredHideBottomBar)
    }

internal object HostSystemBars {
    fun apply(
        window: Window,
        hideTopBar: Boolean,
        hideBottomBar: Boolean,
    ) {
        WindowCompat.setDecorFitsSystemWindows(window, !(hideTopBar && hideBottomBar))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // These windows enforce edge-to-edge; consume layout insets once at the window boundary.
            val content = window.decorView.findViewById<View>(android.R.id.content)
            var types = WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime()
            if (!hideTopBar) types = types or WindowInsetsCompat.Type.statusBars()
            if (!hideBottomBar) types = types or WindowInsetsCompat.Type.navigationBars()
            ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
                val bounds = insets.getInsets(types)
                view.setPadding(bounds.left, bounds.top, bounds.right, bounds.bottom)
                insets
            }
            ViewCompat.requestApplyInsets(content)
        }
        val controller = WindowInsetsControllerCompat(window, window.decorView)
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
