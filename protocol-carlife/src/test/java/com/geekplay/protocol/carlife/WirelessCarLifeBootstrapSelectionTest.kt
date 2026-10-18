package com.geekplay.protocol.carlife

import com.geekplay.network.WirelessBluetoothDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class WirelessCarLifeBootstrapSelectionTest {
    @Test
    fun selectedWifiHistoryCanBootstrapWithoutCurrentBluetoothState() {
        val selected = CarLifeWirelessDeviceRecord(
            id = "bt:AA:BB:CC:DD:EE:FF",
            name = "Remembered phone",
            bluetoothAddress = "AA:BB:CC:DD:EE:FF",
            lastKnownIp = "192.168.49.2",
            lastSeenAtMillis = 1234L,
            rememberedFromWifi = true,
        )

        val candidate = selectWirelessCarLifeBluetoothCandidate(
            selected = selected,
            pairedDevices = emptyList(),
        )

        assertEquals(selected.bluetoothAddress, candidate.address)
        assertEquals(selected.name, candidate.name)
        assertFalse(candidate.connected)
    }

    @Test
    fun multiplePairedPhonesRequireAnExplicitChoice() {
        assertThrows(Exception::class.java) {
            selectWirelessCarLifeBluetoothCandidate(
                selected = null,
                pairedDevices = listOf(
                    WirelessBluetoothDevice("00:11:22:33:44:55", "One", false),
                    WirelessBluetoothDevice("66:77:88:99:AA:BB", "Two", false),
                ),
            )
        }
    }

    @Test
    fun selectedHotspotHistoryDoesNotFallBackToAnotherPairedPhone() {
        val selected = CarLifeWirelessDeviceRecord(
            id = "wifi:192.168.43.2",
            name = "Hotspot phone",
            bluetoothAddress = null,
            lastKnownIp = "192.168.43.2",
            lastSeenAtMillis = 1234L,
            rememberedFromWifi = true,
        )

        assertThrows(Exception::class.java) {
            selectWirelessCarLifeBluetoothCandidate(
                selected = selected,
                pairedDevices = listOf(
                    WirelessBluetoothDevice(
                        "00:11:22:33:44:55",
                        "Different paired phone",
                        false,
                    ),
                ),
            )
        }
    }
}
