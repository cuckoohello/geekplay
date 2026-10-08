package com.shilapi.xcertplay

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.Intent
import android.os.BadParcelableException
import com.shilapi.xcertplay.network.WirelessBluetoothDevice
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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
    fun startsOnlyForAnEnabledConfiguredWirelessRouteWithoutAnotherProjection() {
        assertTrue(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasCarPlaySession = false,
                hasCarLifeHost = false,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARPLAY,
                wiredEnabled = true,
                wiredIphoneAttached = false,
                wirelessConfigured = true,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasCarPlaySession = true,
                hasCarLifeHost = false,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARPLAY,
                wiredEnabled = true,
                wiredIphoneAttached = false,
                wirelessConfigured = true,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasCarPlaySession = false,
                hasCarLifeHost = true,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARPLAY,
                wiredEnabled = true,
                wiredIphoneAttached = false,
                wirelessConfigured = true,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasCarPlaySession = false,
                hasCarLifeHost = false,
                wirelessEnabled = false,
                wirelessProjectionMode = WirelessProjectionMode.CARPLAY,
                wiredEnabled = true,
                wiredIphoneAttached = false,
                wirelessConfigured = true,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasCarPlaySession = false,
                hasCarLifeHost = false,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARPLAY,
                wiredEnabled = true,
                wiredIphoneAttached = true,
                wirelessConfigured = true,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasCarPlaySession = false,
                hasCarLifeHost = false,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARPLAY,
                wiredEnabled = false,
                wiredIphoneAttached = false,
                wirelessConfigured = false,
            ),
        )
        assertFalse(
            WirelessCarPlayAutoConnectPolicy.shouldStart(
                hasCarPlaySession = false,
                hasCarLifeHost = false,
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
        val context = RuntimeEnvironment.getApplication()
        assertTrue(
            WirelessBluetoothConnectionBroadcasts.isDisconnect(
                context,
                Intent(BluetoothDevice.ACTION_ACL_DISCONNECTED),
            ),
        )
        assertTrue(
            WirelessBluetoothConnectionBroadcasts.isDisconnect(
                context,
                Intent(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                    .putExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED),
            ),
        )
        assertTrue(
            WirelessBluetoothConnectionBroadcasts.isDisconnect(
                context,
                Intent(EcarxBluetoothConnectionBroadcasts.A2DP_CONNECTION_STATE_CHANGED)
                    .putExtra(
                        "ecarx.bluetooth.profile.extra.STATE",
                        BluetoothProfile.STATE_DISCONNECTED,
                    ),
            ),
        )
        assertFalse(
            WirelessBluetoothConnectionBroadcasts.isDisconnect(
                context,
                Intent(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                    .putExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_CONNECTED),
            ),
        )
    }

    @Test
    fun malformedVendorParcelableDoesNotCrashDisconnectClassification() {
        val malformed = object : Intent(
            EcarxBluetoothConnectionBroadcasts.HEADSET_CONNECTION_STATE_CHANGED,
        ) {
            override fun getIntExtra(name: String?, defaultValue: Int): Int {
                throw BadParcelableException("missing vendor Parcelable class")
            }
        }

        assertFalse(
            WirelessBluetoothConnectionBroadcasts.isDisconnect(
                RuntimeEnvironment.getApplication(),
                malformed,
            ),
        )
    }

    @Test
    fun carLifeSelectsMostRecentSuccessfulConnectedAndroidPhone() {
        val selected = WirelessCarLifeAutoConnectPolicy.select(
            trustedDevices = listOf(
                WirelessCarLifeDevice("AA:BB:CC:DD:EE:01", "Recent Android"),
                WirelessCarLifeDevice("AA:BB:CC:DD:EE:02", "Older Android"),
            ),
            connectedDevices = listOf(
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:02", "Older Android"),
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:01", "Renamed Android"),
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:03", "Untrusted Android"),
            ),
        )

        assertEquals(
            WirelessCarLifeDevice("AA:BB:CC:DD:EE:01", "Renamed Android"),
            selected,
        )
    }

    @Test
    fun carLifeIgnoresUntrustedAndDisconnectedAndroidPhones() {
        val selected = WirelessCarLifeAutoConnectPolicy.select(
            trustedDevices = listOf(
                WirelessCarLifeDevice("AA:BB:CC:DD:EE:01", "Trusted Android"),
            ),
            connectedDevices = listOf(
                WirelessBluetoothDevice(
                    "AA:BB:CC:DD:EE:01",
                    "Trusted Android",
                    connected = false,
                ),
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:02", "Untrusted Android"),
            ),
        )

        assertNull(selected)
    }

    @Test
    fun carLifeAutoConnectRequiresExclusiveWifiDirectRoute() {
        assertTrue(
            WirelessCarLifeAutoConnectPolicy.shouldStart(
                hasCarPlaySession = false,
                hasCarLifeHost = false,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARLIFE,
                networkMode = WirelessHotspotMode.WIFI_P2P,
                wiredProjectionAttached = false,
            ),
        )
        assertFalse(
            WirelessCarLifeAutoConnectPolicy.shouldStart(
                hasCarPlaySession = false,
                hasCarLifeHost = false,
                wirelessEnabled = false,
                wirelessProjectionMode = WirelessProjectionMode.CARLIFE,
                networkMode = WirelessHotspotMode.WIFI_P2P,
                wiredProjectionAttached = false,
            ),
        )
        assertFalse(
            WirelessCarLifeAutoConnectPolicy.shouldStart(
                hasCarPlaySession = false,
                hasCarLifeHost = false,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARPLAY,
                networkMode = WirelessHotspotMode.WIFI_P2P,
                wiredProjectionAttached = false,
            ),
        )
        assertFalse(
            WirelessCarLifeAutoConnectPolicy.shouldStart(
                hasCarPlaySession = false,
                hasCarLifeHost = false,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARLIFE,
                networkMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                wiredProjectionAttached = false,
            ),
        )
        assertFalse(
            WirelessCarLifeAutoConnectPolicy.shouldStart(
                hasCarPlaySession = false,
                hasCarLifeHost = true,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARLIFE,
                networkMode = WirelessHotspotMode.WIFI_P2P,
                wiredProjectionAttached = false,
            ),
        )
        assertFalse(
            WirelessCarLifeAutoConnectPolicy.shouldStart(
                hasCarPlaySession = true,
                hasCarLifeHost = false,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARLIFE,
                networkMode = WirelessHotspotMode.WIFI_P2P,
                wiredProjectionAttached = false,
            ),
        )
        assertTrue(
            WirelessCarLifeAutoConnectPolicy.shouldStart(
                hasCarPlaySession = false,
                hasCarLifeHost = false,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARLIFE,
                networkMode = WirelessHotspotMode.WIFI_P2P,
                wiredProjectionAttached = false,
            ),
        )
        assertFalse(
            WirelessCarLifeAutoConnectPolicy.shouldStart(
                hasCarPlaySession = false,
                hasCarLifeHost = false,
                wirelessEnabled = true,
                wirelessProjectionMode = WirelessProjectionMode.CARLIFE,
                networkMode = WirelessHotspotMode.WIFI_P2P,
                wiredProjectionAttached = true,
            ),
        )
    }
}
