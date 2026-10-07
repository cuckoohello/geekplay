package com.shilapi.xcertplay.carlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarLifeBridgeEndpointTest {
    @Test
    fun parsesHostAndPort() {
        val endpoint = CarLifeBridgeEndpoint.parse("127.0.0.1:16363")
        assertEquals("127.0.0.1", endpoint?.host)
        assertEquals(16363, endpoint?.port)
    }

    @Test
    fun returnsNullForBlankInput() {
        assertNull(CarLifeBridgeEndpoint.parse(null))
        assertNull(CarLifeBridgeEndpoint.parse(""))
        assertNull(CarLifeBridgeEndpoint.parse("   "))
    }

    @Test
    fun returnsNullForMissingPort() {
        assertNull(CarLifeBridgeEndpoint.parse("127.0.0.1"))
        assertNull(CarLifeBridgeEndpoint.parse("127.0.0.1:"))
        assertNull(CarLifeBridgeEndpoint.parse(":16363"))
    }

    @Test
    fun returnsNullForInvalidPort() {
        assertNull(CarLifeBridgeEndpoint.parse("127.0.0.1:0"))
        assertNull(CarLifeBridgeEndpoint.parse("127.0.0.1:65536"))
        assertNull(CarLifeBridgeEndpoint.parse("127.0.0.1:abc"))
    }
}
