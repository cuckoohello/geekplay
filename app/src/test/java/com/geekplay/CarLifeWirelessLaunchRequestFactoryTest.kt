package com.geekplay

import com.geekplay.application.ConnectionDiscoverySnapshot
import com.geekplay.application.ConnectionDiscoveryTarget
import com.geekplay.application.ConnectionTargetOrigin
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.projection.ConnectionTargetId
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.protocol.carlife.CarLifeTransportMode
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeWirelessLaunchRequestFactoryTest {
    private val context = RuntimeEnvironment.getApplication().applicationContext
    private val factory = CarLifeWirelessLaunchRequestFactory(
        context = context,
        productDisplayName = "Test Product",
        networkAdapterFactory = HeadUnitNetworkAdapterFactory {
            error("Network acquisition is not part of request construction")
        },
        bluetoothAdapterFactory = WirelessBluetoothAdapterFactory {
            error("Bluetooth acquisition is not part of request construction")
        },
        networkPolicy = HostNetworkPolicy(HeadUnitNetworkMode.SYSTEM_HOTSPOT, apiLevel = 22),
        onRememberedDeviceChanged = {},
    )

    @Test
    fun systemHotspotBuildsRequestWithoutManualCredentialsOrASelectedDevice() {
        val request = factory.create(
            connectionMethod = CarLifeConnectionMethods.HOTSPOT,
            displaySize = DisplaySize(1_280, 720),
            microphoneEnabled = true,
            navigationAudioPolicy = NavigationAudioPolicy.MIX,
            mainMediaAudioBufferDurationMs = 100,
            targetVideoFrameRate = 60,
            networkSettings = ProjectionNetworkSettings(
                wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            ),
            selectedCandidateId = null,
            discovery = null,
        )

        assertNotNull(request)
        assertEquals(CarLifeTransportMode.WIFI_HOTSPOT, request?.transportMode)
        request?.wirelessEndpointProvider?.close()
    }

    @Test
    fun wifiDirectRequiresSelectedCandidateFromCurrentDiscoverySnapshot() {
        val withoutSelection = factory.create(
            connectionMethod = CarLifeConnectionMethods.WIFI_DIRECT,
            displaySize = DisplaySize(1_280, 720),
            microphoneEnabled = false,
            navigationAudioPolicy = NavigationAudioPolicy.MIX,
            mainMediaAudioBufferDurationMs = 100,
            targetVideoFrameRate = 60,
            networkSettings = ProjectionNetworkSettings(
                wirelessHotspotMode = WirelessHotspotMode.WIFI_P2P,
            ),
            selectedCandidateId = null,
            discovery = discovery("bt:AA:BB:CC:DD:EE:FF"),
        )
        val selected = factory.create(
            connectionMethod = CarLifeConnectionMethods.WIFI_DIRECT,
            displaySize = DisplaySize(1_280, 720),
            microphoneEnabled = false,
            navigationAudioPolicy = NavigationAudioPolicy.MIX,
            mainMediaAudioBufferDurationMs = 100,
            targetVideoFrameRate = 60,
            networkSettings = ProjectionNetworkSettings(
                wirelessHotspotMode = WirelessHotspotMode.WIFI_P2P,
            ),
            selectedCandidateId = "bt:AA:BB:CC:DD:EE:FF",
            discovery = discovery("bt:AA:BB:CC:DD:EE:FF"),
        )

        assertNull(withoutSelection)
        assertEquals(CarLifeTransportMode.WIFI_DIRECT, selected?.transportMode)
        selected?.wirelessEndpointProvider?.close()
    }

    private fun discovery(id: String): ConnectionDiscoverySnapshot =
        ConnectionDiscoverySnapshot(
            method = CarLifeConnectionMethods.WIFI_DIRECT,
            generation = 1,
            refreshing = false,
            targets = listOf(
                ConnectionDiscoveryTarget(
                    id = ConnectionTargetId(id),
                    deviceName = "Phone",
                    origin = ConnectionTargetOrigin.PAIRED_BLUETOOTH,
                ),
            ),
            selectedTarget = ConnectionTargetId(id),
        )
}
