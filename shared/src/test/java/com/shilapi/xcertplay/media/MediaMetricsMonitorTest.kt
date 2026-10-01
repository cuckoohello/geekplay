package com.shilapi.xcertplay.media

import org.junit.Assert.*
import org.junit.Test

class MediaMetricsMonitorTest {
    @Test fun averagesOnlyRecentLocalFramesAndRejectsInvalidClockDomains() {
        val monitor = MediaMetricsMonitor()
        assertEquals(0f, monitor.snapshot(10L).fps, 0f)
        monitor.recordVideoFrameRendered(1_000_000_000, 1_010_000_000)
        monitor.recordVideoFrameRendered(1_000_000_000, 1_030_000_000)
        monitor.recordVideoFrameRendered(10, 9)
        monitor.recordVideoFrameRendered(1, 9_000_000_000)
        val snapshot = monitor.snapshot(2_000_000_000)
        assertEquals(2f, snapshot.fps, 0f)
        assertEquals(20f, snapshot.videoLatencyMs, 0f)
        assertEquals(30f, snapshot.maxVideoLatencyMs, 0f)
        assertEquals(0f, monitor.snapshot(3_000_000_000).fps, 0f)
    }

    @Test fun reportsBufferedPcmAndOptionalHardwareEstimateIndependently() {
        val monitor = MediaMetricsMonitor()
        monitor.recordAudioBuffer(9600, 4800, 48000, 2_000_000_000, 80f)
        monitor.recordAudioBuffer(4800, 4800, 48000, 2_100_000_000, Float.NaN)
        val snapshot = monitor.snapshot(2_200_000_000)
        assertEquals(50f, snapshot.audioLatencyMs, 0.001f)
        assertEquals(80f, snapshot.audioOutputLatencyMs!!, 0.001f)
        assertEquals(0f, MediaMetricsMonitor.audioLatencyMs(1, 2, 48000), 0f)
        assertEquals(0f, MediaMetricsMonitor.audioLatencyMs(2, 1, 0), 0f)
        assertNull(monitor.snapshot(4_000_000_000).audioOutputLatencyMs)
    }

    @Test fun disablingClearsHistoryAndBoundedRingsRetainOnlyRecentSamples() {
        val monitor = MediaMetricsMonitor(chartSampleCapacity = 2, eventCapacity = 2)
        repeat(3) {
            val now = 2_000_000_000L + it * 10_000_000
            monitor.recordVideoFrameRendered(now - 1_000_000, now)
            monitor.snapshot(now)
        }
        assertEquals(2f, monitor.snapshot(2_100_000_000).fps, 0f)
        assertEquals(2, monitor.snapshot(2_100_000_000).samples.size)
        monitor.setEnabled(false)
        monitor.recordVideoFrameRendered(3_000_000_000, 3_001_000_000)
        assertTrue(monitor.snapshot(3_002_000_000).samples.isEmpty())
        monitor.setEnabled(true)
        assertEquals(0f, monitor.snapshot(3_002_000_000).fps, 0f)
        assertEquals(0f, monitor.snapshot(3_002_000_000).maxVideoLatencyMs, 0f)
    }

    @Test fun playbackCounterUnwrapsAndClampsSmallRegressions() {
        val head = PlaybackHeadPosition()
        assertEquals(0xffff_fffeL, head.update(-2))
        assertEquals(0xffff_fffeL, head.update(-3))
        assertEquals(0x1_0000_0001L, head.update(1))
        assertEquals(0x1_0000_0002L, head.update(2))
    }

    @Test fun playbackTimelineIncludesWriteErrorsDropsAndWindowReset() {
        var now = 0L
        val stats = AudioPlaybackStats { now }
        stats.received(true)
        now = 50_000_000L
        stats.received(false)
        stats.written(100, 100, 20_000_000)
        stats.written(100, 50, 5_000_000)
        stats.written(100, 0, 0)
        stats.written(100, -6, 0)
        assertNull(stats.summary())
        now = 5_000_000_000L
        val line = stats.summary()!!
        for (field in listOf(
            "rx=2 dropped=1", "maxGapMs=50", "writtenBytes=150",
            "maxWriteMs=20", "writeErrors=1", "lastWriteError=-6",
            "zeroWrites=1", "partialWrites=1",
        )) assertTrue("$field missing from $line", line.contains(field))
        val reset = stats.summary(true)!!
        assertTrue(reset.contains("rx=0 dropped=0"))
        assertTrue(reset.contains("writeErrors=0 lastWriteError=none"))
    }
}
