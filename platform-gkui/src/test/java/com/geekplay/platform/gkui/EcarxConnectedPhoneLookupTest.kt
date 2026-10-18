package com.geekplay.platform.gkui

import com.geekplay.network.WirelessBluetoothDevice
import org.junit.Assert.assertEquals
import org.junit.Test

class EcarxConnectedPhoneLookupTest {
    @Test
    fun reportsHfpAndA2dpConnectionsIndependentlyForHandoffValidation() {
        val profiles = connectedAudioProfilesFromApis(
            hfpApi = FakeProfile(FakeDevice(ADDRESS_1, "Calls")),
            a2dpApi = FakeProfile(FakeDevice(ADDRESS_2, "Music")),
        )

        assertEquals(setOf(ADDRESS_2), profiles.mediaAddresses)
        assertEquals(setOf(ADDRESS_1), profiles.phoneAddresses)
    }

    @Test
    fun returnsOnlyPhonesConnectedToBothAudioProfiles() {
        val candidates = connectedDevicesFromProfileApis(
            hfpApi = FakeProfile(
                FakeDevice(ADDRESS_1, "Driver"),
                FakeDevice(ADDRESS_2, "Calls only"),
            ),
            a2dpApi = FakeProfile(
                FakeDevice(ADDRESS_1.lowercase(), "Driver"),
                FakeDevice(ADDRESS_3, "Music only"),
            ),
        )

        assertEquals(
            listOf(WirelessBluetoothDevice(ADDRESS_1, "Driver", connected = true)),
            candidates,
        )
    }

    @Test
    fun carLifeCandidatesAcceptEitherConnectedAudioProfile() {
        val candidates = connectedDevicesFromProfileApis(
            hfpApi = FakeProfile(FakeDevice(ADDRESS_1, "Calls only")),
            a2dpApi = FakeProfile(FakeDevice(ADDRESS_2, "Music only")),
            requirement = GkuiConnectedPhoneRequirement.ANY_AUDIO_PROFILE,
        )

        assertEquals(
            listOf(ADDRESS_1, ADDRESS_2),
            candidates.map(WirelessBluetoothDevice::address),
        )
    }

    @Test
    fun keepsDistinctAddressesAndSortsDeterministically() {
        val candidates = connectedDevicesFromProfileApis(
            hfpApi = FakeProfile(
                FakeDevice(ADDRESS_2, "iPhone"),
                FakeDevice(ADDRESS_1, "iPhone"),
            ),
            a2dpApi = FakeProfile(
                FakeDevice(ADDRESS_1, "iPhone"),
                FakeDevice(ADDRESS_2, "iPhone"),
            ),
        )

        assertEquals(listOf(ADDRESS_1, ADDRESS_2), candidates.map { it.address })
    }

    @Test
    fun fallsBackToAdapterNameOnlyWhenProfilesHaveNoName() {
        val queried = mutableListOf<String>()
        val candidates = connectedDevicesFromProfileApis(
            hfpApi = FakeProfile(FakeDevice(ADDRESS_1, "")),
            a2dpApi = FakeProfile(FakeDevice(ADDRESS_1, "")),
        ) { address ->
            queried += address
            "Driver"
        }

        assertEquals("Driver", candidates.single().name)
        assertEquals(listOf(ADDRESS_1), queried)
    }

    @Test
    fun invokesThePublicRemoteNameMethodWhenPresent() {
        val adapter = object {
            var lastAddress: String? = null

            fun getBtRemoteDeviceName(address: String): String {
                lastAddress = address
                return "Driver"
            }
        }

        assertEquals("Driver", queryRemoteDeviceName(adapter, ADDRESS_1))
        assertEquals(ADDRESS_1, adapter.lastAddress)
    }

    class FakeProfile(vararg devices: FakeDevice) {
        private val connected = devices.toList()

        fun getConnectedDevices(): List<FakeDevice> = connected
    }

    class FakeDevice(
        private val address: String,
        private val name: String,
    ) {
        fun getAddress(): String = address

        fun getName(): String = name
    }

    private companion object {
        const val ADDRESS_1 = "AA:BB:CC:DD:EE:01"
        const val ADDRESS_2 = "AA:BB:CC:DD:EE:02"
        const val ADDRESS_3 = "AA:BB:CC:DD:EE:03"
    }
}
