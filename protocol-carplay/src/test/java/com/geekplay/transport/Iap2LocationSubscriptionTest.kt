package com.geekplay.transport

import com.geekplay.iap2.message.Iap2Messages
import com.geekplay.iap2.wire.Iap2ParameterList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2LocationSubscriptionTest {
    @Test
    fun onlyRequestedSentencesAreSentAtTheRequestedMinimumInterval() {
        var now = 100L
        val subscription = Iap2LocationSubscription { now }
        assertTrue(
            subscription.request(
                Iap2Messages.buildRaw(0xfffa) {
                    void(1)
                    u32(0x8001, 2_000)
                },
            ),
        )
        val nmea = "\$GPGGA,x\r\n\$GPRMC,x\r\n\$PASCD,x\r\n"

        assertEquals("\$GPGGA,x\r\n", subscription.filter(nmea))
        now += 1_999
        assertNull(subscription.filter(nmea))
        now += 1
        assertEquals("\$GPGGA,x\r\n", subscription.filter(nmea))
    }

    @Test
    fun malformedSelectorOrIntervalRevokesThePreviousAuthorization() {
        val subscription = Iap2LocationSubscription { 100L }
        assertTrue(subscription.request(Iap2Messages.buildRaw(0xfffa) { void(1) }))

        assertFalse(subscription.request(Iap2Messages.buildRaw(0xfffa) { u8(1, 1) }))
        assertTrue(subscription.components.isEmpty())
        assertFalse(
            subscription.request(
                Iap2Messages.buildRaw(0xfffa) {
                    void(1)
                    u16(0x8001, 20)
                },
            ),
        )
        assertTrue(subscription.components.isEmpty())
    }

    @Test
    fun unadvertisedVehicleSpeedSelectorIsNotAcceptedByTheGpsProvider() {
        val subscription = Iap2LocationSubscription { 100L }

        assertFalse(subscription.request(Iap2Messages.buildRaw(0xfffa) { void(4) }))
        assertNull(subscription.filter("\$PASCD,unavailable\r\n"))
    }

    @Test
    fun multipleSentencesUseRepeatedNmeaParameters() {
        val fields = Iap2ParameterList.parse(
            Iap2LocationMessages.locationInformation(
                "\$GPGGA,x\r\n\$GPRMC,x\r\n",
            ).payload,
        ).asList()

        assertEquals(listOf(0, 0), fields.map { it.id })
        assertEquals("\$GPGGA,x\r\n\u0000", fields[0].payload.decodeToString())
        assertEquals("\$GPRMC,x\r\n\u0000", fields[1].payload.decodeToString())
    }
}
