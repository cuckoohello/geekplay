package com.geekplay

import com.geekplay.configuration.ManualHotspotBand
import com.geekplay.configuration.ManualHotspotSecurity
import com.geekplay.configuration.ManualHotspotValidationError
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.platform.android.network.HeadUnitWifiBand
import com.geekplay.platform.android.network.HeadUnitWifiCredentials
import com.geekplay.platform.android.network.HeadUnitWifiSecurity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostNetworkPolicyTest {
    private val hotspot = ProjectionNetworkSettings(wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT)

    @Test
    fun systemHotspotIgnoresStoredManualCredentials() {
        val policy = HostNetworkPolicy(HeadUnitNetworkMode.SYSTEM_HOTSPOT, apiLevel = 22)
        val settings = hotspot.copy(manualHotspotSsid = "Old hotspot", manualHotspotChannel = -1)
        assertNull(policy.validationError(settings))
        assertEquals(HeadUnitNetworkRequest(HeadUnitNetworkMode.SYSTEM_HOTSPOT), policy.request(settings))
    }

    @Test
    fun manualHotspotRequiresAndPreservesTheSharedConfiguration() {
        val policy = HostNetworkPolicy(apiLevel = 22)
        assertEquals(ManualHotspotValidationError.SSID_REQUIRED, policy.validationError(hotspot))
        assertNull(policy.request(hotspot))
        val configured = hotspot.copy(
            manualHotspotSsid = "Head unit",
            manualHotspotPassphrase = "password",
            manualHotspotSecurity = ManualHotspotSecurity.WPA2,
            manualHotspotBand = ManualHotspotBand.GHZ_5,
            manualHotspotChannel = 149,
        )
        assertEquals(
            HeadUnitNetworkRequest(
                HeadUnitNetworkMode.MANUAL_HOTSPOT,
                HeadUnitWifiCredentials("Head unit", "password", HeadUnitWifiSecurity.WPA2),
                HeadUnitWifiBand.GHZ_5,
                149,
            ),
            policy.request(configured),
        )
    }

    @Test
    fun localOnlyHotspotIsNotOfferedOnApi22() {
        val policy = HostNetworkPolicy(apiLevel = 22)
        assertEquals(listOf(WirelessHotspotMode.WIFI_P2P, WirelessHotspotMode.HEAD_UNIT_HOTSPOT), policy.availableModes)
        assertEquals(
            HeadUnitNetworkRequest(HeadUnitNetworkMode.WIFI_DIRECT),
            policy.request(hotspot.copy(wirelessHotspotMode = WirelessHotspotMode.LOCAL_ONLY_HOTSPOT)),
        )
    }
}
