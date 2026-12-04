package com.geekplay

import android.app.Activity
import android.graphics.Point
import android.os.Build
import android.view.View
import android.view.Window
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.geekplay.vehicle.DisplaySize

internal data class HostSystemBarsVisibility(
    val hideTopBar: Boolean,
    val hideBottomBar: Boolean,
) {
    fun retainedInsetsTypes(): Int {
        var types = WindowInsetsCompat.Type.displayCutout()
        if (!hideTopBar) types = types or WindowInsetsCompat.Type.statusBars()
        if (!hideBottomBar) types = types or WindowInsetsCompat.Type.navigationBars()
        return types
    }
}

internal fun resolveHostSystemBarsVisibility(
    projectionVisible: Boolean,
    configuredHideTopBar: Boolean,
    configuredHideBottomBar: Boolean,
): HostSystemBarsVisibility =
    HostSystemBarsVisibility(
        hideTopBar = projectionVisible && configuredHideTopBar,
        hideBottomBar = projectionVisible && configuredHideBottomBar,
    )

/** Uses the window's stable insets, not the dimensions of the current host page. */
internal fun resolveProjectionDisplaySize(
    window: DisplaySize,
    measured: DisplaySize,
    insets: WindowInsetsCompat?,
    bars: HostSystemBarsVisibility,
): DisplaySize {
    if (insets == null) {
        return if (bars.hideTopBar && bars.hideBottomBar) window else measured
    }
    return insetProjectionDisplaySize(window, measured, insets.getInsetsIgnoringVisibility(bars.retainedInsetsTypes()))
}

private fun insetProjectionDisplaySize(window: DisplaySize, measured: DisplaySize, retained: Insets): DisplaySize {
    val width = window.widthPixels - retained.left - retained.right
    val height = window.heightPixels - retained.top - retained.bottom
    return if (width > 0 && height > 0) DisplaySize(width, height) else measured
}

@Suppress("DEPRECATION")
internal fun resolveLegacyProjectionDisplaySize(
    display: DisplaySize,
    availableDisplay: DisplaySize,
    measured: DisplaySize,
    insets: WindowInsetsCompat?,
    bars: HostSystemBarsVisibility,
): DisplaySize {
    if (!bars.hideBottomBar) return if (bars.hideTopBar) availableDisplay else measured
    if (insets == null) return if (bars.hideTopBar) display else measured
    val cutout = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout())
    // Legacy stable insets can report a status bar even when the typed inset is absent.
    val top = if (bars.hideTopBar) cutout.top else maxOf(cutout.top, insets.stableInsetTop)
    return insetProjectionDisplaySize(display, measured, Insets.of(cutout.left, top, cutout.right, cutout.bottom))
}

internal object HostSystemBars {
    @Suppress("DEPRECATION")
    fun projectionDisplaySize(
        activity: Activity,
        measured: DisplaySize,
        bars: HostSystemBarsVisibility,
    ): DisplaySize {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = activity.windowManager.currentWindowMetrics
            val bounds = metrics.bounds
            if (bounds.width() <= 0 || bounds.height() <= 0) return measured
            return resolveProjectionDisplaySize(
                DisplaySize(bounds.width(), bounds.height()),
                measured,
                WindowInsetsCompat.toWindowInsetsCompat(metrics.windowInsets),
                bars,
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity.isInMultiWindowMode) return measured
        // On older Android, a visible navigation bar can constrain even the decor view.
        val display = activity.windowManager.defaultDisplay
        val real = Point().also(display::getRealSize)
        val available = Point().also(display::getSize)
        if (real.x <= 0 || real.y <= 0 || available.x <= 0 || available.y <= 0) return measured
        return resolveLegacyProjectionDisplaySize(
            DisplaySize(real.x, real.y),
            DisplaySize(available.x, available.y),
            measured,
            ViewCompat.getRootWindowInsets(activity.window.decorView),
            bars,
        )
    }

    fun apply(
        window: Window,
        hideTopBar: Boolean,
        hideBottomBar: Boolean,
    ) {
        WindowCompat.setDecorFitsSystemWindows(window, !(hideTopBar && hideBottomBar))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // These windows enforce edge-to-edge; consume layout insets once at the window boundary.
            val content = window.decorView.findViewById<View>(android.R.id.content)
            val types = HostSystemBarsVisibility(hideTopBar, hideBottomBar).retainedInsetsTypes() or
                WindowInsetsCompat.Type.ime()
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
