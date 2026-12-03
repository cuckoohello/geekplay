package com.geekplay.transport

import com.geekplay.iap2.body.Iap2BodyReader
import com.geekplay.iap2.catalog.Iap2Endpoints
import com.geekplay.iap2.message.Iap2ControlMessages
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Iap2RouteGuidanceHandshakeTest {
    @Test
    fun wiredAndWirelessIdentificationDeclareTheNavigationDisplay() {
        for (wireless in listOf(null, Iap2WirelessIdentification("02:00:00:00:00:01", "HeadUnit"))) {
            val frame = Iap2IdentificationClient.identificationInformation(identity(wireless))
            val display = Iap2BodyReader.of(frame).group(30)

            assertEquals(42, display.u16(0))
            assertEquals("RouteGuidance", display.string(1))
            assertEquals(64, display.u16(2))
            assertEquals(64, display.u16(4))
            assertEquals(8, display.u16(6))
        }
    }

    @Test
    fun routeSubscriptionTargetsTheDisplayAndRequestsBothUpdateTypes() {
        val request = Iap2ControlMessages.subscriptions()
            .single { it.messageId == Iap2Endpoints.START_ROUTE_GUIDANCE_UPDATES.id }

        assertArrayEquals(
            byteArrayOf(0, 6, 0, 0, 0, 42, 0, 4, 0, 1, 0, 4, 0, 2),
            request.payload,
        )
        val identification = Iap2IdentificationClient.identificationInformation(identity(null))
        val componentId = Iap2BodyReader.of(identification).group(30).u16(0)
        assertEquals(componentId, Iap2BodyReader.of(request).u16(0))
        assertEquals(
            request,
            Iap2WiredControlClient.subscriptions()
                .single { it.messageId == Iap2Endpoints.START_ROUTE_GUIDANCE_UPDATES.id },
        )
    }

    private fun identity(wireless: Iap2WirelessIdentification?) = Iap2IdentificationConfig(
        name = "HeadUnit",
        modelIdentifier = "Receiver",
        manufacturer = "GeekPlay",
        serialNumber = "test",
        firmwareVersion = "1.0",
        hardwareVersion = "1.0",
        carPlayUsbInterfaceNumber = 1,
        wireless = wireless,
    )
}
