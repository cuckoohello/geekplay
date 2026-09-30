package com.shilapi.xcertplay.vehicle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class E01VehicleDataDecoderTest {
    @Test
    fun decodesEveryVerifiedVehicleField() {
        val responses = mapOf(
            25 to payload(25, 3 to 0x03, 4 to 0xe8),
            7 to payload(7, 10 to 0x01, 11 to 0xf4),
            3 to payload(3, 22 to 1),
            29 to payload(29, 1 to 1),
            24 to payload(
                24,
                2 to 0x01,
                3 to 0xe2,
                4 to 0x40,
                5 to 0x02,
                6 to 0x8e,
            ),
            19 to payload(19, 4 to 100),
            2 to payload(2, 10 to 0x06, 11 to 0x40),
        )

        val snapshot = E01VehicleDataDecoder.vehicle(responses, 12_345L)!!

        assertEquals(100.0, snapshot.batteryPercent!!, 0.0)
        assertEquals(500, snapshot.estimatedRangeKm)
        assertEquals(E01ChargeState.CHARGING, snapshot.chargeState)
        assertEquals(true, snapshot.chargingConnectorConnected)
        assertEquals(12_345.6, snapshot.odometerKm!!, 0.0)
        assertEquals(6.54, snapshot.averageFuelConsumption!!, 0.0)
        assertEquals(50.0, snapshot.fuelLevel!!, 0.0)
        assertEquals(90.0, snapshot.speedKmh!!, 0.0001)
        assertEquals(12_345L, snapshot.capturedElapsedRealtimeMillis)
    }

    @Test
    fun rejectsShortMismatchedAndOutOfRangeVehiclePayloads() {
        val responses = mapOf(
            25 to payload(25, 3 to 0x03, 4 to 0xe9),
            7 to payload(8, 10 to 0x01, 11 to 0xf4),
            3 to byteArrayOf(3),
            29 to payload(29, 1 to 2),
            24 to payload(24, 5 to 0xff, 6 to 0xff),
            19 to payload(19, 4 to 0xff),
            2 to payload(2, 10 to 0xff, 11 to 0xff),
        )

        val snapshot = E01VehicleDataDecoder.vehicle(responses, 1L)!!

        assertNull(snapshot.batteryPercent)
        assertNull(snapshot.estimatedRangeKm)
        assertNull(snapshot.chargeState)
        assertNull(snapshot.chargingConnectorConnected)
        assertEquals(0.0, snapshot.odometerKm!!, 0.0)
        assertNull(snapshot.averageFuelConsumption)
        assertNull(snapshot.fuelLevel)
        assertNull(snapshot.speedKmh)
    }

    @Test
    fun returnsNullWhenNoVehiclePayloadIsUsable() {
        assertNull(
            E01VehicleDataDecoder.vehicle(
                responses = mapOf(25 to byteArrayOf(25, 0, 0, 0)),
                capturedElapsedRealtimeMillis = 1L,
            ),
        )
    }

    @Test
    fun mapsEveryDocumentedChargeStateWithoutGuessingUnknownValues() {
        val expected = mapOf(
            1 to E01ChargeState.CHARGING,
            2 to E01ChargeState.COMPLETED,
            3 to E01ChargeState.ERROR,
            7 to E01ChargeState.DISCHARGING,
        )
        expected.forEach { (raw, state) ->
            val snapshot = E01VehicleDataDecoder.vehicle(
                responses = mapOf(3 to payload(3, 22 to raw)),
                capturedElapsedRealtimeMillis = 1L,
            )
            assertEquals(state, snapshot!!.chargeState)
        }
        assertNull(
            E01VehicleDataDecoder.vehicle(
                responses = mapOf(3 to payload(3, 22 to 6)),
                capturedElapsedRealtimeMillis = 1L,
            ),
        )
    }

    @Test
    fun decodesVerifiedClimateFieldsAndLowTemperature() {
        val primary = payload(
            17,
            1 to 1,
            9 to 1,
            10 to 0,
            11 to 1,
            13 to 6,
            14 to 1,
            16 to 4,
            17 to 1,
            19 to 17,
            20 to 31,
        )
        val secondary = payload(22, 2 to 1, 3 to 0)

        val snapshot = E01VehicleDataDecoder.climate(
            mapOf(17 to primary, 22 to secondary),
            99L,
        )!!

        assertTrue(snapshot.hvacOn!!)
        assertTrue(snapshot.airConditioningOn!!)
        assertTrue(snapshot.automaticModeOn!!)
        assertFalse(snapshot.maximumCoolingOn!!)
        assertTrue(snapshot.recirculationOn!!)
        assertEquals(6, snapshot.blowerLevel)
        assertEquals(4, snapshot.blowerMode)
        assertTrue(snapshot.dualZoneOn!!)
        assertEquals(25.5, snapshot.leftTemperature!!.celsius!!, 0.0)
        assertFalse(snapshot.leftTemperature.isLow)
        assertNull(snapshot.rightTemperature!!.celsius)
        assertTrue(snapshot.rightTemperature.isLow)
        assertTrue(snapshot.frontDefrostOn!!)
        assertFalse(snapshot.rearDefrostOn!!)
    }

    @Test
    fun radioValidationRejectsUnknownBandsAndInvalidFrequencies() {
        assertNull(E01RadioDataDecoder.station(88_000, 7, "bad", false))
        assertNull(E01RadioDataDecoder.station(531, 0, "bad", false))
        assertNull(E01RadioDataDecoder.station(101_750, 0, "bad step", false))
        assertNull(E01RadioDataDecoder.station(532, 1, "bad step", false))

        val named = listOf(E01RadioDataDecoder.station(101_700, 0, "News", true)!!)
        val snapshot = E01RadioDataDecoder.snapshot(
            bandId = 0,
            frequencyKhz = 101_700,
            status = 0x1001,
            namedStations = named,
            scannedStations = emptyList(),
            favoriteStations = named,
            capturedElapsedRealtimeMillis = 5L,
        )

        assertEquals(E01RadioBand.FM, snapshot.band)
        assertEquals(101_700, snapshot.frequencyKhz)
        assertEquals("News", snapshot.stationName)
        assertEquals(E01RadioPlaybackState.PLAYING, snapshot.playbackState)
        assertEquals(named, snapshot.favoriteStations)
    }

    @Test
    fun vehicleStatusRejectsStaleAndClockInvalidReadings() {
        val reading = E01VehicleSnapshot(
            batteryPercent = 55.0,
            estimatedRangeKm = 280,
            chargeState = E01ChargeState.DISCHARGING,
            chargingConnectorConnected = false,
            odometerKm = null,
            averageFuelConsumption = null,
            fuelLevel = null,
            speedKmh = null,
            capturedElapsedRealtimeMillis = 1_000L,
        )

        val fresh = reading.toVehicleStatusSnapshot(
            nowElapsedRealtimeMillis = 90_999L,
            staleAfterMillis = 90_000L,
        )
        assertEquals(55.0, fresh!!.batteryPercent!!, 0.0)
        assertEquals(false, fresh.charging)

        assertNull(
            reading.toVehicleStatusSnapshot(
                nowElapsedRealtimeMillis = 91_001L,
                staleAfterMillis = 90_000L,
            ),
        )
        assertNull(
            reading.toVehicleStatusSnapshot(
                nowElapsedRealtimeMillis = 999L,
                staleAfterMillis = 90_000L,
            ),
        )
    }

    @Test
    fun mapsEveryRadioServiceStatus() {
        val expected = mapOf(
            0x6000 to E01RadioPlaybackState.IDLE,
            0x1001 to E01RadioPlaybackState.PLAYING,
            0x1000 to E01RadioPlaybackState.PAUSED,
            0x1002 to E01RadioPlaybackState.INTERRUPTED,
            0x2000 to E01RadioPlaybackState.SEEKING,
            0x2001 to E01RadioPlaybackState.SEEKING,
            0x3000 to E01RadioPlaybackState.CAROUSELING,
            0x3001 to E01RadioPlaybackState.CAROUSELING,
            0x4000 to E01RadioPlaybackState.SCANNING,
            0x5000 to E01RadioPlaybackState.MUTED,
            0x7000 to E01RadioPlaybackState.CLOSED,
        )
        expected.forEach { (raw, state) ->
            val snapshot = E01RadioDataDecoder.snapshot(
                bandId = 1,
                frequencyKhz = 999,
                status = raw,
                namedStations = emptyList(),
                scannedStations = emptyList(),
                favoriteStations = emptyList(),
                capturedElapsedRealtimeMillis = 1L,
            )
            assertEquals(state, snapshot.playbackState)
        }
        assertEquals(
            E01RadioPlaybackState.UNKNOWN,
            E01RadioDataDecoder.snapshot(
                bandId = null,
                frequencyKhz = null,
                status = 123,
                namedStations = null,
                scannedStations = null,
                favoriteStations = null,
                capturedElapsedRealtimeMillis = 1L,
            ).playbackState,
        )
    }

    private fun payload(
        subcode: Int,
        vararg values: Pair<Int, Int>,
    ): ByteArray = ByteArray(25).also { bytes ->
        bytes[0] = subcode.toByte()
        values.forEach { (index, value) -> bytes[index] = value.toByte() }
    }
}
