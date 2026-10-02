package com.shilapi.xcertplay

import com.shilapi.xcertplay.network.WirelessNetworkBlocker
import com.shilapi.xcertplay.network.WirelessNetworkObservation
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostConnectionRequestTest {
    @Test
    fun automaticResumeRequiresFreshReadyEvidence() {
        val request = request()
        val disabled = WirelessNetworkObservation(false, "wifi:1")
        val enabled = WirelessNetworkObservation(true, "wifi:3")

        request.observe(disabled, emptyList())
        request.waitFor(
            WirelessNetworkBlocker.WIFI_DISABLED,
            request.readinessKey(disabled, emptyList()),
        )

        assertFalse(request.mayResume(disabled, emptyList(), manual = false))
        request.observe(enabled, emptyList())
        assertTrue(request.mayResume(enabled, emptyList(), manual = false))

        request.begin(enabled, emptyList())
        request.waitFor(
            WirelessNetworkBlocker.WIFI_DISABLED,
            request.readinessKey(enabled, emptyList()),
        )
        request.observe(enabled, emptyList())
        assertFalse(request.mayResume(enabled, emptyList(), manual = false))
    }

    @Test
    fun manualRetryBypassesOnlyAnUncertainHotspotObservation() {
        val request = request(hotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT)
        val unknown = WirelessNetworkObservation(null, "hotspot:unknown")

        request.observe(unknown, emptyList())
        request.waitFor(
            WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE,
            request.readinessKey(unknown, emptyList()),
        )

        assertFalse(request.mayResume(unknown, emptyList(), manual = false))
        assertTrue(request.mayResume(unknown, emptyList(), manual = true))

        request.blocker = WirelessNetworkBlocker.WIFI_DISABLED
        assertFalse(request.mayResume(unknown, emptyList(), manual = true))
        request.settingsOpen = true
        assertFalse(request.mayResume(unknown, emptyList(), manual = true))
    }

    @Test
    fun permissionAndConfigurationResumeOnlyAfterTheirConditionChanges() {
        val request = request()
        val ready = WirelessNetworkObservation(true, "wifi:3")
        val permission = "android.permission.ACCESS_FINE_LOCATION"

        request.observe(ready, listOf(permission))
        request.waitFor(
            WirelessNetworkBlocker.PERMISSION,
            request.readinessKey(ready, listOf(permission)),
        )
        assertFalse(request.mayResume(ready, listOf(permission), manual = false))

        request.observe(ready, emptyList())
        assertTrue(request.mayResume(ready, emptyList(), manual = false))

        request.waitFor(WirelessNetworkBlocker.CONFIGURATION, null)
        assertFalse(request.mayResume(ready, emptyList(), manual = true))
        request.configRevision++
        assertTrue(request.mayResume(ready, emptyList(), manual = false))
    }

    @Test
    fun beginResetsAttemptStateButKeepsFailedSettingsShortcutHidden() {
        val request = request()
        val ready = WirelessNetworkObservation(true, "wifi:3")
        request.blocker = WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE
        request.retryAt = 123L
        request.retryAttempts = 3
        request.pendingManual = true
        request.resumeAfterCleanup = true
        request.settingsUnavailable = true

        request.begin(ready, emptyList())

        assertNull(request.blocker)
        assertEquals(0L, request.retryAt)
        assertEquals(0, request.retryAttempts)
        assertFalse(request.pendingManual)
        assertFalse(request.resumeAfterCleanup)
        assertTrue(request.settingsUnavailable)
        assertEquals(1, request.generation)
    }

    private fun request(
        hotspotMode: WirelessHotspotMode = WirelessHotspotMode.WIFI_P2P,
    ) = HostConnectionRequest(
        targetAddress = "AA:BB:CC:DD:EE:FF",
        launchMode = CarPlayLaunchMode.WIRELESS,
        hotspotMode = hotspotMode,
    )
}
