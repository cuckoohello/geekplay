package com.shilapi.xcertplay

import android.Manifest
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessWifiPermissionsTest {
    @Test
    fun wifiDirectUsesThePlatformAppropriateRuntimePermission() {
        assertTrue(
            WirelessWifiPermissions.required(
                WirelessHotspotMode.WIFI_P2P,
                sdkInt = 22,
            ).isEmpty(),
        )
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            WirelessWifiPermissions.required(
                WirelessHotspotMode.WIFI_P2P,
                sdkInt = 23,
            ),
        )
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            WirelessWifiPermissions.required(
                WirelessHotspotMode.WIFI_P2P,
                sdkInt = 31,
            ),
        )
        assertEquals(
            listOf(Manifest.permission.NEARBY_WIFI_DEVICES),
            WirelessWifiPermissions.required(
                WirelessHotspotMode.WIFI_P2P,
                sdkInt = 33,
            ),
        )
    }

    @Test
    fun manualAndGkuiHotspotsDoNotRequestWifiDirectPermission() {
        assertTrue(
            WirelessWifiPermissions.required(
                WirelessHotspotMode.MANUAL,
                sdkInt = 33,
            ).isEmpty(),
        )
        assertTrue(
            WirelessWifiPermissions.required(
                WirelessHotspotMode.GKUI_LEGACY_SOFT_AP,
                sdkInt = 33,
            ).isEmpty(),
        )
    }
}
