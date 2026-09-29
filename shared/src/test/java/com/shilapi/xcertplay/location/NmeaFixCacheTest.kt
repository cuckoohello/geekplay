package com.shilapi.xcertplay.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NmeaFixCacheTest {
    @Test
    fun emitsOriginalValidGgaAndRmcAsCrlfPair() {
        val cache = NmeaFixCache()
        val gga = sentence(
            "GNGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,",
        )
        val rmc = sentence(
            "GNRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W",
        )

        assertTrue(cache.add(gga, receivedElapsedRealtimeMillis = 10_000L))
        assertTrue(cache.add(rmc, receivedElapsedRealtimeMillis = 10_050L))

        val fix = cache.latestFix(
            nowElapsedRealtimeMillis = 10_100L,
            maximumAgeMillis = 3_000L,
        )
        assertNotNull(fix)
        assertEquals("$gga\r\n$rmc\r\n", fix!!.nmea)
        assertEquals(48.1173, fix.latitudeDegrees, 0.000001)
        assertEquals(11.5166667, fix.longitudeDegrees, 0.000001)
        assertEquals(545.4, fix.altitudeMeters!!, 0.0)
        assertEquals(84.4, fix.bearingDegrees!!, 0.0)
        assertEquals(11.5235556, fix.speedMetersPerSecond!!, 0.000001)
    }

    @Test
    fun rejectsBadChecksum() {
        val cache = NmeaFixCache()
        val valid = sentence(
            "GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,",
        )
        val invalid = valid.dropLast(2) + "00"

        assertFalse(cache.add(invalid, receivedElapsedRealtimeMillis = 10_000L))
        assertTrue(cache.hasRecentInput(10_000L, maximumAgeMillis = 3_000L))
        assertNull(cache.latestFix(10_000L, maximumAgeMillis = 3_000L))
    }

    @Test
    fun badCurrentChecksumClearsPreviouslyValidSentence() {
        val cache = NmeaFixCache()
        val gga = sentence(
            "GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,",
        )
        cache.add(gga, receivedElapsedRealtimeMillis = 10_000L)
        cache.add(
            sentence("GPRMC,123519,A,4807.038,N,01131.000,E,0.0,0.0,230394,,"),
            receivedElapsedRealtimeMillis = 10_050L,
        )
        assertNotNull(cache.latestFix(10_100L, maximumAgeMillis = 3_000L))

        assertFalse(
            cache.add(
                gga.dropLast(2) + "00",
                receivedElapsedRealtimeMillis = 11_000L,
            ),
        )
        assertNull(cache.latestFix(11_000L, maximumAgeMillis = 3_000L))
    }

    @Test
    fun rejectsGgaWithoutFixQuality() {
        val cache = NmeaFixCache()

        assertFalse(
            cache.add(
                sentence("GPGGA,123519,4807.038,N,01131.000,E,0,00,9.9,0.0,M,0.0,M,,"),
                receivedElapsedRealtimeMillis = 10_000L,
            ),
        )
        assertTrue(
            cache.add(
                sentence("GPRMC,123519,A,4807.038,N,01131.000,E,0.0,0.0,230394,,"),
                receivedElapsedRealtimeMillis = 10_050L,
            ),
        )
        assertNull(cache.latestFix(10_100L, maximumAgeMillis = 3_000L))
    }

    @Test
    fun rejectsVoidRmcStatus() {
        val cache = NmeaFixCache()

        assertTrue(
            cache.add(
                sentence("GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,0.0,M,,"),
                receivedElapsedRealtimeMillis = 10_000L,
            ),
        )
        assertFalse(
            cache.add(
                sentence("GPRMC,123519,V,4807.038,N,01131.000,E,0.0,0.0,230394,,"),
                receivedElapsedRealtimeMillis = 10_050L,
            ),
        )
        assertNull(cache.latestFix(10_100L, maximumAgeMillis = 3_000L))
    }

    @Test
    fun invalidCurrentRmcClearsPreviouslyValidRmc() {
        val cache = NmeaFixCache()
        assertTrue(
            cache.add(
                sentence("GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,0.0,M,,"),
                receivedElapsedRealtimeMillis = 10_000L,
            ),
        )
        assertTrue(
            cache.add(
                sentence("GPRMC,123519,A,4807.038,N,01131.000,E,0.0,0.0,230394,,"),
                receivedElapsedRealtimeMillis = 10_050L,
            ),
        )
        assertNotNull(cache.latestFix(10_100L, maximumAgeMillis = 3_000L))

        assertFalse(
            cache.add(
                sentence("GPRMC,123520,V,4807.038,N,01131.000,E,0.0,0.0,230394,,"),
                receivedElapsedRealtimeMillis = 11_000L,
            ),
        )
        assertNull(cache.latestFix(11_000L, maximumAgeMillis = 3_000L))
    }

    @Test
    fun invalidCurrentGgaClearsPreviouslyValidGga() {
        val cache = NmeaFixCache()
        assertTrue(
            cache.add(
                sentence("GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,0.0,M,,"),
                receivedElapsedRealtimeMillis = 10_000L,
            ),
        )
        assertTrue(
            cache.add(
                sentence("GPRMC,123519,A,4807.038,N,01131.000,E,0.0,0.0,230394,,"),
                receivedElapsedRealtimeMillis = 10_050L,
            ),
        )
        assertNotNull(cache.latestFix(10_100L, maximumAgeMillis = 3_000L))

        assertFalse(
            cache.add(
                sentence("GPGGA,123520,4807.038,N,01131.000,E,0,00,9.9,0.0,M,0.0,M,,"),
                receivedElapsedRealtimeMillis = 11_000L,
            ),
        )
        assertNull(cache.latestFix(11_000L, maximumAgeMillis = 3_000L))
    }

    @Test
    fun rejectsGgaAndRmcFromDifferentUtcSeconds() {
        val cache = NmeaFixCache()
        cache.add(
            sentence("GPGGA,123519.00,4807.038,N,01131.000,E,1,08,0.9,545.4,M,0.0,M,,"),
            receivedElapsedRealtimeMillis = 10_000L,
        )
        cache.add(
            sentence("GPRMC,123520.00,A,4807.038,N,01131.000,E,0.0,0.0,230394,,"),
            receivedElapsedRealtimeMillis = 10_050L,
        )

        assertNull(cache.latestFix(10_100L, maximumAgeMillis = 3_000L))
    }

    @Test
    fun rejectsZeroCoordinateFixes() {
        val cache = NmeaFixCache()

        assertFalse(
            cache.add(
                sentence("GPGGA,123519,0000.000,N,00000.000,E,1,08,0.9,0.0,M,0.0,M,,"),
                receivedElapsedRealtimeMillis = 10_000L,
            ),
        )
        assertFalse(
            cache.add(
                sentence("GPRMC,123519,A,0000.000,N,00000.000,E,0.0,0.0,230394,,"),
                receivedElapsedRealtimeMillis = 10_050L,
            ),
        )
    }

    @Test
    fun expiresRawPairUsingMonotonicReceiptTime() {
        val cache = NmeaFixCache()
        cache.add(
            sentence("GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,0.0,M,,"),
            receivedElapsedRealtimeMillis = 10_000L,
        )
        cache.add(
            sentence("GPRMC,123519,A,4807.038,N,01131.000,E,0.0,0.0,230394,,"),
            receivedElapsedRealtimeMillis = 10_050L,
        )

        assertNull(
            cache.latestFix(
                nowElapsedRealtimeMillis = 13_051L,
                maximumAgeMillis = 3_000L,
            ),
        )
        assertFalse(cache.hasRecentInput(13_051L, maximumAgeMillis = 3_000L))
    }

    private fun sentence(body: String): String {
        var checksum = 0
        for (character in body) checksum = checksum xor character.code
        return "\$$body*${"%02X".format(checksum)}"
    }
}
