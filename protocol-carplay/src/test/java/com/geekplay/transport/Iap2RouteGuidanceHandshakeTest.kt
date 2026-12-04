package com.geekplay.transport

import com.geekplay.iap2.body.Iap2BodyReader
import com.geekplay.iap2.catalog.Iap2Endpoints
import com.geekplay.iap2.message.Iap2ControlMessages
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class Iap2RouteGuidanceHandshakeTest {
    @Test
    fun wiredAndWirelessIdentificationOmitRouteGuidanceByDefault() {
        for (wireless in listOf(null, Iap2WirelessIdentification("02:00:00:00:00:01", "HeadUnit"))) {
            val body = Iap2BodyReader.of(Iap2IdentificationClient.identificationInformation(identity(wireless)))
            assertFalse(body.has(30))
            assertFalse(body.u16List(6).any { it == 0x5200 || it == 0x5203 })
            assertFalse(body.u16List(7).any { it == 0x5201 || it == 0x5202 })
        }
    }

    @Test
    fun wiredAndWirelessIdentificationDeclareTheNavigationDisplayWhenEnabled() {
        for (wireless in listOf(null, Iap2WirelessIdentification("02:00:00:00:00:01", "HeadUnit"))) {
            val frame = Iap2IdentificationClient.identificationInformation(identity(wireless).copy(routeGuidanceEnabled = true))
            val body = Iap2BodyReader.of(frame)
            val display = body.group(30)

            assertEquals(42, display.u16(0))
            assertEquals("RouteGuidance", display.string(1))
            assertEquals(64, display.u16(2))
            assertEquals(64, display.u16(4))
            assertEquals(8, display.u16(6))
            assertEquals(listOf(0x5200, 0x5203), body.u16List(6).filter { it in 0x5200..0x5203 })
            assertEquals(listOf(0x5201, 0x5202), body.u16List(7).filter { it in 0x5200..0x5203 })
        }
    }

    @Test
    fun routeSubscriptionTargetsTheDisplayAndRequestsBothUpdateTypes() {
        val config = identity(null).copy(routeGuidanceEnabled = true)
        val request = Iap2ControlMessages.subscriptions(config.routeGuidanceEnabled)
            .single { it.messageId == Iap2Endpoints.START_ROUTE_GUIDANCE_UPDATES.id }

        assertArrayEquals(
            byteArrayOf(0, 6, 0, 0, 0, 42, 0, 4, 0, 1, 0, 4, 0, 2),
            request.payload,
        )
        val identification = Iap2IdentificationClient.identificationInformation(config)
        val componentId = Iap2BodyReader.of(identification).group(30).u16(0)
        assertEquals(componentId, Iap2BodyReader.of(request).u16(0))
    }

    @Test
    fun disabledRouteGuidanceKeepsTheOtherFourSubscriptions() {
        val enabled = Iap2ControlMessages.subscriptions(routeGuidanceEnabled = true)
        val disabled = Iap2ControlMessages.subscriptions(routeGuidanceEnabled = false)
        assertEquals(listOf(0x5000, 0xae00, 0x4157, 0x4154), disabled.map { it.messageId })
        assertEquals(enabled.filterNot { it.messageId == Iap2Endpoints.START_ROUTE_GUIDANCE_UPDATES.id }, disabled)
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
