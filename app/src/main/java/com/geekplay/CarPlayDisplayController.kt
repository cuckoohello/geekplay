package com.geekplay

import android.content.Context
import android.os.Handler
import com.geekplay.protocol.carplay.CarPlayAssetPersistence
import com.geekplay.ui.host.HostUiShell
import com.geekplay.vehicle.DisplaySize

internal data class CarPlayDisplayChange(
    val previous: DisplaySize?,
    val current: DisplaySize,
    val shouldReconcile: Boolean,
)

/**
 * Owns measured CarPlay host-display state and debounce.
 *
 * Every accepted size change is reconciled through a new rectangular CarPlay negotiation. The
 * controller deliberately never keeps a square canvas or switches AirPlay view areas in place.
 */
internal class CarPlayDisplayController(
    context: Context,
    private val handler: Handler,
    private val shell: () -> HostUiShell?,
    private val settingsOpen: () -> Boolean,
    private val retryPending: () -> Boolean,
    private val shuttingDown: () -> Boolean,
    private val onChanged: (CarPlayDisplayChange) -> Unit,
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
) {
    private val appContext = context.applicationContext
    private var pending: DisplaySize? = null
    private var onLayoutSettled: (() -> Unit)? = null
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
        val size = pending
        pending = null
        size?.let(::apply)
        val settled = onLayoutSettled
        onLayoutSettled = null
        settled?.invoke()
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
            if (onLayoutSettled == null) handler.removeCallbacks(applyPending)
            return
        }
        if (size == pending) return
        pending = size
        handler.removeCallbacks(applyPending)
        handler.postDelayed(applyPending, debounceMillis)
    }

    /** Coalesces window-inset relayouts before the first protocol size is sent. */
    fun awaitStableLayout(onSettled: () -> Unit) {
        onLayoutSettled = onSettled
        handler.removeCallbacks(applyPending)
        handler.postDelayed(applyPending, debounceMillis)
    }

    fun attach(size: DisplaySize) {
        activeSize = size
        recordMaximum(size)
        shell()?.setVideoGeometry(null)
    }

    fun cancel() {
        pending = null
        onLayoutSettled = null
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
        shell()?.setVideoGeometry(null)
        onChanged(
            CarPlayDisplayChange(
                previous = previous,
                current = accepted,
                shouldReconcile =
                    previous != null &&
                        shouldReconcileDisplayChange(settingsOpen(), retryPending()),
            ),
        )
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
