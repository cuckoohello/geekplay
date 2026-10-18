package com.geekplay

import android.content.Context
import android.util.Log
import com.geekplay.media.MicrophoneLevelMonitor
import java.io.Closeable

internal data class CarPlayMicrophoneTestState(
    val running: Boolean = false,
    val peakPercent: Int = 0,
    val failed: Boolean = false,
)

internal interface CarPlayMicrophoneMonitor : Closeable {
    fun start(): Boolean
}

/**
 * Owns the CarPlay settings microphone recorder and its asynchronous result state.
 *
 * Permission requests remain in the CarPlay prerequisite controller. This component does not own
 * a projection session, settings persistence or UI navigation.
 */
internal class CarPlayMicrophoneTest(
    context: Context,
    private val gainPercent: () -> Int,
    private val isActive: () -> Boolean,
    private val onChanged: (CarPlayMicrophoneTestState) -> Unit,
    private val monitorFactory: (
        gainPercent: () -> Int,
        onPeakPercent: (Int) -> Unit,
        onStopped: (Throwable?) -> Unit,
    ) -> CarPlayMicrophoneMonitor = { gain, onPeak, onStopped ->
        AndroidCarPlayMicrophoneMonitor(context, gain, onPeak, onStopped)
    },
) : Closeable {
    var state = CarPlayMicrophoneTestState()
        private set

    private var monitor: CarPlayMicrophoneMonitor? = null

    fun start() {
        if (monitor != null || !isActive()) return
        lateinit var next: CarPlayMicrophoneMonitor
        next = monitorFactory(
            gainPercent,
            { peak ->
                if (monitor === next && isActive() &&
                    kotlin.math.abs(state.peakPercent - peak) >= PEAK_RENDER_STEP
                ) {
                    update(state.copy(peakPercent = peak))
                }
            },
            { error ->
                if (monitor !== next) return@monitorFactory
                monitor = null
                if (error != null) Log.e(TAG, "microphone gain test failed", error)
                update(CarPlayMicrophoneTestState(failed = error != null))
            },
        )
        monitor = next
        update(CarPlayMicrophoneTestState(running = true))
        if (!next.start()) {
            if (monitor === next) monitor = null
            update(CarPlayMicrophoneTestState(failed = true))
        }
    }

    fun stop() {
        val active = monitor
        monitor = null
        active?.close()
        update(CarPlayMicrophoneTestState())
    }

    override fun close() = stop()

    private fun update(next: CarPlayMicrophoneTestState) {
        if (state == next) return
        state = next
        onChanged(next)
    }

    private companion object {
        const val TAG = "CarPlayMicrophoneTest"
        const val PEAK_RENDER_STEP = 2
    }
}

private class AndroidCarPlayMicrophoneMonitor(
    context: Context,
    gainPercent: () -> Int,
    onPeakPercent: (Int) -> Unit,
    onStopped: (Throwable?) -> Unit,
) : CarPlayMicrophoneMonitor {
    private val delegate = MicrophoneLevelMonitor(
        context = context,
        gainPercent = gainPercent,
        onPeakPercent = onPeakPercent,
        onStopped = onStopped,
    )

    override fun start(): Boolean = delegate.start()

    override fun close() = delegate.close()
}
