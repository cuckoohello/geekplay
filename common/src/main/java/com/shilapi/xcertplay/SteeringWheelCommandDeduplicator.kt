package com.shilapi.xcertplay

import android.os.SystemClock

internal class SteeringWheelCommandDeduplicator(
    private val duplicateWindowMillis: Long = DEFAULT_DUPLICATE_WINDOW_MILLIS,
    private val nowMillis: () -> Long = SystemClock::uptimeMillis,
) {
    private var lastCommand: SteeringWheelCommand? = null
    private var lastSource: String? = null
    private var lastCommandAtMillis: Long? = null

    init {
        require(duplicateWindowMillis >= 0) {
            "Steering-wheel deduplication window must not be negative"
        }
    }

    @Synchronized
    fun shouldDispatch(command: SteeringWheelCommand, source: String): Boolean {
        val now = nowMillis()
        val previous = lastCommandAtMillis
        val duplicate =
            command == lastCommand &&
                previous != null &&
                now - previous in 0..duplicateWindowMillis &&
                (
                    command == SteeringWheelCommand.PLAY_PAUSE ||
                        source != lastSource
                    )
        if (duplicate) {
            return false
        }
        lastCommand = command
        lastSource = source
        lastCommandAtMillis = now
        return true
    }

    @Synchronized
    fun reset(command: SteeringWheelCommand) {
        if (command != lastCommand) return
        lastCommand = null
        lastSource = null
        lastCommandAtMillis = null
    }

    companion object {
        const val DEFAULT_DUPLICATE_WINDOW_MILLIS = 1_000L
    }
}
