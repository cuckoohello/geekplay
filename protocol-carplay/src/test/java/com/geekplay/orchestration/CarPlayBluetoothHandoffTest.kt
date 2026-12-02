package com.geekplay.orchestration

import com.geekplay.airplay.AirPlayConfig
import com.geekplay.airplay.AirPlayDisplayConfig
import com.geekplay.airplay.AirPlayIdentity
import com.geekplay.airplay.AirPlayMediaHandler
import com.geekplay.airplay.PairingStore
import com.geekplay.network.WirelessBluetoothAdapter
import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.network.WirelessBluetoothEndpoint
import com.geekplay.network.WirelessBluetoothHandoffResult
import com.geekplay.network.WirelessBluetoothReadiness
import com.geekplay.platform.android.network.HeadUnitNetworkAdapter
import com.geekplay.platform.android.network.HeadUnitNetworkDeadline
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.transport.Iap2IdentificationConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class CarPlayBluetoothHandoffTest {
    @Test
    fun bluetoothModeKeepsOemAudioProfilesWhileNormalModeStillReleasesThem() {
        for (bluetoothAudio in listOf(true, false)) {
            var releases = 0
            val bluetooth = object : WirelessBluetoothAdapter {
                override val backend = WirelessBluetoothBackendType.PLATFORM_SPP
                override val label = "test-oem"
                override fun readiness() = WirelessBluetoothReadiness.READY
                override fun devices(timeoutMillis: Long, endpoint: WirelessBluetoothEndpoint) = emptyList<WirelessBluetoothDevice>()
                override fun connect(device: WirelessBluetoothDevice, endpoint: WirelessBluetoothEndpoint) = error("No connection in this test")
                override fun completeHandoff(device: WirelessBluetoothDevice, isCancelled: () -> Boolean): WirelessBluetoothHandoffResult {
                    releases++
                    return WirelessBluetoothHandoffResult.Completed("released HFP/A2DP")
                }
            }
            val controller = CarPlayController(
                context = RuntimeEnvironment.getApplication(),
                config = CarPlayRuntimeConfig(
                    identification = Iap2IdentificationConfig("test", "test", "test", "1", "1", "1", 3),
                    transport = CarPlayTransport.WIRELESS,
                ),
                airPlayConfig = AirPlayConfig("test", "02:00:00:00:00:02", "02:00:00:00:00:01", "950.7.1",
                    AirPlayDisplayConfig(1920, 720), disableAudioOutput = bluetoothAudio),
                identity = AirPlayIdentity(ByteArray(32), ByteArray(32), "test"),
                pairings = PairingStore(),
                media = object : AirPlayMediaHandler {},
                wirelessBluetoothAdapter = bluetooth,
                headUnitNetworkAdapter = object : HeadUnitNetworkAdapter {
                    override val label = "unused-network"
                    override fun readiness(mode: HeadUnitNetworkMode) = error("No network in this test")
                    override fun acquire(request: HeadUnitNetworkRequest, deadline: HeadUnitNetworkDeadline) = error("No network in this test")
                },
            )
            try {
                CarPlayController::class.java.getDeclaredField("bluetoothDevice").apply {
                    isAccessible = true
                }.set(controller, WirelessBluetoothDevice("00:11:22:33:44:55", "iPhone", true))
                CarPlayController::class.java.getDeclaredMethod("completeWirelessBluetoothHandoff", Int::class.javaPrimitiveType).apply {
                    isAccessible = true
                }.invoke(controller, 0)
                assertEquals(if (bluetoothAudio) 0 else 1, releases)
            } finally {
                controller.close()
                assertTrue(controller.awaitClosed(1000))
            }
        }
    }
}
