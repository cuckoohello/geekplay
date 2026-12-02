package com.geekplay

import android.Manifest
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionInitiation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostWirelessPermissionsTest {
    @Test
    fun usbAndLegacyAndroidHaveNoRuntimeWirelessPermissions() {
        assertTrue(wirelessPermissions(33, ConnectionInitiation.USB_ATTACH, WirelessHotspotMode.WIFI_P2P).isEmpty())
        assertTrue(wirelessPermissions(22, ConnectionInitiation.SELECT_DEVICE, WirelessHotspotMode.WIFI_P2P).isEmpty())
    }

    @Test
    fun discoveryDoesNotAskForOptionalOrTransportPermissions() {
        val permissions = wirelessPermissions(33, ConnectionInitiation.SELECT_DEVICE, networkMode = null)
        assertEquals(listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN), permissions)
        assertFalse(Manifest.permission.RECORD_AUDIO in permissions)
        assertFalse(Manifest.permission.NEARBY_WIFI_DEVICES in permissions)
    }

    @Test
    fun passiveNetworkDoesNotAskForBluetoothAndManualModeSkipsWifiGrant() {
        assertEquals(listOf(Manifest.permission.NEARBY_WIFI_DEVICES), wirelessPermissions(
            33, ConnectionInitiation.WAIT_FOR_PHONE, WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
        ))
        assertTrue(wirelessPermissions(33, ConnectionInitiation.WAIT_FOR_PHONE, WirelessHotspotMode.HEAD_UNIT_HOTSPOT).isEmpty())
        assertEquals(listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
            wirelessPermissions(30, ConnectionInitiation.SELECT_DEVICE, WirelessHotspotMode.WIFI_P2P))
    }
}
