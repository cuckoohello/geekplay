package com.geekplay

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.protocol.carplay.ui.CarPlayMediaMetricsOverlayView
import com.geekplay.ui.host.HostUiShell
import java.io.Closeable

/**
 * Owns CarPlay's optional media-metrics monitor and its host overlay view.
 *
 * This is deliberately not a generic debug-overlay framework. The monitor is consumed directly by
 * the CarPlay presentation and the rendered axes have CarPlay/AirPlay-specific semantics.
 */
internal class CarPlayMediaMetricsOverlayController(
    context: Context,
    private val shell: () -> HostUiShell?,
    private val enabled: () -> Boolean,
    private val visible: () -> Boolean,
    private val fpsAxisMax: () -> Float,
    private val setPresentationMonitor: (MediaMetricsMonitor?) -> Unit,
) : Closeable {
    private val viewContext = context
    private val fallbackDisplayMetrics = context.resources.displayMetrics
    private var monitor: MediaMetricsMonitor? = null
    private var overlay: CarPlayMediaMetricsOverlayView? = null

    fun update() {
        val target = shell() ?: return
        if (!enabled()) {
            setPresentationMonitor(null)
            overlay?.let(target::removeContentOverlay)
            overlay = null
            monitor = null
            return
        }
        val activeMonitor = monitor ?: MediaMetricsMonitor().also {
            monitor = it
        }
        setPresentationMonitor(activeMonitor)
        val activeOverlay = overlay ?: CarPlayMediaMetricsOverlayView(
            viewContext,
            activeMonitor,
            fpsAxisMax = fpsAxisMax,
        ).also {
            overlay = it
            target.addContentOverlay(
                it,
                layoutParams(target.root.width, target.root.height),
            )
        }
        activeOverlay.visibility = if (visible()) View.VISIBLE else View.GONE
        updateLayout(target.root.width, target.root.height)
    }

    fun updateLayout(screenWidth: Int, screenHeight: Int) {
        val activeOverlay = overlay ?: return
        val desired = layoutParams(screenWidth, screenHeight)
        val current = activeOverlay.layoutParams
        if (current.width != desired.width || current.height != desired.height) {
            activeOverlay.layoutParams = desired
        }
    }

    /**
     * Drops the view reference before [HostUiShell] replacement closes the old shell.
     *
     * The monitor deliberately survives so a running CarPlay presentation keeps one continuous
     * metrics timeline across theme/UI-provider remounts.
     */
    fun prepareForShellReplacement() {
        overlay = null
    }

    fun attachPresentation() {
        setPresentationMonitor(if (enabled()) monitor else null)
    }

    override fun close() {
        setPresentationMonitor(null)
        val target = shell()
        overlay?.let { view -> target?.removeContentOverlay(view) }
        overlay = null
        monitor = null
    }

    private fun layoutParams(
        screenWidth: Int,
        screenHeight: Int,
    ): FrameLayout.LayoutParams {
        val panelWidth =
            (screenWidth.takeIf { it > 0 } ?: fallbackDisplayMetrics.widthPixels) / 3
        val panelHeight =
            (screenHeight.takeIf { it > 0 } ?: fallbackDisplayMetrics.heightPixels) / 3
        return FrameLayout.LayoutParams(
            panelWidth,
            panelHeight,
            Gravity.TOP or Gravity.START,
        )
    }
}
