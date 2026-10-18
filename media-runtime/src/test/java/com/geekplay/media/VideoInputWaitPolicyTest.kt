package com.geekplay.media

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoInputWaitPolicyTest {
    @Test
    fun disabledDiagnosticsDoNotLeaveAnExpiredStatsDeadline() {
        assertEquals(
            5_000L,
            videoInputIdleWaitMillis(
                nowNs = 20_000_000_000L,
                statsStartNs = 0L,
                diagnosticLoggingEnabled = false,
            ),
        )
        assertEquals(
            0L,
            videoInputIdleWaitMillis(
                nowNs = 6_000_000_000L,
                statsStartNs = 0L,
                diagnosticLoggingEnabled = true,
            ),
        )
    }
}
