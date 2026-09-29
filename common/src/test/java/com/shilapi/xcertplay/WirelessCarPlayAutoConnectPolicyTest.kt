package com.shilapi.xcertplay

import com.shilapi.xcertplay.network.EcarxConnectedDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessCarPlayAutoConnectPolicyTest {
    @Test
    fun selectsTheMostRecentlySuccessfulConnectedDevice() {
        val selected = WirelessCarPlayAutoConnectPolicy.select(
            trustedDevices = listOf(
                WirelessCarPlayDevice("AA:BB:CC:DD:EE:01", "Recent iPhone"),
                WirelessCarPlayDevice("AA:BB:CC:DD:EE:02", "Older iPhone"),
            ),
            connectedDevices = listOf(
                EcarxConnectedDevice("AA:BB:CC:DD:EE:02", "Older iPhone"),
                EcarxConnectedDevice("AA:BB:CC:DD:EE:01", "Renamed iPhone"),
            ),
        )

        assertEquals(
            WirelessCarPlayDevice("AA:BB:CC:DD:EE:01", "Renamed iPhone"),
            selected,
        )
    }

    @Test
    fun ignoresConnectedDevicesThatHaveNotCompletedCarPlay() {
        val selected = WirelessCarPlayAutoConnectPolicy.select(
            trustedDevices = listOf(
                WirelessCarPlayDevice("AA:BB:CC:DD:EE:01", "Trusted iPhone"),
            ),
            connectedDevices = listOf(
                EcarxConnectedDevice("AA:BB:CC:DD:EE:02", "Other iPhone"),
            ),
        )

        assertNull(selected)
    }

    @Test
    fun startsOnlyForAnEnabledConfiguredWirelessRouteWithoutWiredPriority() {
        assertTrue(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasSession = false,
                wirelessEnabled = true,
                wiredEnabled = true,
                wiredIphoneAttached = false,
                wirelessConfigured = true,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasSession = true,
                wirelessEnabled = true,
                wiredEnabled = true,
                wiredIphoneAttached = false,
                wirelessConfigured = true,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasSession = false,
                wirelessEnabled = false,
                wiredEnabled = true,
                wiredIphoneAttached = false,
                wirelessConfigured = true,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasSession = false,
                wirelessEnabled = true,
                wiredEnabled = true,
                wiredIphoneAttached = true,
                wirelessConfigured = true,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasSession = false,
                wirelessEnabled = true,
                wiredEnabled = false,
                wiredIphoneAttached = false,
                wirelessConfigured = false,
            ),
        )
    }

    @Test
    fun connectionBroadcastRequiresAConnectedProfileState() {
        assertTrue(
            EcarxBluetoothConnectionBroadcasts.isConnected(
                EcarxBluetoothConnectionBroadcasts.HEADSET_CONNECTION_STATE_CHANGED,
                2,
            ),
        )
        assertFalse(
            EcarxBluetoothConnectionBroadcasts.isConnected(
                EcarxBluetoothConnectionBroadcasts.A2DP_CONNECTION_STATE_CHANGED,
                0,
            ),
        )
        assertFalse(EcarxBluetoothConnectionBroadcasts.isConnected("other.action", 2))
    }
}
