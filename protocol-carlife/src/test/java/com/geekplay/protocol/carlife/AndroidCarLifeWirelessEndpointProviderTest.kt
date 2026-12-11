package com.geekplay.protocol.carlife

import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.network.WirelessBluetoothAdapter
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothConnectException
import com.geekplay.network.WirelessBluetoothConnection
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.network.WirelessBluetoothEndpoint
import com.geekplay.network.WirelessBluetoothFailureKind
import com.geekplay.network.WirelessBluetoothHandoffResult
import com.geekplay.network.WirelessBluetoothReadiness
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.platform.android.network.HeadUnitWifiCredentials
import com.geekplay.platform.android.network.HeadUnitWifiSecurity
import java.io.EOFException
import java.io.IOException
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
@Config(sdk = [28])
class AndroidCarLifeWirelessEndpointProviderTest {
    @Test
    fun hotspotHandoffUsesTheSingleConnectedAudioPhoneWhenNoBluetoothPeerIsKnown() {
        val phone = WirelessBluetoothDevice("AA:BB:CC:DD:EE:FF", "iPhone", connected = true)
        val adapter = FakeBluetoothAdapter(listOf(phone))
        val provider = AndroidCarLifeWirelessEndpointProvider(
            context = RuntimeEnvironment.getApplication(),
            transportMode = CarLifeTransportMode.WIFI_HOTSPOT,
            network = manualHotspotNetwork(),
            productDisplayName = "GeekPlay",
            selectedCandidate = null,
            networkAdapterFactory = { error("network is not used by the handoff") },
            bluetoothAdapterFactory = WirelessBluetoothAdapterFactory { adapter },
            onWifiSession = { _, _, _ -> },
        )

        val result = provider.completeBluetoothHandoff { false }

        assertEquals(WirelessBluetoothHandoffResult.Completed("released"), result)
        assertEquals(phone, adapter.handoffDevice)
    }

    @Test
    fun hotspotHandoffSkipsWhenMoreThanOneAudioPhoneIsConnected() {
        val adapter = FakeBluetoothAdapter(
            listOf(
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:01", "One", connected = true),
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:02", "Two", connected = true),
            ),
        )
        val provider = AndroidCarLifeWirelessEndpointProvider(
            context = RuntimeEnvironment.getApplication(),
            transportMode = CarLifeTransportMode.WIFI_HOTSPOT,
            network = manualHotspotNetwork(),
            productDisplayName = "GeekPlay",
            selectedCandidate = null,
            networkAdapterFactory = { error("network is not used by the handoff") },
            bluetoothAdapterFactory = WirelessBluetoothAdapterFactory { adapter },
            onWifiSession = { _, _, _ -> },
        )

        val result = provider.completeBluetoothHandoff { false }

        assertEquals(WirelessBluetoothHandoffResult.Skipped("no_bluetooth_device"), result)
        assertNull(adapter.handoffDevice)
    }

    @Test
    fun wifiDirectSsidUsesTheComposedProductName() {
        assertEquals(
            "DIRECT-GP-Vehicle Projection",
            carLifeWifiDirectSsid("Vehicle Projection"),
        )
    }

    @Test
    fun wifiDirectBootstrapUsesTheCarLifeFourPointZeroFrequencyHint() {
        assertEquals(CarLifeWifiFrequency.GHZ_5, wifiDirectBootstrapFrequency())
    }

    @Test
    fun resolvesKnownFrequencyBeforeChannel() {
        assertEquals(
            CarLifeWifiFrequency.GHZ_2_4,
            carLifeWifiFrequency(frequencyMHz = 2_437, channel = 149),
        )
        assertEquals(
            CarLifeWifiFrequency.GHZ_5,
            carLifeWifiFrequency(frequencyMHz = 5_745, channel = 6),
        )
    }

    @Test
    fun fallsBackToKnownChannelAndKeepsUnknownBandUnspecified() {
        assertEquals(
            CarLifeWifiFrequency.GHZ_2_4,
            carLifeWifiFrequency(frequencyMHz = null, channel = 6),
        )
        assertEquals(
            CarLifeWifiFrequency.GHZ_5,
            carLifeWifiFrequency(frequencyMHz = null, channel = 149),
        )
        assertNull(carLifeWifiFrequency(frequencyMHz = null, channel = 0))
    }

