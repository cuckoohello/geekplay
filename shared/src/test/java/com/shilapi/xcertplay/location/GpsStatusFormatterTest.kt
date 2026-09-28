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

    private fun fix(latitude: Double, longitude: Double) = GpsLocationFix(
        latitudeDegrees = latitude,
        longitudeDegrees = longitude,
        altitudeMeters = null,
        bearingDegrees = null,
        speedMetersPerSecond = null,
        accuracyMeters = null,
        timestampMillis = 0,
    )
}
