package com.geekplay.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class AirPlayHidVehicleInputTest {
    @Test
    fun mediaIndexesRemainCompatibleWithTheAdvertisedCarPlayDescriptor() {
        assertEquals(3, AirPlayHid.MEDIA_PLAY_PAUSE_INDEX)
        assertEquals(4, AirPlayHid.MEDIA_NEXT_TRACK_INDEX)
        assertEquals(5, AirPlayHid.MEDIA_PREVIOUS_TRACK_INDEX)
        assertArrayEquals(
            byteArrayOf(3),
            AirPlayHid.mediaReport(AirPlayHid.MEDIA_PLAY_PAUSE_INDEX),
        )
        assertArrayEquals(
            byteArrayOf(4),
            AirPlayHid.mediaReport(AirPlayHid.MEDIA_NEXT_TRACK_INDEX),
        )
        assertArrayEquals(
            byteArrayOf(5),
            AirPlayHid.mediaReport(AirPlayHid.MEDIA_PREVIOUS_TRACK_INDEX),
        )
    }
}
