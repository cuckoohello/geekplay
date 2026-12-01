package com.geekplay.orchestration

import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.network.WirelessBluetoothDeviceLookup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class WirelessCarPlayDeviceSelectionTest {
    private val device = WirelessBluetoothDevice(
        address = "66:77:88:99:AA:BB",
        name = "Driver",
        connected = false,
    )

    @Test
    fun exactLookupReturnsOnlyTheSelectedDevice() {
        assertEquals(
            device,
            resolveSelectedWirelessCarPlayDevice(
                address = device.address,
                lookup = WirelessBluetoothDeviceLookup.Found(device),
                backend = WirelessBluetoothBackendType.ANDROID_RFCOMM,
            ),
        )
    }

    @Test
    fun transientAbsenceKeepsTheLightweightRetryPath() {
        assertNull(
            resolveSelectedWirelessCarPlayDevice(
                address = device.address,
                lookup = WirelessBluetoothDeviceLookup.TransientlyUnavailable,
                backend = WirelessBluetoothBackendType.PLATFORM_SPP,
            ),
        )
    }

    @Test
    fun confirmedMissingSelectionBecomesAnActionableDiscoveryFailure() {
        val error = assertThrows(CarPlayFailureException::class.java) {
            resolveSelectedWirelessCarPlayDevice(
                address = device.address,
                lookup = WirelessBluetoothDeviceLookup.NotPaired,
                backend = WirelessBluetoothBackendType.ANDROID_RFCOMM,
            )
        }

        assertEquals(CarPlayFailureStage.WIRELESS_BLUETOOTH_DISCOVERY, error.failure.stage)
        assertEquals(CarPlayFailureKind.DEVICE_DISCOVERY, error.failure.kind)
        assertEquals(WirelessBluetoothBackendType.ANDROID_RFCOMM, error.failure.wirelessBackend)
    }
}