    @Test
    fun retriesTransientSppConnectAndDisconnectFailures() {
        val connectFailure = WirelessBluetoothConnectException(
            backend = WirelessBluetoothBackendType.ANDROID_RFCOMM,
            kind = WirelessBluetoothFailureKind.TRANSPORT_CONNECT,
            mayTryNextDevice = true,
            message = "connect failed",
        )

        assertTrue(shouldRetryWirelessCarLifeSpp(connectFailure, attempt = 1, remainingMillis = 10_000))
        assertTrue(shouldRetryWirelessCarLifeSpp(EOFException(), attempt = 2, remainingMillis = 10_000))
        assertTrue(
            shouldRetryWirelessCarLifeSpp(
                IOException("connection reset by peer"),
                attempt = 3,
                remainingMillis = 10_000,
            ),
        )
    }

    @Test
    fun doesNotRetryPermanentOrExhaustedSppFailures() {
        val notPaired = WirelessBluetoothConnectException(
            backend = WirelessBluetoothBackendType.ANDROID_RFCOMM,
            kind = WirelessBluetoothFailureKind.DEVICE_NOT_PAIRED,
            mayTryNextDevice = true,
            message = "not paired",
        )

        assertFalse(shouldRetryWirelessCarLifeSpp(notPaired, attempt = 1, remainingMillis = 10_000))
        assertFalse(shouldRetryWirelessCarLifeSpp(IOException("bad frame"), attempt = 1, remainingMillis = 10_000))
        assertFalse(shouldRetryWirelessCarLifeSpp(EOFException(), attempt = 6, remainingMillis = 10_000))
        assertFalse(shouldRetryWirelessCarLifeSpp(EOFException(), attempt = 1, remainingMillis = 1_000))
    }

    @Test
    fun sppRetryDelayUsesBoundedLinearBackoffAndTheRemainingDeadline() {
        assertEquals(1_000L, wirelessCarLifeSppRetryDelayMillis(attempt = 1, remainingMillis = 20_000))
        assertEquals(3_000L, wirelessCarLifeSppRetryDelayMillis(attempt = 3, remainingMillis = 20_000))
        assertEquals(5_000L, wirelessCarLifeSppRetryDelayMillis(attempt = 6, remainingMillis = 20_000))
        assertEquals(750L, wirelessCarLifeSppRetryDelayMillis(attempt = 4, remainingMillis = 750))
        assertEquals(0L, wirelessCarLifeSppRetryDelayMillis(attempt = 1, remainingMillis = 0))
    }

    private fun manualHotspotNetwork(): HeadUnitNetworkRequest =
        HeadUnitNetworkRequest(
            HeadUnitNetworkMode.MANUAL_HOTSPOT,
            HeadUnitWifiCredentials("CarLife", "password", HeadUnitWifiSecurity.WPA2),
        )

    private class FakeBluetoothAdapter(
        private val connectedDevices: List<WirelessBluetoothDevice>,
    ) : WirelessBluetoothAdapter {
        override val backend = WirelessBluetoothBackendType.PLATFORM_SPP
        override val label = "fake"
        var handoffDevice: WirelessBluetoothDevice? = null

        override fun readiness() = WirelessBluetoothReadiness.READY

        override fun devices(
            timeoutMillis: Long,
            endpoint: WirelessBluetoothEndpoint,
        ): List<WirelessBluetoothDevice> = connectedDevices

        override fun connect(
            device: WirelessBluetoothDevice,
            endpoint: WirelessBluetoothEndpoint,
        ): WirelessBluetoothConnection = error("not used")

        override fun completeHandoff(
            device: WirelessBluetoothDevice,
            isCancelled: () -> Boolean,
        ): WirelessBluetoothHandoffResult {
            handoffDevice = device
            return WirelessBluetoothHandoffResult.Completed("released")
        }
    }
}
