package com.geekplay.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayTracePolicyTest {
    @Test
    fun touchReportsSkipPerFrameProtocolTracing() {
        assertFalse(shouldTraceAirPlayEventCommand("hidSendReport"))
        assertTrue(shouldTraceAirPlayEventCommand("requestSiri"))
        assertTrue(shouldTraceAirPlayEventCommand(null))
    }

    @Test
    fun protocolHexTraceIsBounded() {
        val payload = ByteArray(300) { it.toByte() }

        val trace = payload.toTraceHex(maxBytes = 4)

        assertEquals("00010203...(+296B)", trace)
    }
}
