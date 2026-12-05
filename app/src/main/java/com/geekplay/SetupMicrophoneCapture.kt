package com.geekplay

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.geekplay.media.MICROPHONE_CAPTURE_RATE_HZ
import com.geekplay.media.MicrophoneLevelMonitor
import java.io.ByteArrayOutputStream
import java.io.Closeable

/** Holds one short PCM preview in memory; none of it is written to disk or to diagnostics. */
internal class SetupMicrophoneCapture(
    private val context: Context,
    private val onLevel: (Int) -> Unit,
    private val onFinished: (ByteArray?) -> Unit,
) : Closeable {
    private val handler = Handler(Looper.getMainLooper())
    private var monitor: MicrophoneLevelMonitor? = null

    val recording: Boolean get() = monitor != null

    fun start() {
        if (recording) return
        val audio = ByteArrayOutputStream(PREVIEW_BYTES)
        lateinit var capture: MicrophoneLevelMonitor
        capture = MicrophoneLevelMonitor(context, { 100 },
            onPeakPercent = { peak -> handler.post { if (monitor === capture) onLevel(peak) } },
            onStopped = { failure ->
                handler.post {
                    if (monitor !== capture) return@post
                    monitor = null
                    onFinished(if (failure == null && audio.size() > 0) audio.toByteArray() else null)
                }
            },
            onPcm = { bytes, count ->
                audio.write(bytes, 0, minOf(count and -2, PREVIEW_BYTES - audio.size()))
                audio.size() < PREVIEW_BYTES
            },
        )
        monitor = capture
        capture.start()
    }

    fun finish() = monitor?.close()

    override fun close() {
        val previous = monitor
        monitor = null
        previous?.close()
    }

    private companion object {
        const val PREVIEW_BYTES = 5 * MICROPHONE_CAPTURE_RATE_HZ * 2
    }
}
