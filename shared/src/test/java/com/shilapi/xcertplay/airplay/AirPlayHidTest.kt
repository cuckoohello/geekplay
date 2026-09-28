package com.shilapi.xcertplay.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class AirPlayHidTest {
    @Test
    fun mediaTrackIndexesMatchTheConsumerControlDescriptor() {
        assertArrayEquals(
            byteArrayOf(4),
            AirPlayHid.mediaReport(AirPlayHid.MEDIA_NEXT_TRACK_INDEX),
        )
        assertArrayEquals(
            byteArrayOf(5),
            AirPlayHid.mediaReport(AirPlayHid.MEDIA_PREVIOUS_TRACK_INDEX),
        )
        assertArrayEquals(byteArrayOf(0), AirPlayHid.mediaReport(0))
    }
}
