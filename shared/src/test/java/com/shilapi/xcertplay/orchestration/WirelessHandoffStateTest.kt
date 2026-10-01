package com.shilapi.xcertplay.orchestration

import org.junit.Assert.*
import org.junit.Test

class WirelessHandoffStateTest {
    @Test fun bluetoothLossWithoutAnyWifiEvidenceMustFail() {
        val state = WirelessHandoffState()
        assertFalse(state.mayKeepWifi())
        assertFalse(state.hasLiveWifi())
        assertFalse(state.mayReleaseBluetooth())
    }

    @Test fun activeAirPlaySurvivesWithoutAnOptionalTunnel() {
        for (rendered in listOf(false, true)) {
            val state = WirelessHandoffState()
            val session = Any()
            if (rendered) state.frameRendered(session) else state.sessionActive(session)
            state.handoffRequested(session)
            assertTrue(state.mayKeepWifi())
            assertTrue(state.hasLiveWifi())
            assertFalse(state.mayReleaseBluetooth())
        }
    }

    @Test fun bootstrapReleaseRequiresBothRequestAndReadyTunnelInEitherOrder() {
        for (readyFirst in listOf(false, true)) {
            val state = WirelessHandoffState()
            val session = Any()
            state.tunnelStarted(session)
            assertTrue(state.mayKeepWifi())
            assertFalse(state.hasLiveWifi())
            if (readyFirst) state.tunnelReady(session) else state.handoffRequested(session)
            assertFalse(state.mayReleaseBluetooth())
            if (readyFirst) state.handoffRequested(session) else state.tunnelReady(session)
            assertTrue(state.mayReleaseBluetooth())
            assertTrue(state.hasLiveWifi())
        }
    }

    @Test fun requestAloneOnlyAllowsABoundedHandoffGracePeriod() {
        val state = WirelessHandoffState()
        state.handoffRequested(Any())
        assertTrue(state.mayKeepWifi())
        assertFalse(state.hasLiveWifi())
        assertFalse(state.mayReleaseBluetooth())
    }

    @Test fun staleSessionsCannotSupplyEvidenceOrEndTheCurrentSession() {
        val state = WirelessHandoffState()
        val current = Any()
        val stale = Any()
        assertTrue(state.sessionActive(current))
        assertFalse(state.tunnelReady(stale))
        assertFalse(state.handoffRequested(stale))
        assertFalse(state.sessionEnded(stale))
        assertTrue(state.hasLiveWifi())
        assertFalse(state.mayReleaseBluetooth())
        assertTrue(state.sessionEnded(current))
        assertFalse(state.mayKeepWifi())
        assertFalse(state.frameRendered(current))
        assertFalse(state.tunnelReady(current))
    }
}
