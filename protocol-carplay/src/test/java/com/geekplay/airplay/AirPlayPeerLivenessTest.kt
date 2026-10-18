package com.geekplay.airplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayPeerLivenessTest {
    @Test fun handshakeAndIdleUseLongerGrace() {
        var now = 0L
        val liveness = AirPlayPeerLiveness { now }
        now = seconds(59)
        assertFalse(liveness.isExpired())
        now = seconds(60)
        assertTrue(liveness.isExpired())

        liveness.setStreaming(true)
        liveness.onFeedback()
        now += seconds(5)
        liveness.setStreaming(false)
        now += seconds(59)
        assertFalse(liveness.isExpired())
        now += seconds(1)
        assertTrue(liveness.isExpired())
    }

    @Test fun controlFeedbackKeepsStaticVideoAliveThenDetectsMissingPeer() {
        var now = 0L
        val liveness = AirPlayPeerLiveness { now }
        liveness.setStreaming(true)
        repeat(100) {
            now += seconds(2)
            liveness.onFeedback()
            assertFalse(liveness.isExpired())
        }
        now += seconds(9)
        assertFalse(liveness.isExpired())
        now += seconds(1)
        assertTrue(liveness.isExpired())
    }

    @Test fun slowerFeedbackCadenceExtendsDeadlineWithinBound() {
        var now = 0L
        val liveness = AirPlayPeerLiveness { now }
        liveness.setStreaming(true)
        liveness.onFeedback()
        now = seconds(5)
        liveness.onFeedback()
        now = seconds(29)
        assertFalse(liveness.isExpired())
        now = seconds(30)
        assertTrue(liveness.isExpired())

        now = seconds(200)
        liveness.onFeedback()
        now += seconds(59)
        assertFalse(liveness.isExpired())
        now += seconds(1)
        assertTrue(liveness.isExpired())
    }

    @Test fun peerKeepaliveRefreshesDeadlineWithoutVideoOrFeedback() {
        var now = 0L
        val liveness = AirPlayPeerLiveness { now }
        liveness.setStreaming(true)
        liveness.onFeedback()
        repeat(20) {
            now += seconds(8)
            liveness.onActivity()
            assertFalse(liveness.isExpired())
        }
        now += seconds(10)
        assertTrue(liveness.isExpired())
    }

    private fun seconds(value: Long) = value * 1_000_000_000L
}
