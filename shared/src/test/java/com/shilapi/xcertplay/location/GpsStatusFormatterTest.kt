package com.shilapi.xcertplay.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GpsStatusFormatterTest {
    @Test
    fun formatsGpsFixCoordinatesWithStablePrecision() {
        val snapshot = GpsStatusSnapshot(
            state = GpsStatusState.FIXED,
            visibleSatelliteCount = 12,
            satellitesUsedInFix = 8,
            fix = fix(latitude = 30.274084, longitude = 120.155070),
        )

        assertEquals("30.274084, 120.155070", GpsStatusFormatter.coordinates(snapshot))
    }

    @Test
    fun suppressesCoordinatesUntilGpsHasAUsableFix() {
        val snapshot = GpsStatusSnapshot(
            state = GpsStatusState.SEARCHING,
            visibleSatelliteCount = 9,
            satellitesUsedInFix = 0,
            fix = fix(latitude = 30.274084, longitude = 120.155070),
        )

        assertNull(GpsStatusFormatter.coordinates(snapshot))
    }

    @Test
    fun freshnessUsesMonotonicReceiptInsteadOfSkewedWallClock() {
        val receivedElapsedRealtimeMillis = 50_000L

        for (wallClockOffsetMillis in listOf(-8 * HOUR_MILLIS, 8 * HOUR_MILLIS)) {
            val fix = fix(
                latitude = 30.274084,
                longitude = 120.155070,
                timestampMillis = 1_000_000L + wallClockOffsetMillis,
                receivedElapsedRealtimeMillis = receivedElapsedRealtimeMillis,
            )

            assertEquals(
                true,
                isFreshGpsLocationFix(
                    fix = fix,
                    nowElapsedRealtimeMillis = receivedElapsedRealtimeMillis + 5_000L,
                    maximumAgeMillis = 30_000L,
                ),
            )
        }
    }

    @Test
    fun monotonicReceiptExpiresAfterMaximumAge() {
        val fix = fix(
            latitude = 30.274084,
            longitude = 120.155070,
            receivedElapsedRealtimeMillis = 50_000L,
        )

        assertEquals(
            false,
            isFreshGpsLocationFix(
                fix = fix,
                nowElapsedRealtimeMillis = 80_001L,
                maximumAgeMillis = 30_000L,
            ),
        )
    }

    private fun fix(latitude: Double, longitude: Double) = GpsLocationFix(
        latitudeDegrees = latitude,
        longitudeDegrees = longitude,
        altitudeMeters = null,
        bearingDegrees = null,
        speedMetersPerSecond = null,
        accuracyMeters = null,
        timestampMillis = 0,
        receivedElapsedRealtimeMillis = 0,
    )

    private fun fix(
        latitude: Double,
        longitude: Double,
        timestampMillis: Long = 0,
        receivedElapsedRealtimeMillis: Long,
    ) = GpsLocationFix(
        latitudeDegrees = latitude,
        longitudeDegrees = longitude,
        altitudeMeters = null,
        bearingDegrees = null,
        speedMetersPerSecond = null,
        accuracyMeters = null,
        timestampMillis = timestampMillis,
        receivedElapsedRealtimeMillis = receivedElapsedRealtimeMillis,
    )

    private companion object {
        const val HOUR_MILLIS = 60L * 60L * 1_000L
    }
}
