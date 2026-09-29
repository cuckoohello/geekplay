package com.shilapi.xcertplay.network

import org.junit.Assert.assertEquals
import org.junit.Test

class EcarxConnectedIphoneLookupTest {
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
            listOf(EcarxConnectedDevice("AA:BB:CC:DD:EE:01", "Alice's iPhone")),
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
                EcarxConnectedDevice("AA:BB:CC:DD:EE:01", "iPhone"),
                EcarxConnectedDevice("AA:BB:CC:DD:EE:02", "iPhone"),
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
