package com.shilapi.xcertplay

import android.Manifest
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessWifiPermissionsTest {
    @Test
    fun carLifePermissionContinuationDoesNotOpenCarPlay() {
        var carPlayOpened = false
        var carLifeOpened = false

        val resumed = WirelessPermissionContinuation.CARLIFE.resume(
            granted = true,
            openCarPlay = { carPlayOpened = true },
            openCarLife = { carLifeOpened = true },
        )

        assertTrue(resumed)
        assertFalse(carPlayOpened)
        assertTrue(carLifeOpened)
    }

    @Test
    fun deniedPermissionClearsWithoutOpeningEitherProtocol() {
        var carPlayOpened = false
        var carLifeOpened = false

        val resumed = WirelessPermissionContinuation.CARLIFE.resume(
            granted = false,
            openCarPlay = { carPlayOpened = true },
            openCarLife = { carLifeOpened = true },
        )

        assertFalse(resumed)
        assertFalse(carPlayOpened)
        assertFalse(carLifeOpened)
    }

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
    fun headUnitHotspotDoesNotRequestWifiDirectPermission() {
        assertTrue(
            WirelessWifiPermissions.required(
                WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                sdkInt = 33,
            ).isEmpty(),
        )
    }
}
