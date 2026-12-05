package com.geekplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecentVideoFramesTest {
    @Test
    fun reportsACompleteOneSecondWindowWithoutDependingOnDebugMetrics() {
        val window = RecentVideoFrames()
        assertNull(window.countInLastSecond(0))
        window.record(0)
        window.record(500_000_000)
        assertNull(window.countInLastSecond(999_999_999))
        assertEquals(1, window.countInLastSecond(1_000_000_000))
        assertEquals(0, window.countInLastSecond(1_500_000_000))
    }
}
