package com.geekplay.platform.gkui

import com.geekplay.network.WirelessBluetoothServiceEndpoints
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.network.WirelessBluetoothEndpoint
import com.geekplay.network.WirelessBluetoothFailureKind
import com.geekplay.network.WirelessBluetoothHandoffResult
import com.geekplay.network.WirelessBluetoothReadiness
import com.geekplay.network.WirelessBluetoothConnectException
import com.geekplay.network.WirelessBluetoothPeerRequirement
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.IOException
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GkuiWirelessBluetoothAdapterTest {
    @Test
    fun usesOnlyEcarxCandidatesAndNeverFallsBackToAndroid() {
        val devices = listOf(WirelessBluetoothDevice(ADDRESS, "Driver", connected = true))
        val lookup = FakeLookup(devices)
        val adapter = adapter(lookup) {
            error("connect must not run during discovery")
        }

        assertEquals(WirelessBluetoothReadiness.READY, adapter.readiness())
        assertEquals(devices, adapter.devices(1_000, WirelessBluetoothServiceEndpoints.ACCESSORY_CONTROL))
        assertEquals(listOf(1_000L), lookup.timeouts)
    }

    @Test
    fun multipleConnectedPhonesFailInsteadOfSelectingTheWrongPhone() {
        val adapter = adapter(
            FakeLookup(
                listOf(
                    WirelessBluetoothDevice(ADDRESS, "Driver", connected = true),
                    WirelessBluetoothDevice(
                        "AA:BB:CC:DD:EE:02",
                        "Passenger",
                        connected = true,
                    ),
                ),
            ),
        ) { FakeStream() }

        assertThrows(IOException::class.java) { adapter.devices(1_000, WirelessBluetoothServiceEndpoints.ACCESSORY_CONTROL) }
    }

    @Test
    fun anyAudioProfileEndpointReturnsAllMatchingPhones() {
        val devices = listOf(
            WirelessBluetoothDevice(ADDRESS, "Driver", connected = true),
            WirelessBluetoothDevice(
                "AA:BB:CC:DD:EE:02",
                "Passenger",
                connected = true,
            ),
        )
        val lookup = FakeLookup(devices)
        val adapter = adapter(lookup) { FakeStream() }

        assertEquals(
            devices,
            adapter.devices(1_000, WirelessBluetoothServiceEndpoints.SERIAL_PORT),
        )
        assertEquals(
            listOf(GkuiConnectedPhoneRequirement.ANY_AUDIO_PROFILE),
            lookup.requirements,
        )
    }

    @Test
    fun gocConnectionUsesNormalizedPhoneForHandshakeAndAccessoryIdentity() {
        val stream = FakeStream()
        val addresses = mutableListOf<String>()
        val adapter = adapter(FakeLookup(emptyList())) { address ->
            addresses += address
            stream
        }

        val connection = adapter.connect(
            WirelessBluetoothDevice(ADDRESS.lowercase(), "Driver", connected = true),
            endpoint = WirelessBluetoothServiceEndpoints.ACCESSORY_CONTROL,
        )

        assertSame(stream, connection.stream)
        assertEquals(ADDRESS, connection.accessoryBluetoothMac)
        assertEquals(listOf(ADDRESS), addresses)
    }

    @Test
    fun anyAudioProfileEndpointValidatesTheSelectedPhoneAndUsesItsEndpointPort() {
        val stream = FakeStream()
        val addresses = mutableListOf<String>()
        val lookup = FakeLookup(
            devices = emptyList(),
            profiles = GkuiAudioProfileSnapshot(
                mediaAddresses = setOf(ADDRESS),
                phoneAddresses = emptySet(),
            ),
        )
        val adapter = GkuiWirelessBluetoothAdapter(
            lookup = lookup,
            connectEndpoint = { endpoint, address ->
                assertEquals(WirelessBluetoothServiceEndpoints.SERIAL_PORT, endpoint)
                addresses += address
                stream
            },
            profileRelease = GkuiBluetoothProfileRelease(FakeProfileControl()),
        )

        val connection = adapter.connect(
            device = WirelessBluetoothDevice(ADDRESS, "Driver", connected = true),
            endpoint = WirelessBluetoothServiceEndpoints.SERIAL_PORT,
        )

        assertSame(stream, connection.stream)
        assertEquals(listOf(ADDRESS), addresses)
        assertEquals(listOf(3_000L), lookup.profileTimeouts)
    }

    @Test
    fun anyAudioProfileEndpointRejectsAPhoneThatIsNotOnEitherAudioProfile() {
        var connections = 0
        val adapter = GkuiWirelessBluetoothAdapter(
            lookup = FakeLookup(
                devices = emptyList(),
                profiles = GkuiAudioProfileSnapshot(
                    mediaAddresses = setOf("AA:BB:CC:DD:EE:02"),
                    phoneAddresses = emptySet(),
                ),
            ),
            connectEndpoint = { _, _ ->
                connections += 1
                FakeStream()
            },
            profileRelease = GkuiBluetoothProfileRelease(FakeProfileControl()),
        )

        val error = assertThrows(WirelessBluetoothConnectException::class.java) {
            adapter.connect(
                device = WirelessBluetoothDevice(ADDRESS, "Driver", connected = false),
                endpoint = WirelessBluetoothServiceEndpoints.SERIAL_PORT,
            )
        }

        assertEquals(WirelessBluetoothFailureKind.DEVICE_NOT_CONNECTED, error.kind)
        assertEquals(0, connections)
    }

    @Test
    fun invalidAddressFailsBeforeOpeningGoc() {
        var connections = 0
        val adapter = adapter(FakeLookup(emptyList())) {
            connections += 1
            FakeStream()
        }

        assertThrows(IOException::class.java) {
            adapter.connect(
                WirelessBluetoothDevice("invalid", "Driver", connected = true),
                endpoint = WirelessBluetoothServiceEndpoints.ACCESSORY_CONTROL,
            )
        }
        assertEquals(0, connections)
    }

    @Test
    fun unknownEndpointIsRejectedWithoutFallingBackToEitherGocService() {
        var iap2Connections = 0
        var serialConnections = 0
        val adapter = GkuiWirelessBluetoothAdapter(
            lookup = FakeLookup(emptyList()),
            connectEndpoint = { endpoint, _ ->
                when (endpoint) {
                    WirelessBluetoothServiceEndpoints.ACCESSORY_CONTROL ->
                        iap2Connections += 1
                    WirelessBluetoothServiceEndpoints.SERIAL_PORT ->
                        serialConnections += 1
                    else -> throw IOException("unsupported endpoint")
                }
                FakeStream()
            },
            profileRelease = GkuiBluetoothProfileRelease(FakeProfileControl()),
        )

        val error = assertThrows(WirelessBluetoothConnectException::class.java) {
            adapter.connect(
                device = WirelessBluetoothDevice(ADDRESS, "Driver", connected = true),
                endpoint = WirelessBluetoothEndpoint(
                    UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
                    WirelessBluetoothPeerRequirement.ANY_AUDIO_PROFILE,
                    unavailableLocalAddress = "00:00:00:00:00:00",
                ),
            )
        }

        assertEquals(WirelessBluetoothFailureKind.TRANSPORT_CONNECT, error.kind)
        assertEquals(0, iap2Connections)
        assertEquals(0, serialConnections)
    }

    @Test
    fun gocFailureForbidsTryingAnotherPhone() {
        val adapter = adapter(FakeLookup(emptyList())) {
            throw IOException("daemon rejected request")
        }

        val error = assertThrows(WirelessBluetoothConnectException::class.java) {
            adapter.connect(
                WirelessBluetoothDevice(ADDRESS, "Driver", connected = true),
                endpoint = WirelessBluetoothServiceEndpoints.ACCESSORY_CONTROL,
            )
        }

        assertEquals(false, error.mayTryNextDevice)
    }

    @Test
    fun closeReleasesTheEcarxLookup() {
        val lookup = FakeLookup(emptyList())
        val adapter = adapter(lookup) { FakeStream() }

        adapter.close()

        assertTrue(lookup.closed)
    }

    @Test
    fun handoffReleasesProfilesOnlyForTheSelectedConnectedPhone() {
        val control = FakeProfileControl()
        val lookup = FakeLookup(
            devices = emptyList(),
            profiles = GkuiAudioProfileSnapshot(
                mediaAddresses = setOf(ADDRESS),
                phoneAddresses = setOf(ADDRESS),
            ),
        )
        val adapter = adapter(lookup, control) { FakeStream() }

        val result = adapter.completeHandoff(
            WirelessBluetoothDevice(ADDRESS, "Driver", connected = true),
            isCancelled = { false },
        )

        assertEquals(
            WirelessBluetoothHandoffResult.Completed("all_profiles apiReply=0"),
            result,
        )
        assertEquals(listOf("ready", "disconnect-all"), control.calls)
        assertEquals(listOf(3_000L), lookup.profileTimeouts)
    }

    private fun adapter(
        lookup: FakeLookup,
        connect: (String) -> BlockingDuplexByteStream,
    ): GkuiWirelessBluetoothAdapter =
        adapter(lookup, FakeProfileControl(), connect)

    private fun adapter(
        lookup: FakeLookup,
        control: GkuiBluetoothProfileControl,
        connect: (String) -> BlockingDuplexByteStream,
    ): GkuiWirelessBluetoothAdapter =
        GkuiWirelessBluetoothAdapter(
            lookup = lookup,
            connectEndpoint = { _, address -> connect(address) },
            profileRelease = GkuiBluetoothProfileRelease(control),
        )

    private class FakeLookup(
        private val devices: List<WirelessBluetoothDevice>,
        private val profiles: GkuiAudioProfileSnapshot =
            GkuiAudioProfileSnapshot(emptySet(), emptySet()),
    ) : GkuiConnectedPhoneLookup {
        val timeouts = mutableListOf<Long>()
        val requirements = mutableListOf<GkuiConnectedPhoneRequirement>()
        val profileTimeouts = mutableListOf<Long>()
        var closed = false

        override fun connectedDevices(
            timeoutMillis: Long,
            requirement: GkuiConnectedPhoneRequirement,
        ): List<WirelessBluetoothDevice> {
            timeouts += timeoutMillis
            requirements += requirement
            return devices
        }

        override fun connectedAudioProfiles(timeoutMillis: Long): GkuiAudioProfileSnapshot {
            profileTimeouts += timeoutMillis
            return profiles
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeProfileControl : GkuiBluetoothProfileControl {
        val calls = mutableListOf<String>()

        override fun awaitBluetoothServiceReady(timeoutMillis: Long): Boolean {
            calls += "ready"
            return true
        }

        override fun disconnectAllProfiles(): Any {
            calls += "disconnect-all"
            return 0
        }
    }

    private class FakeStream : BlockingDuplexByteStream {
        override fun send(data: ByteArray) = Unit

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? = null

        override fun close() = Unit
    }

    private companion object {
        const val ADDRESS = "AA:BB:CC:DD:EE:01"
    }
}
