package com.geekplay.airplay

import org.junit.Assert.assertEquals
import org.junit.Test

class CarPlayDisplayScaleTest {
    @Test
    fun scalesHandshakeDisplayAtSupportedSteps() {
        val native = AirPlayDisplayConfig(widthPixels = 1080, heightPixels = 2160)

        val scaled = CarPlayDisplayScale.apply(native, 6)

        assertEquals(648, scaled.widthPixels)
        assertEquals(1296, scaled.heightPixels)
        assertEquals("60%", CarPlayDisplayScale.label(6))
    }

    @Test
    fun clampsScaleToTheUiRange() {
        assertEquals(3, CarPlayDisplayScale.sanitize(0))
        assertEquals(10, CarPlayDisplayScale.sanitize(20))
    }

    @Test
    fun alignsScaledDisplayDimensionsToEvenPixels() {
        val native = AirPlayDisplayConfig(widthPixels = 1920, heightPixels = 978)

        val scaled = CarPlayDisplayScale.apply(native, 7)

        assertEquals(1344, scaled.widthPixels)
        assertEquals(686, scaled.heightPixels)
    }
}
