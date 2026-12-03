package com.geekplay

import android.content.Context
import android.util.Log
import com.geekplay.media.MicrophoneLevelMonitor
import java.io.Closeable

internal data class HostMicrophoneTestState(
    val running: Boolean = false,
    val peakPercent: Int = 0,
    val failed: Boolean = false,
)

internal interface HostMicrophoneMonitor : Closeable {
    fun start(): Boolean
}

/**
 * Owns the shared settings microphone recorder and its asynchronous result state.
 *
 * Permission requests remain in HostStore. This component does not own
 * a projection session, settings persistence or UI navigation.
 */
internal class HostMicrophoneTest(
    context: Context,
    private val gainPercent: () -> Int,
    private val isActive: () -> Boolean,
    private val onChanged: (HostMicrophoneTestState) -> Unit,
    private val monitorFactory: (
        gainPercent: () -> Int,
        onPeakPercent: (Int) -> Unit,
        onStopped: (Throwable?) -> Unit,
    ) -> HostMicrophoneMonitor = { gain, onPeak, onStopped ->
        AndroidHostMicrophoneMonitor(context, gain, onPeak, onStopped)
    },
) : Closeable {
    var state = HostMicrophoneTestState()
        private set

    private var monitor: HostMicrophoneMonitor? = null

    fun start() {
        if (monitor != null || !isActive()) return
        lateinit var next: HostMicrophoneMonitor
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
                update(HostMicrophoneTestState(failed = error != null))
            },
        )
        monitor = next
        update(HostMicrophoneTestState(running = true))
        if (!next.start()) {
            if (monitor === next) monitor = null
            update(HostMicrophoneTestState(failed = true))
        }
    }

    fun stop() {
        val active = monitor
        monitor = null
        active?.close()
        update(HostMicrophoneTestState())
    }

    override fun close() = stop()

    private fun update(next: HostMicrophoneTestState) {
        if (state == next) return
        state = next
        onChanged(next)
    }

    private companion object {
        const val TAG = "HostMicrophoneTest"
        const val PEAK_RENDER_STEP = 2
    }
}

private class AndroidHostMicrophoneMonitor(
    context: Context,
    gainPercent: () -> Int,
    onPeakPercent: (Int) -> Unit,
    onStopped: (Throwable?) -> Unit,
) : HostMicrophoneMonitor {
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val delegate = MicrophoneLevelMonitor(
        context = context,
        gainPercent = gainPercent,
        onPeakPercent = { peak -> handler.post { onPeakPercent(peak) } },
        onStopped = { error -> handler.post { onStopped(error) } },
    )

    override fun start(): Boolean = delegate.start()

    override fun close() = delegate.close()
}
