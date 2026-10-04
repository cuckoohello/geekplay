package com.shilapi.xcertplay.network

import android.bluetooth.BluetoothClass
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class WirelessBluetoothBackendTest {
    @Test
    fun gkuiAlwaysSelectsGocWithoutCrossStackFallback() {
        assertEquals(
            WirelessBluetoothBackendType.GOC,
            WirelessBluetoothBackendResolver.select(
                isGkui = true,
                standardAdapterAvailable = true,
            ),
        )
        assertEquals(
            WirelessBluetoothBackendType.GOC,
            WirelessBluetoothBackendResolver.select(
                isGkui = true,
                standardAdapterAvailable = false,
            ),
        )
    }

    @Test
    fun nonGkuiUsesStandardAdapterOrReportsUnavailable() {
        assertEquals(
            WirelessBluetoothBackendType.ANDROID_RFCOMM,
            WirelessBluetoothBackendResolver.select(
                isGkui = false,
                standardAdapterAvailable = true,
            ),
        )
        assertEquals(
            WirelessBluetoothBackendType.UNAVAILABLE,
            WirelessBluetoothBackendResolver.select(
                isGkui = false,
                standardAdapterAvailable = false,
            ),
        )
    }

    @Test
    fun standardCandidatesKeepOnlyBondedPhonesAndPreferConnectedDevices() {
        val candidates = selectPhoneCandidates(
            listOf(
                AndroidBluetoothDeviceSnapshot(
                    address = "AA:BB:CC:DD:EE:02",
                    name = "Passenger",
                    deviceClass = BluetoothClass.Device.PHONE_SMART,
                    bonded = true,
                    connected = false,
                ),
                AndroidBluetoothDeviceSnapshot(
                    address = "AA:BB:CC:DD:EE:03",
                    name = "Headphones",
                    deviceClass = BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES,
                    bonded = true,
                    connected = true,
                ),
                AndroidBluetoothDeviceSnapshot(
                    address = "AA:BB:CC:DD:EE:01",
                    name = "Driver",
                    deviceClass = BluetoothClass.Device.PHONE_SMART,
                    bonded = true,
                    connected = true,
                ),
                AndroidBluetoothDeviceSnapshot(
                    address = "AA:BB:CC:DD:EE:04",
                    name = "Unpaired",
                    deviceClass = BluetoothClass.Device.PHONE_SMART,
                    bonded = false,
                    connected = true,
                ),
            ),
        )

        assertEquals(
            listOf(
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:01", "Driver", connected = true),
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:02", "Passenger", connected = false),
            ),
            candidates,
        )
    }

    @Test
    fun accessoryMacUsesValidAdapterAddressAndFallsBackForPrivacyPlaceholder() {
        assertEquals(
            "AA:BB:CC:DD:EE:FF",
            accessoryBluetoothMac("aa:bb:cc:dd:ee:ff", "11:22:33:44:55:66"),
        )
        assertEquals(
            "11:22:33:44:55:66",
            accessoryBluetoothMac("02:00:00:00:00:00", "11:22:33:44:55:66"),
        )
        assertEquals(
            "11:22:33:44:55:66",
            accessoryBluetoothMac("invalid", "11:22:33:44:55:66"),
        )
    }

    @Test
    fun bluetoothAddressNormalizationAcceptsCommonStoredFormats() {
        assertEquals(
            "AA:BB:CC:DD:EE:FF",
            normalizeWirelessBluetoothAddress("aa-bb-cc-dd-ee-ff"),
        )
        assertEquals(
            "AA:BB:CC:DD:EE:FF",
            normalizeWirelessBluetoothAddress("aabbccddeeff"),
        )
        assertEquals(null, normalizeWirelessBluetoothAddress("not-a-mac"))
    }

    @Test
    fun standardBackendUsesTheIap2ServiceUuidAndBoundedConnectTimeout() {
        assertEquals(
            UUID.fromString("00000000-deca-fade-deca-deafdecacafe"),
            AndroidWirelessBluetoothBackend.IAP2_IPHONE_UUID,
        )
        assertEquals(
            15_000L,
            AndroidWirelessBluetoothBackend.RFCOMM_CONNECT_TIMEOUT_MILLIS,
        )
        assertEquals(11, AndroidWirelessBluetoothBackend.A2DP_SINK_PROFILE)
        assertEquals(16, AndroidWirelessBluetoothBackend.HEADSET_CLIENT_PROFILE)
    }
}
