package com.shilapi.xcertplay.vehicle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class E01ExtendedVehicleDataDecoderTest {
    @Test
    fun mapsEveryGearDrivingModeAndPowerState() {
        val gears = listOf(
            E01Gear.PARK,
            E01Gear.REVERSE,
            E01Gear.NEUTRAL,
            E01Gear.DRIVE,
            E01Gear.FIRST,
            E01Gear.SECOND,
            E01Gear.THIRD,
            E01Gear.FOURTH,
            E01Gear.FIFTH,
            E01Gear.SIXTH,
            E01Gear.SEVENTH,
        )
        gears.forEachIndexed { index, expected ->
            val snapshot = E01ExtendedDataDecoder.instrument(
                responses = mapOf(23 to payload(23, 23 to index + 1)),
                capturedElapsedRealtimeMillis = 1L,
            )
            assertEquals(expected, snapshot!!.gear)
        }

        listOf(
            E01DrivingMode.ECO,
            E01DrivingMode.ECO_PLUS,
            E01DrivingMode.SPORT,
        ).forEachIndexed { raw, expected ->
            val snapshot = E01ExtendedDataDecoder.instrument(
                responses = mapOf(4 to payload(4, 18 to raw)),
                capturedElapsedRealtimeMillis = 1L,
            )
            assertEquals(expected, snapshot!!.drivingMode)
        }

        val powerStates = mapOf(
            0 to E01PowerState.OFF,
            1 to E01PowerState.ACC_LIMITED,
            2 to E01PowerState.ACCESSORY,
            4 to E01PowerState.CRANK,
        )
        powerStates.forEach { (raw, expected) ->
            val snapshot = E01ExtendedDataDecoder.instrument(
                responses = mapOf(
                    6 to payload(6, 11 to raw),
                    9 to payload(9, 16 to 0),
                ),
                capturedElapsedRealtimeMillis = 1L,
            )
            assertEquals(expected, snapshot!!.powerState)
        }
        val ready = E01ExtendedDataDecoder.instrument(
            responses = mapOf(
                6 to payload(6, 11 to 0),
                9 to payload(9, 16 to 1),
            ),
            capturedElapsedRealtimeMillis = 1L,
        )
        assertEquals(E01PowerState.READY, ready!!.powerState)
    }

    @Test
    fun decodesEveryDashboardWarningAndTransmissionLevel() {
        val responses = mapOf(
            19 to payload(19, 3 to 1, 5 to 1, 10 to 1, 13 to 1),
            45 to payload(45, 1 to 0xff),
            44 to payload(44, 1 to 1),
            41 to payload(41, 1 to 1),
            50 to payload(50, 1 to 14),
            52 to payload(52, 1 to 1),
            53 to payload(53, 1 to 1),
            46 to payload(46, 1 to 1),
            47 to payload(47, 1 to 2),
            48 to payload(48, 1 to 1),
            49 to payload(49, 1 to 1),
        )

        val warnings = E01ExtendedDataDecoder.instrument(responses, 2L)!!.warnings!!

        assertTrue(warnings.lowFuel!!)
        assertTrue(warnings.engineOilPressure!!)
        assertTrue(warnings.electricBrakeforceDistribution!!)
        assertTrue(warnings.electronicStabilityControl!!)
        assertTrue(warnings.coolantTemperature!!)
        assertTrue(warnings.airbag!!)
        assertTrue(warnings.electricParkingBrake!!)
        assertTrue(warnings.adaptiveCruiseControl!!)
        assertTrue(warnings.laneDeparture!!)
        assertTrue(warnings.hillAssist!!)
        assertTrue(warnings.transmissionControlUnit!!)
        assertEquals(E01WarningLevel.LEVEL_2, warnings.transmissionOvertemperature)

        val clear = E01ExtendedDataDecoder.instrument(
            responses = responses.mapValues { (subcode, _) -> payload(subcode) },
            capturedElapsedRealtimeMillis = 3L,
        )!!.warnings!!
        assertFalse(clear.lowFuel!!)
        assertFalse(clear.transmissionControlUnit!!)
        assertEquals(E01WarningLevel.NONE, clear.transmissionOvertemperature)

        val levelOne = E01ExtendedDataDecoder.instrument(
            responses = mapOf(47 to payload(47, 1 to 1)),
            capturedElapsedRealtimeMillis = 3L,
        )!!.warnings!!
        assertEquals(E01WarningLevel.LEVEL_1, levelOne.transmissionOvertemperature)
    }

    @Test
    fun decodesEveryDoorWindowSunroofAndPositionLight() {
        val snapshot = E01ExtendedDataDecoder.body(
            responses = mapOf(
                57 to payload(57, 1 to 1, 2 to 0, 3 to 1, 4 to 0),
                58 to payload(58, 1 to 1),
                3 to payload(
                    3,
                    14 to 10,
                    15 to 20,
                    16 to 30,
                    17 to 40,
                    18 to 50,
                ),
                28 to payload(28, 1 to 4, 2 to 0, 3 to 1, 4 to 3, 5 to 2),
                2 to payload(2, 9 to 1),
            ),
            capturedElapsedRealtimeMillis = 4L,
        )!!

        assertFalse(snapshot.frontLeftDoorOpen!!)
        assertFalse(snapshot.frontRightDoorOpen!!)
        assertTrue(snapshot.rearLeftDoorOpen!!)
        assertTrue(snapshot.rearRightDoorOpen!!)
        assertTrue(snapshot.tailgateOpen!!)
        assertEquals(E01OpeningState(false, 10, 2), snapshot.frontLeftWindow)
        assertEquals(E01OpeningState(true, 20, 1), snapshot.frontRightWindow)
        assertEquals(E01OpeningState(null, 40, 3), snapshot.rearLeftWindow)
        assertEquals(E01OpeningState(true, 50, 0), snapshot.rearRightWindow)
        assertEquals(E01OpeningState(true, 30, 4), snapshot.sunroof)
        assertTrue(snapshot.positionLightOn!!)
    }

    @Test
    fun decodesExtendedClimateAndCabinEnvironment() {
        val responses = mapOf(
            17 to payload(17, 12 to 1, 15 to 3, 18 to 1),
            18 to payload(
                18,
                4 to 1,
                6 to 0,
                9 to 0x01,
                10 to 0xc2,
                11 to 3,
                15 to 1,
                16 to 1,
            ),
            3 to payload(3, 1 to 1, 2 to 2, 3 to 3, 4 to 4),
            4 to payload(4, 1 to 2),
            20 to payload(20, 1 to 1),
            22 to payload(
                22,
                1 to 0x8f,
                17 to 1,
                18 to 2,
                19 to 3,
            ),
        )

        val climate = E01VehicleDataDecoder.climate(responses, 5L)!!
        assertTrue(climate.rearControlsLocked!!)
        assertEquals(3, climate.ionizerModeRaw)
        assertEquals(1, climate.driverSeatHeatingLevel)
        assertEquals(2, climate.passengerSeatHeatingLevel)
        assertEquals(4, climate.driverSeatVentilationLevel)
        assertEquals(3, climate.passengerSeatVentilationLevel)
        assertEquals(2, climate.driverSeatMassageLevel)
        assertTrue(climate.parkingPreconditioningOn!!)
        assertTrue(climate.ptcHeatingOn!!)
        assertFalse(climate.ecoClimateOn!!)
        assertTrue(climate.seatDisplayRequested!!)

        val environment = E01ExtendedDataDecoder.environment(responses, 5L)!!
        assertEquals(0, environment.insidePm25)
        assertEquals(0, environment.outsidePm25)
        assertEquals(0, environment.insidePm25Level)
        assertEquals(0, environment.outsidePm25Level)
        assertEquals(E01PmSensorState.INITIALIZING, environment.pmSensorState)
        assertTrue(environment.aqsOn!!)
        assertEquals(4_500, environment.co2Ppm)
        assertEquals(3, environment.co2Level)
        assertTrue(environment.airPurifierOn!!)
        assertEquals(0x8f, environment.outsideTemperatureRaw)
        assertTrue(environment.fragranceOn!!)
        assertEquals(2, environment.fragranceType)
        assertEquals(3, environment.fragranceLevel)

        val pmStates = mapOf(
            0 to E01PmSensorState.INITIALIZING,
            1 to E01PmSensorState.COLLECTING,
            2 to E01PmSensorState.COMPLETED,
            3 to E01PmSensorState.OFF,
            5 to E01PmSensorState.ERROR,
        )
        pmStates.forEach { (raw, expected) ->
            val state = E01ExtendedDataDecoder.environment(
                responses = mapOf(17 to payload(17, 8 to raw)),
                capturedElapsedRealtimeMillis = 5L,
            )
            assertEquals(expected, state!!.pmSensorState)
        }
    }

    @Test
    fun decodesAllFourTiresWithPressureTemperatureWarningsAndLeaks() {
        val detail = rawPayload(
            3 to 100,
            4 to 110,
            5 to 120,
            6 to 130,
            7 to 70,
            8 to 71,
            9 to 72,
            10 to 73,
        )
        val warnings = rawPayload(8 to 0, 9 to 2, 10 to 3, 11 to 1)
        val leaks = listOf(
            rawPayload(3 to 0),
            rawPayload(3 to 1),
            rawPayload(3 to 0),
            rawPayload(3 to 2),
        )

        val snapshot = E01ExtendedDataDecoder.tires(detail, warnings, leaks, 6L)!!

        assertEquals(137.3, snapshot.frontLeft.pressureKpa!!, 0.0001)
        assertEquals(151.03, snapshot.frontRight.pressureKpa!!, 0.0001)
        assertEquals(164.76, snapshot.rearLeft.pressureKpa!!, 0.0001)
        assertEquals(178.49, snapshot.rearRight.pressureKpa!!, 0.0001)
        assertEquals(20.0, snapshot.frontLeft.temperatureCelsius!!, 0.0)
        assertEquals(21.0, snapshot.frontRight.temperatureCelsius!!, 0.0)
        assertEquals(22.0, snapshot.rearLeft.temperatureCelsius!!, 0.0)
        assertEquals(23.0, snapshot.rearRight.temperatureCelsius!!, 0.0)
        assertEquals(E01TirePressureWarning.NONE, snapshot.frontLeft.pressureWarning)
        assertEquals(E01TirePressureWarning.LOW, snapshot.frontRight.pressureWarning)
        assertEquals(E01TirePressureWarning.HIGH, snapshot.rearLeft.pressureWarning)
        assertNull(snapshot.rearRight.pressureWarning)
        assertFalse(snapshot.frontLeft.quickLeaking!!)
        assertTrue(snapshot.frontRight.quickLeaking!!)
        assertFalse(snapshot.rearLeft.quickLeaking!!)
        assertNull(snapshot.rearRight.quickLeaking)
    }

    @Test
    fun rejectsTireSentinelsUnknownWarningsAndShortLeakPayloads() {
        val detail = rawPayload(
            3 to 0xff,
            4 to 0xff,
            5 to 0xff,
            6 to 0xff,
            7 to 0xff,
            8 to 0xff,
            9 to 0xff,
            10 to 0xff,
        )
        val warnings = rawPayload(8 to 1, 9 to 1, 10 to 1, 11 to 1)

        assertNull(
            E01ExtendedDataDecoder.tires(
                detail = detail,
                pressureWarnings = warnings,
                quickLeakResponses = List(4) { byteArrayOf() },
                capturedElapsedRealtimeMillis = 7L,
            ),
        )
    }

    @Test
    fun decodesParkingModeAndEveryProximityChannelAsLevels() {
        val snapshot = E01ExtendedDataDecoder.parking(
            responses = mapOf(
                3 to payload(3, 10 to 4),
                6 to payload(
                    6,
                    3 to 0,
                    4 to 1,
                    5 to 2,
                    6 to 3,
                    7 to 4,
                    8 to 5,
                    9 to 6,
                    10 to 7,
                ),
            ),
            capturedElapsedRealtimeMillis = 8L,
        )!!

        assertTrue(snapshot.active!!)
        assertEquals(4, snapshot.rawWorkMode)
        assertEquals(
            E01ParkingProximityLevels(0, 1, 2, 3, 4, 5, 6, 7),
            snapshot.proximity,
        )
        listOf(1, 2, 3, 4, 7).forEach { raw ->
            val active = E01ExtendedDataDecoder.parking(
                responses = mapOf(3 to payload(3, 10 to raw)),
                capturedElapsedRealtimeMillis = 8L,
            )
            assertTrue(active!!.active!!)
        }

        val inactive = E01ExtendedDataDecoder.parking(
            responses = mapOf(
                3 to payload(3, 10 to 5),
                6 to payload(6, 3 to 8),
            ),
            capturedElapsedRealtimeMillis = 8L,
        )!!
        assertFalse(inactive.active!!)
        assertNull(inactive.proximity!!.frontLeft)
    }

    @Test
    fun mapsEveryWirelessChargingState() {
        val expected = mapOf(
            0 to E01WirelessChargingState.OVERHEAT_OR_FOREIGN_OBJECT,
            1 to E01WirelessChargingState.NO_DEVICE,
            2 to E01WirelessChargingState.CHARGING,
            3 to E01WirelessChargingState.OVERHEAT_OR_FOREIGN_OBJECT,
            4 to E01WirelessChargingState.ERROR,
            5 to E01WirelessChargingState.ERROR,
            6 to E01WirelessChargingState.ERROR,
            7 to E01WirelessChargingState.NO_DEVICE,
            101 to E01WirelessChargingState.TAKE_DEVICE,
        )
        expected.forEach { (raw, state) ->
            val snapshot = E01ExtendedDataDecoder.wirelessCharging(
                response = rawPayload(1 to 0, 2 to raw),
                powerModePayload = payload(6, 11 to 2),
                capturedElapsedRealtimeMillis = 9L,
            )!!
            assertEquals(state, snapshot.state)
            assertEquals(raw, snapshot.rawState)
        }

        val takeDevice = E01ExtendedDataDecoder.wirelessCharging(
            response = rawPayload(1 to 1),
            powerModePayload = payload(6, 11 to 2),
            capturedElapsedRealtimeMillis = 9L,
        )!!
        assertEquals(E01WirelessChargingState.TAKE_DEVICE, takeDevice.state)
        val automatic = E01ExtendedDataDecoder.wirelessCharging(
            response = rawPayload(1 to 0, 2 to 2),
            powerModePayload = payload(6, 11 to 2),
            capturedElapsedRealtimeMillis = 9L,
        )!!
        assertEquals(E01WirelessChargerMode.AUTO, automatic.mode)
        listOf(6, 7, 0xff).forEach { raw ->
            val off = E01ExtendedDataDecoder.wirelessCharging(
                response = rawPayload(1 to 0, 2 to raw),
                powerModePayload = payload(6, 11 to 2),
                capturedElapsedRealtimeMillis = 9L,
            )
            assertEquals(E01WirelessChargerMode.OFF, off!!.mode)
        }
        val powerOff = E01ExtendedDataDecoder.wirelessCharging(
            response = rawPayload(1 to 0, 2 to 2),
            powerModePayload = payload(6, 11 to 0),
            capturedElapsedRealtimeMillis = 9L,
        )!!
        assertEquals(E01WirelessChargerMode.OFF, powerOff.mode)
    }

    @Test
    fun decodesEnergyRawCurrentDirectionAndThreshold() {
        val polarities = mapOf(
            4_999 to E01BatteryCurrentPolarity.BELOW_NEUTRAL,
            5_000 to E01BatteryCurrentPolarity.AT_NEUTRAL,
            5_001 to E01BatteryCurrentPolarity.ABOVE_NEUTRAL,
        )
        polarities.forEach { (raw, expected) ->
            val snapshot = E01ExtendedDataDecoder.energy(
                responses = mapOf(
                    9 to payload(9, 16 to 1),
                    87 to payload(
                        87,
                        3 to 8,
                        4 to (raw ushr 8),
                        5 to raw,
                    ),
                    7 to payload(7, 12 to 40),
                    26 to payload(26, 2 to 1),
                ),
                wirelessCharging = null,
                capturedElapsedRealtimeMillis = 10L,
            )!!
            assertTrue(snapshot.eptReady!!)
            assertEquals(8, snapshot.batteryControllerModeRaw)
            assertEquals(raw, snapshot.batteryCurrentRaw)
            assertEquals(expected, snapshot.batteryCurrentPolarity)
            assertEquals(40, snapshot.dischargeSocThresholdPercent)
            assertTrue(snapshot.infrequentChargingModeOn!!)
        }
    }

    @Test
    fun mapsEveryEqualizerPresetAndAudioSetting() {
        val presets = listOf(
            E01EqualizerPreset.STANDARD,
            E01EqualizerPreset.POP,
            E01EqualizerPreset.ROCK,
            E01EqualizerPreset.JAZZ,
            E01EqualizerPreset.CLASSICAL,
            E01EqualizerPreset.VOCAL,
            E01EqualizerPreset.CUSTOM,
        )
        presets.forEachIndexed { raw, expected ->
            val snapshot = E01ExtendedDataDecoder.audio(
                equalizerPresetResponse = rawPayload(1 to raw),
                equalizerBandsResponse = null,
                faderBalanceResponse = null,
                firstEqualizerBandRaw = null,
                speedCompensationEnabledRaw = null,
                speedCompensationLevelRaw = null,
                navigationMixRaw = null,
                capturedElapsedRealtimeMillis = 11L,
            )
            assertEquals(expected, snapshot!!.equalizerPreset)
        }

        val snapshot = E01ExtendedDataDecoder.audio(
            equalizerPresetResponse = rawPayload(1 to 6),
            equalizerBandsResponse = rawPayload(
                1 to 0,
                2 to 3,
                3 to 9,
                4 to 15,
                5 to 18,
            ),
            faderBalanceResponse = rawPayload(1 to 0, 2 to 18),
            firstEqualizerBandRaw = 12,
            speedCompensationEnabledRaw = 1,
            speedCompensationLevelRaw = 3,
            navigationMixRaw = 0,
            capturedElapsedRealtimeMillis = 11L,
        )!!

        assertEquals(listOf(3, -9, -6, 0, 6, 9), snapshot.customEqualizerBandLevelsDb)
        assertEquals(-9, snapshot.faderLevel)
        assertEquals(9, snapshot.balanceLevel)
        assertTrue(snapshot.speedCompensationEnabled!!)
        assertEquals(E01SpeedCompensationLevel.HIGH, snapshot.speedCompensationLevel)
        assertEquals(E01NavigationMixMode.DIRECT, snapshot.navigationMixMode)

        val speedLevels = mapOf(
            1 to E01SpeedCompensationLevel.LOW,
            2 to E01SpeedCompensationLevel.MEDIUM,
            3 to E01SpeedCompensationLevel.HIGH,
        )
        speedLevels.forEach { (raw, expected) ->
            val speed = E01ExtendedDataDecoder.audio(
                equalizerPresetResponse = null,
                equalizerBandsResponse = null,
                faderBalanceResponse = null,
                firstEqualizerBandRaw = null,
                speedCompensationEnabledRaw = 0,
                speedCompensationLevelRaw = raw,
                navigationMixRaw = 1,
                capturedElapsedRealtimeMillis = 11L,
            )
            assertEquals(expected, speed!!.speedCompensationLevel)
            assertEquals(E01NavigationMixMode.AUTO, speed.navigationMixMode)
        }
    }

    @Test
    fun rejectsShortMismatchedAndUnknownExtendedPayloads() {
        assertNull(
            E01ExtendedDataDecoder.instrument(
                responses = mapOf(
                    23 to byteArrayOf(23),
                    4 to payload(5, 18 to 1),
                    6 to payload(6, 11 to 3),
                    9 to payload(9, 16 to 2),
                ),
                capturedElapsedRealtimeMillis = 12L,
            ),
        )
        assertNull(
            E01ExtendedDataDecoder.environment(
                responses = mapOf(17 to byteArrayOf(17, 0)),
                capturedElapsedRealtimeMillis = 12L,
            ),
        )
        assertNull(
            E01ExtendedDataDecoder.audio(
                equalizerPresetResponse = byteArrayOf(),
                equalizerBandsResponse = byteArrayOf(),
                faderBalanceResponse = byteArrayOf(),
                firstEqualizerBandRaw = 19,
                speedCompensationEnabledRaw = 2,
                speedCompensationLevelRaw = 4,
                navigationMixRaw = 2,
                capturedElapsedRealtimeMillis = 12L,
            ),
        )
    }

    private fun payload(
        subcode: Int,
        vararg values: Pair<Int, Int>,
    ): ByteArray = rawPayload(0 to subcode, *values)

    private fun rawPayload(
        vararg values: Pair<Int, Int>,
    ): ByteArray = ByteArray(25).also { bytes ->
        values.forEach { (index, value) -> bytes[index] = value.toByte() }
    }
}
