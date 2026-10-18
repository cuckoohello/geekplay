package com.geekplay

import android.content.Context
import android.os.Handler
import com.geekplay.media.host.HostDisplayUpdatePresentation
import com.geekplay.protocol.carplay.CarPlayAssetPersistence
import com.geekplay.protocol.carplay.CarPlayRotationLayout
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostVideoGeometry
import com.geekplay.vehicle.DisplaySize

internal data class CarPlayDisplayChange(
    val previous: DisplaySize?,
    val current: DisplaySize,
    val rotationApplied: Boolean,
    val shouldReconcile: Boolean,
)

/**
 * Owns measured CarPlay host-display state, debounce and in-place view-area updates.
 *
 * It does not start or reconcile sessions. The coordinator consumes [CarPlayDisplayChange] and
 * keeps protocol-session ownership and user-visible stage policy.
 */
internal class CarPlayDisplayController(
    context: Context,
    private val handler: Handler,
    private val shell: () -> HostUiShell?,
    private val displayPresentation: () -> HostDisplayUpdatePresentation?,
    private val rotationLayout: () -> CarPlayRotationLayout?,
    private val settingsOpen: () -> Boolean,
    private val retryPending: () -> Boolean,
    private val shuttingDown: () -> Boolean,
    private val onChanged: (CarPlayDisplayChange) -> Unit,
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
) {
    private val appContext = context.applicationContext
    private var pending: DisplaySize? = null
    private var maximumWidthPixels = 0
    private var maximumHeightPixels = 0

    var activeSize: DisplaySize? = null
        private set

    val maximumSize: DisplaySize?
        get() =
            if (maximumWidthPixels > 0 && maximumHeightPixels > 0) {
                DisplaySize(maximumWidthPixels, maximumHeightPixels)
            } else {
                null
            }

    private val applyPending = Runnable {
        val size = pending ?: return@Runnable
        pending = null
        apply(size)
    }

    init {
        CarPlayAssetPersistence.loadMaximumDetectedDisplay(appContext).let { (width, height) ->
            maximumWidthPixels = width
            maximumHeightPixels = height
        }
    }

    fun schedule(width: Int, height: Int) {
        if (width <= 0 || height <= 0 || shuttingDown()) return
        val size = DisplaySize(width, height)
        if (size == activeSize) {
            pending = null
            handler.removeCallbacks(applyPending)
            return
        }
        if (size == pending) return
        pending = size
        handler.removeCallbacks(applyPending)
        val canReuseCanvas = rotationLayout()?.supportsWindow(size) == true
        handler.postDelayed(
            applyPending,
            if (canReuseCanvas) 0L else debounceMillis,
        )
    }

    fun attach(size: DisplaySize, layout: CarPlayRotationLayout?) {
        activeSize = size
        recordMaximum(size)
        applyGeometry(layout, size)
    }

    fun applyGeometry(layout: CarPlayRotationLayout?, window: DisplaySize?) {
        val target = shell() ?: return
        if (layout == null || window == null) {
            target.setVideoGeometry(null)
            return
        }
        val area = layout.area(layout.viewAreaIndex(window))
        target.setVideoGeometry(
            HostVideoGeometry(
                canvasWidth = layout.canvasSide,
                canvasHeight = layout.canvasSide,
                areaLeft = 0,
                areaTop = 0,
                areaWidth = area.widthPixels,
                areaHeight = area.heightPixels,
            ),
        )
    }

    fun cancel() {
        pending = null
        handler.removeCallbacks(applyPending)
    }

    private fun apply(measured: DisplaySize) {
        val accepted = selectProjectionDisplaySize(
            current = activeSize,
            measured = measured,
            settingsOpen = settingsOpen(),
        ) ?: return
        if (shuttingDown() || accepted == activeSize) return
        val previous = activeSize
        activeSize = accepted
        recordMaximum(accepted)
        val rotationApplied =
            previous != null && applyRotationWithoutReconnect(previous, accepted)
        onChanged(
            CarPlayDisplayChange(
                previous = previous,
                current = accepted,
                rotationApplied = rotationApplied,
                shouldReconcile =
                    previous != null &&
                        !retryPending() &&
                        !rotationApplied &&
                        shouldReconcileDisplayChange(settingsOpen(), retryPending()),
            ),
        )
    }

    private fun applyRotationWithoutReconnect(
        previous: DisplaySize,
        current: DisplaySize,
    ): Boolean {
        val previousLandscape = previous.widthPixels >= previous.heightPixels
        val currentLandscape = current.widthPixels >= current.heightPixels
        if (previousLandscape == currentLandscape) return false
        val layout = rotationLayout() ?: return false
        if (displayPresentation()?.updateDisplay(current) != true) return false
        applyGeometry(layout, current)
        return true
    }

    private fun recordMaximum(size: DisplaySize) {
        val width = maxOf(maximumWidthPixels, size.widthPixels)
        val height = maxOf(maximumHeightPixels, size.heightPixels)
        if (width == maximumWidthPixels && height == maximumHeightPixels) return
        maximumWidthPixels = width
        maximumHeightPixels = height
        CarPlayAssetPersistence.saveMaximumDetectedDisplay(appContext, width, height)
    }

    private companion object {
        const val DEFAULT_DEBOUNCE_MILLIS = 500L
    }
}
