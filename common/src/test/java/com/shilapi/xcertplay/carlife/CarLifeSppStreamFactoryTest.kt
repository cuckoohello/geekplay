package com.shilapi.xcertplay.carlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class CarLifeSppStreamFactoryTest {
    @Test
    fun platformFactoryKeepsGocAndStandardAndroidBackendsSeparate() {
        val gocFactory = CarLifeSppStreamFactory { _, _ -> error("not called") }
        val androidFactory = CarLifeSppStreamFactory { _, _ -> error("not called") }

        assertSame(
            gocFactory,
            selectCarLifeSppFactory(
                useGocBackend = true,
                gocFactory = gocFactory,
                androidFactory = androidFactory,
            ),
        )
        assertSame(
            androidFactory,
            selectCarLifeSppFactory(
                useGocBackend = false,
                gocFactory = gocFactory,
                androidFactory = androidFactory,
            ),
        )
    }

    @Test
    fun gocAddressAcceptsSelectedPhoneFromEitherAudioProfile() {
        assertEquals(
            "AA:BB:CC:DD:EE:01",
            selectConnectedGocCarLifeAddress(
                configuredAddress = "aa-bb-cc-dd-ee-01",
                mediaProfileAddresses = setOf("AA:BB:CC:DD:EE:01"),
                phoneProfileAddresses = emptySet(),
            ),
        )
        assertEquals(
            "AA:BB:CC:DD:EE:02",
            selectConnectedGocCarLifeAddress(
                configuredAddress = "AA:BB:CC:DD:EE:02",
                mediaProfileAddresses = emptySet(),
                phoneProfileAddresses = setOf("aa:bb:cc:dd:ee:02"),
            ),
        )
    }

    @Test
    fun gocAddressRejectsStaleSelectionWhenAnotherPhoneIsConnected() {
        assertNull(
            selectConnectedGocCarLifeAddress(
                configuredAddress = "AA:BB:CC:DD:EE:01",
                mediaProfileAddresses = setOf("AA:BB:CC:DD:EE:02"),
                phoneProfileAddresses = setOf("AA:BB:CC:DD:EE:02"),
            ),
        )
    }

    @Test
    fun connectedAddressPrefersBothAudioProfiles() {
        assertEquals(
            "AA:BB:CC:DD:EE:01",
            selectConnectedCarLifeAddress(
                configuredAddress = "aa-bb-cc-dd-ee-01",
                connectedDeviceAddresses = setOf("AA:BB:CC:DD:EE:01"),
                mediaProfileAddresses = setOf("AA:BB:CC:DD:EE:01"),
                phoneProfileAddresses = setOf("AA:BB:CC:DD:EE:01"),
            ),
        )
        assertNull(
            selectConnectedCarLifeAddress(
                configuredAddress = "AA:BB:CC:DD:EE:02",
                connectedDeviceAddresses = setOf("AA:BB:CC:DD:EE:01"),
                mediaProfileAddresses = emptySet(),
                phoneProfileAddresses = emptySet(),
            ),
        )
    }

    @Test
    fun connectedAddressFallsBackToSingleAclDeviceWhenProfilesAreHidden() {
        assertEquals(
            "AA:BB:CC:DD:EE:01",
            selectConnectedCarLifeAddress(
                configuredAddress = null,
                connectedDeviceAddresses = setOf("AA:BB:CC:DD:EE:01"),
                mediaProfileAddresses = emptySet(),
                phoneProfileAddresses = emptySet(),
            ),
        )
        assertNull(
            selectConnectedCarLifeAddress(
                configuredAddress = null,
                connectedDeviceAddresses = setOf(
                    "AA:BB:CC:DD:EE:01",
                    "AA:BB:CC:DD:EE:02",
                ),
                mediaProfileAddresses = emptySet(),
                phoneProfileAddresses = emptySet(),
            ),
        )
    }

    @Test
    fun standardAndroidUsesBluetoothSerialPortProfileUuid() {
        assertEquals(
            "00001101-0000-1000-8000-00805f9b34fb",
            AndroidCarLifeSppStreamFactory.SERIAL_PORT_UUID.toString(),
        )
    }

}
