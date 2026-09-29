package com.shilapi.xcertplay.location

import com.shilapi.xcertplay.transport.CarPlayLocationFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AndroidCarPlayLocationProviderTest {
    @Test
    fun selectsNewestReceiptWithoutDependingOnWallClockTimestamp() {
        val selected = newestFreshCarPlayLocationFix(
            samples = sequenceOf(
                sample(latitude = 30.0, receivedMillis = 70_000L, timestampMillis = null),
                sample(
                    latitude = 31.0,
                    receivedMillis = 90_000L,
                    timestampMillis = 100_000L + 8 * HOUR_MILLIS,
                ),
            ),
            nowElapsedRealtimeMillis = 100_000L,
            maximumAgeMillis = 30_000L,
        )

        assertNotNull(selected)
        assertEquals(31.0, selected!!.latitudeDegrees, 0.0)
    }

    @Test
    fun rejectsZeroCoordinatesBeforeTheyCanOverrideAValidFix() {
        val selected = newestFreshCarPlayLocationFix(
            samples = sequenceOf(
                sample(
                    provider = "gps",
                    latitude = 0.0,
                    longitude = 0.0,
                    receivedMillis = 99_000L,
                ),
                sample(
                    provider = "network",
                    latitude = 30.0,
                    longitude = 120.0,
                    receivedMillis = 90_000L,
                ),
            ),
            nowElapsedRealtimeMillis = 100_000L,
            maximumAgeMillis = 30_000L,
        )

        assertNotNull(selected)
        assertEquals(30.0, selected!!.latitudeDegrees, 0.0)
    }

    @Test
    fun prefersFreshGpsOverNewerNetworkFix() {
        val selected = newestFreshCarPlayLocationFix(
            samples = sequenceOf(
                sample(provider = "gps", latitude = 30.0, receivedMillis = 80_000L),
                sample(provider = "network", latitude = 31.0, receivedMillis = 99_000L),
            ),
            nowElapsedRealtimeMillis = 100_000L,
            maximumAgeMillis = 30_000L,
        )

        assertNotNull(selected)
        assertEquals(30.0, selected!!.latitudeDegrees, 0.0)
    }

    @Test
    fun fallsBackToNetworkAfterGpsExpires() {
        val selected = newestFreshCarPlayLocationFix(
            samples = sequenceOf(
                sample(provider = "gps", latitude = 30.0, receivedMillis = 69_999L),
                sample(provider = "network", latitude = 31.0, receivedMillis = 99_000L),
            ),
            nowElapsedRealtimeMillis = 100_000L,
            maximumAgeMillis = 30_000L,
        )

        assertNotNull(selected)
        assertEquals(31.0, selected!!.latitudeDegrees, 0.0)
    }

    @Test
    fun returnsNoFixWhenEveryMonotonicReceiptIsExpired() {
        val selected = newestFreshCarPlayLocationFix(
            samples = sequenceOf(
                sample(latitude = 30.0, receivedMillis = 60_000L),
                sample(latitude = 31.0, receivedMillis = 69_999L),
            ),
            nowElapsedRealtimeMillis = 100_000L,
            maximumAgeMillis = 30_000L,
        )

        assertNull(selected)
    }

    private fun sample(
        provider: String = "network",
        latitude: Double,
        longitude: Double = 120.0,
        receivedMillis: Long,
        timestampMillis: Long? = 100_000L,
    ) = CarPlayLocationSample(
        provider = provider,
        fix = CarPlayLocationFix(
            latitudeDegrees = latitude,
            longitudeDegrees = longitude,
            timestampMillis = timestampMillis,
        ),
        receivedElapsedRealtimeMillis = receivedMillis,
    )

    private companion object {
        const val HOUR_MILLIS = 60L * 60L * 1_000L
    }
}
