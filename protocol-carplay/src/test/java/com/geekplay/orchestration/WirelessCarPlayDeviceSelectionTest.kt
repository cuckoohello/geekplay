package com.geekplay.orchestration

import com.geekplay.network.WirelessBluetoothDevice
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WirelessCarPlayDeviceSelectionTest {
    private val devices = listOf(
        WirelessBluetoothDevice("00:11:22:33:44:55", "One", false),
        WirelessBluetoothDevice("66:77:88:99:AA:BB", "Two", true),
    )

    @Test
    fun selectedDeviceIsTheOnlyConnectionCandidate() {
        assertEquals(
            listOf(devices[1]),
            selectWirelessCarPlayDevices(devices, "66:77:88:99:aa:bb"),
        )
    }

    @Test
    fun missingSelectedDeviceFailsInsteadOfTryingAnotherPhone() {
        assertThrows(IOException::class.java) {
            selectWirelessCarPlayDevices(devices, "AA:BB:CC:DD:EE:FF")
        }
    }

    @Test
    fun absentSelectionKeepsTheDiscoveredCandidateOrder() {
        assertEquals(devices, selectWirelessCarPlayDevices(devices, null))
    }
}
