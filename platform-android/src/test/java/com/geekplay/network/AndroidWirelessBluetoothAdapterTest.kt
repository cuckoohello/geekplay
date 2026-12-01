package com.geekplay.network

import android.bluetooth.BluetoothClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AndroidWirelessBluetoothAdapterTest {
    @Test
    fun keepsOnlyBondedPhonesAndPrefersConnectedDevices() {
        val candidates = selectAndroidBluetoothPhoneCandidates(
            listOf(
                snapshot("AA:BB:CC:DD:EE:02", "Passenger", connected = false),
                snapshot(
                    "AA:BB:CC:DD:EE:03",
                    "Headphones",
                    deviceClass = BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES,
                    connected = true,
                ),
                snapshot("AA:BB:CC:DD:EE:01", "Driver", connected = true),
                snapshot("AA:BB:CC:DD:EE:04", "Unpaired", bonded = false),
            ),
        )

        assertEquals(
            listOf(
                WirelessBluetoothDevice(
                    "AA:BB:CC:DD:EE:01",
                    "Driver",
                    connected = true,
                ),
                WirelessBluetoothDevice(
                    "AA:BB:CC:DD:EE:02",
                    "Passenger",
                    connected = false,
                ),
            ),
            candidates,
        )
    }

    @Test
    fun accessoryMacUsesEndpointUnavailableAddressWhenAndroidCannotExposeItsAddress() {
        assertEquals(
            "AA:BB:CC:DD:EE:FF",
            accessoryBluetoothMac("aa:bb:cc:dd:ee:ff", UNAVAILABLE),
        )
        assertEquals(
            UNAVAILABLE,
            accessoryBluetoothMac("02:00:00:00:00:00", UNAVAILABLE),
        )
        assertEquals(UNAVAILABLE, accessoryBluetoothMac("invalid", UNAVAILABLE))
    }

    @Test
    fun normalizesCommonBluetoothAddressFormats() {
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
    fun exactSelectedDeviceLookupDoesNotWaitForAudioProfileProxies() {
        val resolved = selectExactAndroidBluetoothPhoneCandidate(
            address = "aa-bb-cc-dd-ee-ff",
            device = snapshot("AA:BB:CC:DD:EE:FF", "Driver", connected = true),
        )

        assertEquals("AA:BB:CC:DD:EE:FF", resolved?.address)
        assertEquals("Driver", resolved?.name)
        assertFalse(requireNotNull(resolved).connected)
        assertNull(
            selectExactAndroidBluetoothPhoneCandidate(
                address = "11:22:33:44:55:66",
                device = snapshot("AA:BB:CC:DD:EE:FF", "Driver"),
            ),
        )
        assertNull(
            selectExactAndroidBluetoothPhoneCandidate(
                address = "AA:BB:CC:DD:EE:FF",
                device = snapshot(
                    "AA:BB:CC:DD:EE:FF",
                    "Headphones",
                    deviceClass = BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES,
                ),
            ),
        )
    }

    private fun snapshot(
        address: String,
        name: String,
        deviceClass: Int = BluetoothClass.Device.PHONE_SMART,
        bonded: Boolean = true,
        connected: Boolean = false,
    ) = AndroidBluetoothDeviceSnapshot(
        address = address,
        name = name,
        deviceClass = deviceClass,
        bonded = bonded,
        connected = connected,
    )

    private companion object {
        const val UNAVAILABLE = "11:22:33:44:55:66"
    }
}
