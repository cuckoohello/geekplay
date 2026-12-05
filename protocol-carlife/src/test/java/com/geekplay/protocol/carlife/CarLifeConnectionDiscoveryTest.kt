package com.geekplay.protocol.carlife

import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.application.ConnectionDiscoveryFailureKind
import com.geekplay.application.ConnectionDiscoveryOutcome
import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.network.WirelessBluetoothReadiness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeConnectionDiscoveryTest {
    @Test
    fun disabledAndUnavailableBluetoothAreTypedDiscoveryFailures() {
        assertEquals(
            ConnectionDiscoveryFailureKind.SETUP_REQUIRED,
            carLifeBluetoothDiscoveryOutcome(
                WirelessBluetoothReadiness.DISABLED,
                emptyList(),
            ).failureKind(),
        )
        assertEquals(
            ConnectionDiscoveryFailureKind.UNAVAILABLE,
            carLifeBluetoothDiscoveryOutcome(
                WirelessBluetoothReadiness.UNAVAILABLE,
                emptyList(),
            ).failureKind(),
        )
    }

    @Test
    fun readyBluetoothAllowsDiscovery() {
        assertTrue(
            carLifeBluetoothDiscoveryOutcome(
                WirelessBluetoothReadiness.READY,
                emptyList(),
            ) is ConnectionDiscoveryOutcome.Completed,
        )
    }

    @Test
    fun rememberedWifiDeviceRemainsCandidateWithoutCurrentBluetoothConnection() {
        val remembered = record(
            id = "bt:AA:BB:CC:DD:EE:FF",
            name = "Pixel",
            bluetoothAddress = "AA:BB:CC:DD:EE:FF",
            lastKnownIp = "192.168.49.2",
        )

        val candidates = mergeCarLifeWirelessCandidates(
            remembered = listOf(remembered),
            pairedDevices = listOf(
                WirelessBluetoothDevice(
                    address = "AA:BB:CC:DD:EE:FF",
                    name = "Pixel",
                    connected = false,
                ),
            ),
        )

        assertEquals(listOf(remembered.id), candidates.map { it.id })
        assertEquals("192.168.49.2", candidates.single().lastKnownIp)
        assertTrue(candidates.single().rememberedFromWifi)
    }

    @Test
    fun everyPairedPhoneIsEligibleRegardlessOfConnectedFlag() {
        val candidates = mergeCarLifeWirelessCandidates(
            remembered = emptyList(),
            pairedDevices = listOf(
                WirelessBluetoothDevice(
                    address = "00:11:22:33:44:55",
                    name = "Offline phone",
                    connected = false,
                ),
                WirelessBluetoothDevice(
                    address = "66:77:88:99:AA:BB",
                    name = "Connected phone",
                    connected = true,
                ),
            ),
        )

        assertEquals(2, candidates.size)
        assertTrue(candidates.any { it.name == "Offline phone" })
        assertFalse(candidates.any { it.id.isBlank() })
    }

    @Test
    fun androidDiscoveryKeepsOnlyLiveBondsAndPropagatesPhoneRankingEvidence() {
        val staleHistory = record("bt:AA:BB:CC:DD:EE:01", "Removed", "AA:BB:CC:DD:EE:01", "192.168.49.2")
        val recent = record("bt:AA:BB:CC:DD:EE:02", "Remembered", "AA:BB:CC:DD:EE:02", "192.168.49.3")
        val targets = carLifeBluetoothDiscoveryTargets(
            remembered = listOf(staleHistory, recent),
            devices = listOf(
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:02", "Paired", connected = false, isSmartphone = false),
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:03", "Phone", connected = false, isSmartphone = true),
            ),
            backend = WirelessBluetoothBackendType.ANDROID_RFCOMM,
        ).associateBy { it.id.value }
        assertEquals(setOf(recent.id, "bt:AA:BB:CC:DD:EE:03"), targets.keys)
        assertEquals("192.168.49.3", targets.getValue(recent.id).endpointHint)
        assertEquals(false, targets.getValue(recent.id).bondedBluetooth?.isSmartphone)
        assertEquals(true, targets.getValue("bt:AA:BB:CC:DD:EE:03").bondedBluetooth?.isSmartphone)
        assertEquals(listOf(staleHistory.id), carLifeBluetoothDiscoveryTargets(
            listOf(staleHistory), emptyList(), WirelessBluetoothBackendType.PLATFORM_SPP,
        ).map { it.id.value })
    }

    @Test
    fun hotspotOnlyHistoryIsNotOfferedAsAWifiDirectTarget() {
        val candidates = mergeCarLifeWirelessCandidates(
            remembered = listOf(
                record(
                    id = "wifi:192.168.43.2",
                    name = "Hotspot phone",
                    bluetoothAddress = null,
                    lastKnownIp = "192.168.43.2",
                ),
            ),
            pairedDevices = emptyList(),
        )

        assertTrue(candidates.isEmpty())
    }

    @Test
    fun autoStartRequiresAConnectedDeviceWithRememberedWifiEvidence() {
        val remembered = record(
            id = "bt:AA:BB:CC:DD:EE:FF",
            name = "Remembered",
            bluetoothAddress = "AA:BB:CC:DD:EE:FF",
            lastKnownIp = "192.168.49.2",
        )

        assertTrue(
            canAutoStartCarLife(
                records = listOf(remembered),
                connectedDevices = listOf(
                    WirelessBluetoothDevice(
                        address = "aa:bb:cc:dd:ee:ff",
                        name = "Phone",
                        connected = true,
                    ),
                ),
            ),
        )
        assertFalse(
            canAutoStartCarLife(
                records = listOf(remembered),
                connectedDevices = listOf(
                    WirelessBluetoothDevice(
                        address = "00:11:22:33:44:55",
                        name = "Other",
                        connected = true,
                    ),
                ),
            ),
        )
    }

    private fun record(
        id: String,
        name: String,
        bluetoothAddress: String?,
        lastKnownIp: String?,
    ) = CarLifeWirelessDeviceRecord(
        id = id,
        name = name,
        bluetoothAddress = bluetoothAddress,
        lastKnownIp = lastKnownIp,
        lastSeenAtMillis = 1_234L,
        rememberedFromWifi = true,
    )

    private fun ConnectionDiscoveryOutcome.failureKind(): ConnectionDiscoveryFailureKind =
        (this as ConnectionDiscoveryOutcome.Failed).failure.kind
}
