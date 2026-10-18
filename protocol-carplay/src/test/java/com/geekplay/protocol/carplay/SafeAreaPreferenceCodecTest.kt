package com.geekplay.protocol.carplay

import com.geekplay.vehicle.DisplayArea
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SafeAreaPreferenceCodecTest {
    @Test
    fun currentEncodingRoundTripsTheDisplayArea() {
        val area = DisplayArea(100, 200, 900, 700)

        assertEquals("100,200,900,700", SafeAreaPreferenceCodec.encode(area))
        assertEquals(area, SafeAreaPreferenceCodec.decode("100,200,900,700"))
    }

    @Test
    fun invalidStoredValuesAreIgnored() {
        assertNull(SafeAreaPreferenceCodec.decode(null))
        assertNull(SafeAreaPreferenceCodec.decode("1,2,3"))
        assertNull(SafeAreaPreferenceCodec.decode("1,2,1,4"))
        assertNull(SafeAreaPreferenceCodec.decode("left,top,right,bottom"))
    }
}
