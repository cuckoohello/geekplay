package com.geekplay.media

import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28])
@Suppress("DEPRECATION")
class AudioTrackMetricsTest {
    @Test
    fun bufferAndTimestampLatencyUseTheSameMainMediaFrameAccounting() {
        val track = ReportingTrack().apply {
            head = 480
            timestampFrames = 576
            timestampNs = 2_000_000_000L
        }
        val metrics = AudioTrackMetrics(48_000, 4)
        val monitor = MediaMetricsMonitor()
        try {
            metrics.written(960 * 4)
            metrics.record(monitor, track, true, 2_000_000_000L)
            val snapshot = monitor.snapshot(2_000_000_000L)
            assertEquals(10f, snapshot.audioLatencyMs, 0.001f)
            assertEquals(8f, requireNotNull(snapshot.audioOutputLatencyMs), 0.001f)
            metrics.record(monitor, track, true, 2_050_000_000L)
            assertEquals(1, track.timestampQueries)
        } finally { track.release() }
    }

    @Test
    fun missingTimestampAndPrebufferingDoNotInventAnOutputEstimate() {
        val track = ReportingTrack().apply { timestampAvailable = false }
        val metrics = AudioTrackMetrics(48_000, 4)
        val monitor = MediaMetricsMonitor()
        try {
            metrics.written(480 * 4)
            metrics.record(monitor, track, false, 2_000_000_000L)
            assertEquals(0, track.timestampQueries)
            assertNull(monitor.snapshot(2_000_000_000L).audioOutputLatencyMs)
            metrics.record(monitor, track, true, 4_000_000_000L)
            assertEquals(1, track.timestampQueries)
            assertEquals(10f, monitor.snapshot(4_000_000_000L).audioLatencyMs, 0.001f)
            assertNull(monitor.snapshot(4_000_000_000L).audioOutputLatencyMs)
        } finally { track.release() }
    }

    @Test
    fun playbackHeadWrapAndFlushResetKeepTheBufferedDurationCorrect() {
        val track = ReportingTrack().apply { timestampAvailable = false }
        val metrics = AudioTrackMetrics(48_000, 4)
        val monitor = MediaMetricsMonitor()
        try {
            var bytes = (0x1_0000_0000L + 480) * 4
            while (bytes > 0) {
                val chunk = minOf(bytes, Int.MAX_VALUE.toLong()).toInt()
                metrics.written(chunk)
                bytes -= chunk
            }
            track.head = 0xffff_ff00L.toInt()
            metrics.record(monitor, track, true, 2_000_000_000L)
            track.head = 240
            metrics.record(monitor, track, true, 4_000_000_000L)
            assertEquals(5f, monitor.snapshot(4_000_000_000L).audioLatencyMs, 0.001f)
            metrics.reset()
            metrics.written(480 * 4)
            track.head = 0
            metrics.record(monitor, track, false, 6_000_000_000L)
            assertEquals(10f, monitor.snapshot(6_000_000_000L).audioLatencyMs, 0.001f)
        } finally { track.release() }
    }

    private class ReportingTrack : AudioTrack(AudioManager.STREAM_MUSIC, 48_000,
        AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT, 16_384, MODE_STREAM) {
        var head = 0
        var timestampAvailable = true
        var timestampFrames = 0L
        var timestampNs = 0L
        var timestampQueries = 0
        override fun getPlaybackHeadPosition() = head
        override fun getTimestamp(timestamp: AudioTimestamp): Boolean {
            timestampQueries++
            timestamp.framePosition = timestampFrames
            timestamp.nanoTime = timestampNs
            return timestampAvailable
        }
    }
}
