package com.geekplay

import com.geekplay.vehicle.DisplaySize

internal data class CarLifeDisplayChange(
    val current: DisplaySize,
    val shouldRestartSession: Boolean,
)

/**
 * Owns CarLife's measured host-display size and rotation renegotiation decision.
 *
 * It deliberately does not restart a session. CarLife cannot update its negotiated orientation in
 * place, so the coordinator consumes [CarLifeDisplayChange] and owns the visible restart policy.
 */
internal class CarLifeDisplayController(
    private val settingsOpen: () -> Boolean,
    private val activeSessionSize: () -> DisplaySize?,
    private val onChanged: (CarLifeDisplayChange) -> Unit,
) {
    var size: DisplaySize? = null
        private set

    fun attach(active: DisplaySize) {
        size = active
    }

    fun measure(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val measured = DisplaySize(width, height)
        val accepted = if (settingsOpen()) size else measured
        if (accepted == null || accepted == size) return

        size = accepted
        onChanged(
            CarLifeDisplayChange(
                current = accepted,
                shouldRestartSession =
                    shouldReconnectCarLifeForDisplayChange(
                        active = activeSessionSize(),
                        measured = accepted,
                    ),
            ),
        )
    }
}
