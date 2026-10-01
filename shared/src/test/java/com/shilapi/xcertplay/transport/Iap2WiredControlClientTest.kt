package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.iap2.body.Iap2BodyReader
import com.shilapi.xcertplay.iap2.wire.Iap2ParameterList
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class Iap2WiredControlClientTest {
    @Test
    fun identificationEncodesTheDiscoveredUsbMuxInterfaceNumber() {
        val outer = Iap2BodyReader.of(
            Iap2IdentificationClient.identificationInformation(
                identification(),
                usbHostInterfaceNumber = 7,
            ),
        ).list()
        val usbHostTransport = Iap2ParameterList.parse(
            outer.single { it.id == 16 }.payload,
        ).asList()

        assertArrayEquals(byteArrayOf(7), usbHostTransport.single { it.id == 3 }.payload)
    }

    @Test
    fun wiredIdentificationRejectsAMissingUsbMuxInterfaceNumber() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            Iap2IdentificationClient.identificationInformation(identification())
        }

        assertEquals(
            "Wired identification requires the discovered USBMUX interface number",
            error.message,
        )
    }

    @Test
    fun wiredIdentificationRejectsAnInvalidUsbMuxInterfaceNumber() {
        listOf(-1, 256).forEach { interfaceNumber ->
            assertThrows(IllegalArgumentException::class.java) {
                Iap2IdentificationClient.identificationInformation(
                    identification(),
                    usbHostInterfaceNumber = interfaceNumber,
                )
            }
        }
    }

    @Test
    fun carPlayStartSessionNestsAddressesInsideWiredAttributes() {
        val frame = Iap2WiredControlClient.carPlayStartSession(
            Iap2WiredCarPlayEndpoint(
                ipv6Addresses = listOf("fe80::2"),
                airPlayPort = 7000,
                deviceIdentifier = "02:00:00:00:00:02",
                publicKey = "abcd",
                sourceVersion = "1.0",
            ),
        )

        assertEquals(0x4301, frame.messageId)
        val outer = Iap2BodyReader.of(frame).list()
        val wired = outer.single { it.id == 0 }
        val addresses = Iap2ParameterList.parse(wired.payload).asList()
        assertEquals(1, addresses.size)
        assertEquals(0, addresses.single().id)
        assertArrayEquals("fe80::2\u0000".encodeToByteArray(), addresses.single().payload)
    }

    private fun identification() = Iap2IdentificationConfig(
        name = "test",
        modelIdentifier = "test",
        manufacturer = "test",
        serialNumber = "test",
        firmwareVersion = "1.0",
        hardwareVersion = "1.0",
    )
}
