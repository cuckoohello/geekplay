package com.shilapi.xcertplay.vehicle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class E01VehicleStatusProviderTest {
    @Test
    fun decodesOnlyValuesReportedByIap2() {
        val reading = E01VehicleStatusDecoder.decode(
            responses = mapOf(
                25 to payload(25, 3 to 0x02, 4 to 0xac),
                7 to payload(7, 10 to 0x01, 11 to 0x41),
                3 to payload(3, 22 to 1),
                24 to payload(24, 2 to 0x01, 3 to 0xe2, 4 to 0x40),
            ),
            capturedElapsedRealtimeMillis = 12_345L,
        )!!

        assertEquals(68.4, reading.status.batteryPercent!!, 0.0)
        assertEquals(321, reading.status.rangeKm)
        assertTrue(reading.status.charging!!)
        assertEquals(12_345L, reading.capturedElapsedRealtimeMillis)
        assertEquals(listOf(3, 7, 25), E01VehicleStatusProvider.STATUS_SUBCODES)
    }

    @Test
    fun mapsKnownChargingStatesWithoutInventingErrorState() {
        assertEquals(true, decodeCharging(1))
        assertEquals(false, decodeCharging(2))
        assertEquals(false, decodeCharging(7))
        assertNull(decodeCharging(3))
        assertNull(decodeCharging(6))
    }

    @Test
    fun rejectsShortMismatchedAndOutOfRangePayloads() {
        assertNull(
            E01VehicleStatusDecoder.decode(
                responses = mapOf(
                    25 to payload(25, 3 to 0x03, 4 to 0xe9),
                    7 to payload(8, 10 to 0x01, 11 to 0x41),
                    3 to byteArrayOf(3),
                ),
                capturedElapsedRealtimeMillis = 1L,
            ),
        )
    }

    @Test
    fun acceptsChargingAsAStandaloneIap2Reading() {
        val reading = E01VehicleStatusDecoder.decode(
            responses = mapOf(3 to payload(3, 22 to 1)),
            capturedElapsedRealtimeMillis = 1L,
        )!!

        assertTrue(reading.status.charging!!)
        assertNull(reading.status.batteryPercent)
        assertNull(reading.status.rangeKm)
    }

    @Test
    fun rejectsStaleAndClockInvalidReadings() {
        val reading = E01VehicleStatusDecoder.decode(
            responses = mapOf(25 to payload(25, 3 to 0x02, 4 to 0x26)),
            capturedElapsedRealtimeMillis = 1_000L,
        )!!

        assertEquals(
            55.0,
            reading.freshSnapshot(
                nowElapsedRealtimeMillis = 90_999L,
                staleAfterMillis = 90_000L,
            )!!.batteryPercent!!,
            0.0,
        )
        assertNull(
            reading.freshSnapshot(
                nowElapsedRealtimeMillis = 91_001L,
                staleAfterMillis = 90_000L,
            ),
        )
        assertNull(
            reading.freshSnapshot(
                nowElapsedRealtimeMillis = 999L,
                staleAfterMillis = 90_000L,
            ),
        )
    }

    private fun decodeCharging(raw: Int): Boolean? =
        E01VehicleStatusDecoder.decode(
            responses = mapOf(3 to payload(3, 22 to raw)),
            capturedElapsedRealtimeMillis = 1L,
        )?.status?.charging

    private fun payload(
        subcode: Int,
        vararg values: Pair<Int, Int>,
    ): ByteArray = ByteArray(E01VehicleStatusProvider.RPC_DATA_LENGTH).also { bytes ->
        bytes[0] = subcode.toByte()
        values.forEach { (index, value) -> bytes[index] = value.toByte() }
    }
}
