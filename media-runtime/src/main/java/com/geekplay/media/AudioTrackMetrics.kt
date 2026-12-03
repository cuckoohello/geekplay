package com.geekplay.media

import android.media.AudioTimestamp
import android.media.AudioTrack

/** Audio-thread-owned accounting shared by both protocols' main-media outputs. */
class AudioTrackMetrics(private val sampleRate: Int, private val bytesPerFrame: Int) {
    private var totalBytesWritten = 0L
    private val playbackHead = FramePosition()
    private val timestampHead = FramePosition()
    private val timestamp = AudioTimestamp()
    private var lastTimestampQueryNs = 0L
    private var latestOutputLatencyMs: Float? = null

    init {
        require(sampleRate > 0)
        require(bytesPerFrame > 0)
    }

    fun written(bytes: Int) {
        require(bytes >= 0)
        totalBytesWritten += bytes
    }

    fun reset() {
        totalBytesWritten = 0L
        playbackHead.reset()
        timestampHead.reset()
        lastTimestampQueryNs = 0L
        latestOutputLatencyMs = null
    }

    fun record(monitor: MediaMetricsMonitor, track: AudioTrack, playbackStarted: Boolean, nowNs: Long = System.nanoTime()) {
        val writtenFrames = totalBytesWritten / bytesPerFrame
        monitor.recordAudioBuffer(
            totalFramesWritten = writtenFrames,
            playbackHeadFrames = playbackHead.update(track.playbackHeadPosition.toLong()),
            sampleRate = sampleRate,
            nowNs = nowNs,
            outputLatencyMs = if (playbackStarted) outputLatencyMs(track, writtenFrames, nowNs) else null,
        )
    }

    private fun outputLatencyMs(track: AudioTrack, writtenFrames: Long, nowNs: Long): Float? {
        if (nowNs - lastTimestampQueryNs < TIMESTAMP_INTERVAL_NS) return latestOutputLatencyMs
        lastTimestampQueryNs = nowNs
        if (!track.getTimestamp(timestamp)) {
            latestOutputLatencyMs = null
            return null
        }
        val timestampFrames = timestampHead.update(timestamp.framePosition)
        val elapsedNs = (nowNs - timestamp.nanoTime).coerceAtLeast(0L)
        val elapsedFrames = (elapsedNs.toDouble() * sampleRate / NANOS_PER_SECOND).toLong()
        val presentedFrames = minOf(writtenFrames, timestampFrames + elapsedFrames)
        return MediaMetricsMonitor.audioLatencyMs(writtenFrames, presentedFrames, sampleRate)
            .also { latestOutputLatencyMs = it }
    }

    private class FramePosition {
        private var wraps = 0L
        private var previousRaw = 0L
        private var previousFrames = 0L

        fun update(position: Long): Long {
            val raw = position and UINT32_MASK
            if (raw < previousRaw && previousRaw - raw > UINT32_HALF_RANGE) wraps++
            previousRaw = raw
            previousFrames = maxOf(previousFrames, wraps * UINT32_MODULUS + raw)
            return previousFrames
        }

        fun reset() {
            wraps = 0L
            previousRaw = 0L
            previousFrames = 0L
        }
    }

    private companion object {
        const val TIMESTAMP_INTERVAL_NS = 200_000_000L
        const val NANOS_PER_SECOND = 1_000_000_000L
        const val UINT32_MASK = 0xffff_ffffL
        const val UINT32_HALF_RANGE = 0x8000_0000L
        const val UINT32_MODULUS = 0x1_0000_0000L
    }
}
