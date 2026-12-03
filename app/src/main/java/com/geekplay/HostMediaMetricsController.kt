package com.geekplay

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.ui.host.HostMediaMetricsOverlayView
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostDraggableOverlay
import java.io.Closeable

/**
 * Owns the current host's optional media-metrics monitor and overlay for either protocol.
 * Protocol presentations only attach the monitor to their media path.
 */
internal class HostMediaMetricsController(
    context: Context,
    private val shell: () -> HostUiShell?,
    private val enabled: () -> Boolean,
    private val fpsAxisMax: () -> Float,
    private val setPresentationMonitor: (MediaMetricsMonitor?) -> Unit,
) : Closeable {
    private val viewContext = context
    private val fallbackDisplayMetrics = context.resources.displayMetrics
    private var monitor: MediaMetricsMonitor? = null
    private var overlay: HostDraggableOverlay? = null
    private var collapsed = false

    fun update(visible: Boolean) {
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
        val activeOverlay = overlay ?: HostDraggableOverlay(viewContext).also {
            overlay = it
            val metrics = HostMediaMetricsOverlayView(viewContext, { activeMonitor.snapshot() }, fpsAxisMax).apply {
                this.collapsed = this@HostMediaMetricsController.collapsed
                isClickable = false
                isFocusable = false
            }
            it.contentDescription = metrics.contentDescription
            it.addView(metrics, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            it.setOnClickListener { view ->
                collapsed = !collapsed
                metrics.collapsed = collapsed
                view.contentDescription = metrics.contentDescription
                shell()?.root?.let { root -> updateLayout(root.width, root.height) }
            }
            target.addContentOverlay(
                it,
                layoutParams(target.root.width, target.root.height),
            )
        }
        activeOverlay.visibility = if (visible) View.VISIBLE else View.GONE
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
     * The monitor deliberately survives so a running projection keeps one continuous
     * metrics timeline across theme remounts.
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
            if (collapsed) (96 * fallbackDisplayMetrics.density).toInt() else panelWidth,
            if (collapsed) (48 * fallbackDisplayMetrics.density).toInt() else panelHeight,
            Gravity.TOP or Gravity.START,
        )
    }
}
