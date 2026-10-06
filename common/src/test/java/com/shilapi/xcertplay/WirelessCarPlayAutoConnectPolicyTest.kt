package com.shilapi.xcertplay

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.Intent
import com.shilapi.xcertplay.network.WirelessBluetoothDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class WirelessCarPlayAutoConnectPolicyTest {
    @Test
    fun selectsTheMostRecentlySuccessfulConnectedDevice() {
        val selected = WirelessCarPlayAutoConnectPolicy.select(
            trustedDevices = listOf(
                WirelessCarPlayDevice("AA:BB:CC:DD:EE:01", "Recent iPhone"),
                WirelessCarPlayDevice("AA:BB:CC:DD:EE:02", "Older iPhone"),
            ),
            connectedDevices = listOf(
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:02", "Older iPhone"),
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:01", "Renamed iPhone"),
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
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:02", "Other iPhone"),
            ),
        )

        assertNull(selected)
    }

    @Test
    fun ignoresTrustedStandardBluetoothDeviceThatIsPairedButNotConnected() {
        val selected = WirelessCarPlayAutoConnectPolicy.select(
            trustedDevices = listOf(
                WirelessCarPlayDevice("AA:BB:CC:DD:EE:01", "Trusted iPhone"),
            ),
            connectedDevices = listOf(
                WirelessBluetoothDevice(
                    "AA:BB:CC:DD:EE:01",
                    "Trusted iPhone",
                    connected = false,
                ),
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
                wirelessProjectionMode = WirelessProjectionMode.CARPLAY,
                wiredEnabled = true,
                wiredIphoneAttached = false,
                wirelessConfigured = true,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasSession = true,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARPLAY,
                wiredEnabled = true,
                wiredIphoneAttached = false,
                wirelessConfigured = true,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasSession = false,
                wirelessEnabled = false,
                wirelessProjectionMode = WirelessProjectionMode.CARPLAY,
                wiredEnabled = true,
                wiredIphoneAttached = false,
                wirelessConfigured = true,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasSession = false,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARPLAY,
                wiredEnabled = true,
                wiredIphoneAttached = true,
                wirelessConfigured = true,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasSession = false,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARPLAY,
                wiredEnabled = false,
                wiredIphoneAttached = false,
                wirelessConfigured = false,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasSession = false,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARLIFE,
                wiredEnabled = false,
                wiredIphoneAttached = false,
                wirelessConfigured = true,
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

    @Test
    fun standardConnectionBroadcastRequiresConnectedOrBondedState() {
        assertTrue(
            AndroidBluetoothConnectionBroadcasts.isConnected(
                action = BluetoothDevice.ACTION_ACL_CONNECTED,
                profileState = BluetoothProfile.STATE_DISCONNECTED,
                bondState = BluetoothDevice.BOND_NONE,
            ),
        )
        assertTrue(
            AndroidBluetoothConnectionBroadcasts.isConnected(
                action = BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
                profileState = BluetoothProfile.STATE_CONNECTED,
                bondState = BluetoothDevice.BOND_NONE,
            ),
        )
        assertFalse(
            AndroidBluetoothConnectionBroadcasts.isConnected(
                action = BluetoothDevice.ACTION_BOND_STATE_CHANGED,
                profileState = BluetoothProfile.STATE_DISCONNECTED,
                bondState = BluetoothDevice.BOND_BONDING,
            ),
        )
    }

    @Test
    fun disconnectBroadcastsAreClassifiedAcrossSupportedBackends() {
        assertTrue(
            WirelessBluetoothConnectionBroadcasts.isDisconnect(
                Intent(BluetoothDevice.ACTION_ACL_DISCONNECTED),
            ),
        )
        assertTrue(
            WirelessBluetoothConnectionBroadcasts.isDisconnect(
                Intent(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                    .putExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED),
            ),
        )
        assertTrue(
            WirelessBluetoothConnectionBroadcasts.isDisconnect(
                Intent(EcarxBluetoothConnectionBroadcasts.A2DP_CONNECTION_STATE_CHANGED)
                    .putExtra(
                        "ecarx.bluetooth.profile.extra.STATE",
                        BluetoothProfile.STATE_DISCONNECTED,
                    ),
            ),
        )
        assertFalse(
            WirelessBluetoothConnectionBroadcasts.isDisconnect(
                Intent(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                    .putExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_CONNECTED),
            ),
        )
    }
}
