package com.geekplay

import com.geekplay.ui.host.HostDisplayRecoveryStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostDisplayRecoveryTest {
    @Test
    fun aReadyStreamAndAnOldFrameDoNotDismissRecovery() {
        val recovery = HostDisplayRecovery { 100L }
        recovery.start()
        assertEquals(HostDisplayRecoveryStage.RECONNECTING, recovery.stage)
        recovery.observe(connectionFailed = false, streamReady = true, firstFrameAt = 99L)
        assertEquals(HostDisplayRecoveryStage.WAITING_FOR_FRAME, recovery.stage)
        recovery.observe(connectionFailed = false, streamReady = true, firstFrameAt = 101L)
        assertNull(recovery.stage)
    }

    @Test
    fun aMissingFrameTimesOutAndAnExplicitRetryStartsFresh() {
        var now = 100L
        val recovery = HostDisplayRecovery { now }
        recovery.start()
        recovery.observe(connectionFailed = false, streamReady = true, firstFrameAt = null)
        now += 15_000_000_000L
        recovery.observe(connectionFailed = false, streamReady = true, firstFrameAt = null)
        assertEquals(HostDisplayRecoveryStage.FAILED, recovery.stage)
        assertEquals(HostDisplayRecovery.Failure.FRAME_TIMEOUT, recovery.failure)
        recovery.start()
        recovery.observe(connectionFailed = true, streamReady = false, firstFrameAt = null)
        assertEquals(HostDisplayRecovery.Failure.CONNECTION, recovery.failure)
        recovery.clear()
        assertNull(recovery.stage)
        assertNull(recovery.failure)
    }

    @Test
    fun reconnectingAllowsTheWirelessFallbackButStillHasAnExit() {
        var now = 0L
        val recovery = HostDisplayRecovery { now }
        recovery.start()
        now = 46_000_000_000L
        recovery.observe(connectionFailed = false, streamReady = false, firstFrameAt = null)
        assertEquals(HostDisplayRecoveryStage.RECONNECTING, recovery.stage)
        now = 90_000_000_000L
        recovery.observe(connectionFailed = false, streamReady = false, firstFrameAt = null)
        assertEquals(HostDisplayRecovery.Failure.CONNECTION_TIMEOUT, recovery.failure)
    }
}
