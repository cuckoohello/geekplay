package com.shilapi.xcertplay.network

import org.junit.Assert.assertEquals
import org.junit.Test

class EcarxConnectedIphoneLookupTest {
    @Test
    fun reportsA2dpAndHfpConnectionsIndependently() {
        val profiles = connectedAudioProfilesFromApis(
            hfpApi = FakeProfile(FakeDevice("AA:BB:CC:DD:EE:01", "Calls")),
            a2dpApi = FakeProfile(FakeDevice("AA:BB:CC:DD:EE:02", "Music")),
        )

        assertEquals(
            setOf("AA:BB:CC:DD:EE:02"),
            profiles.mediaAddresses,
        )
        assertEquals(
            setOf("AA:BB:CC:DD:EE:01"),
            profiles.phoneAddresses,
        )
        assertEquals(WirelessBluetoothBackendType.GOC, profiles.backend)
    }

    @Test
    fun returnsOnlyDevicesConnectedToBothPhoneProfiles() {
        val candidates = connectedDevicesFromProfileApis(
            hfpApi = FakeProfile(
                FakeDevice("AA:BB:CC:DD:EE:01", "Alice's iPhone"),
                FakeDevice("AA:BB:CC:DD:EE:02", "Calls only"),
            ),
            a2dpApi = FakeProfile(
                FakeDevice("aa:bb:cc:dd:ee:01", "Alice's iPhone"),
                FakeDevice("AA:BB:CC:DD:EE:03", "Music only"),
            ),
        )

        assertEquals(
            listOf(WirelessBluetoothDevice("AA:BB:CC:DD:EE:01", "Alice's iPhone")),
            candidates,
        )
    }

    @Test
    fun keepsDistinctAddressesWhenNamesMatch() {
        val candidates = connectedDevicesFromProfileApis(
            hfpApi = FakeProfile(
                FakeDevice("AA:BB:CC:DD:EE:02", "iPhone"),
                FakeDevice("AA:BB:CC:DD:EE:01", "iPhone"),
            ),
            a2dpApi = FakeProfile(
                FakeDevice("AA:BB:CC:DD:EE:01", "iPhone"),
                FakeDevice("AA:BB:CC:DD:EE:02", "iPhone"),
            ),
        )

        assertEquals(
            listOf(
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:01", "iPhone"),
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:02", "iPhone"),
            ),
            candidates,
        )
    }

    @Test
    fun usesTheOtherProfileNameWhenOneIsBlank() {
        val candidates = connectedDevicesFromProfileApis(
            hfpApi = FakeProfile(FakeDevice("AA:BB:CC:DD:EE:01", "")),
            a2dpApi = FakeProfile(FakeDevice("AA:BB:CC:DD:EE:01", "Road iPhone")),
        )

        assertEquals("Road iPhone", candidates.single().name)
    }

    @Test
    fun fallsBackToAdapterRemoteNameWhenBothProfileNamesAreBlank() {
        val queried = mutableListOf<String>()
        val candidates = connectedDevicesFromProfileApis(
            hfpApi = FakeProfile(FakeDevice("AA:BB:CC:DD:EE:01", "")),
            a2dpApi = FakeProfile(FakeDevice("AA:BB:CC:DD:EE:01", "")),
        ) { address ->
            queried += address
            "Alice's iPhone"
        }

        assertEquals("Alice's iPhone", candidates.single().name)
        assertEquals(listOf("AA:BB:CC:DD:EE:01"), queried)
    }

    @Test
    fun keepsBlankNameWhenAdapterRemoteNameIsAlsoMissing() {
        val candidates = connectedDevicesFromProfileApis(
            hfpApi = FakeProfile(FakeDevice("AA:BB:CC:DD:EE:01", "")),
            a2dpApi = FakeProfile(FakeDevice("AA:BB:CC:DD:EE:01", "")),
        ) { null }

        assertEquals("", candidates.single().name)
    }

    @Test
    fun skipsAdapterLookupWhenProfileNameIsAlreadyKnown() {
        val queried = mutableListOf<String>()
        val candidates = connectedDevicesFromProfileApis(
            hfpApi = FakeProfile(FakeDevice("AA:BB:CC:DD:EE:01", "Alice's iPhone")),
            a2dpApi = FakeProfile(FakeDevice("AA:BB:CC:DD:EE:01", "")),
        ) { address ->
            queried += address
            "Should Not Be Used"
        }

        assertEquals("Alice's iPhone", candidates.single().name)
        assertEquals(emptyList<String>(), queried)
    }

    @Test
    fun queryBtRemoteDeviceNameInvokesReflectedMethod() {
        val stub = object {
            var lastAddress: String? = null
            fun getBtRemoteDeviceName(address: String): String {
                lastAddress = address
                return "Alice's iPhone"
            }
        }

        val name = queryBtRemoteDeviceName(stub, "AA:BB:CC:DD:EE:01")

        assertEquals("Alice's iPhone", name)
        assertEquals("AA:BB:CC:DD:EE:01", stub.lastAddress)
    }

    @Test
    fun queryBtRemoteDeviceNameReturnsNullForBlankReply() {
        val stub = object {
            fun getBtRemoteDeviceName(@Suppress("UNUSED_PARAMETER") address: String): String = ""
        }

        assertEquals(null, queryBtRemoteDeviceName(stub, "AA:BB:CC:DD:EE:01"))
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
}
