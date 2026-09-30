package com.shilapi.xcertplay.vehicle

enum class E01Gear {
    PARK,
    REVERSE,
    NEUTRAL,
    DRIVE,
    FIRST,
    SECOND,
    THIRD,
    FOURTH,
    FIFTH,
    SIXTH,
    SEVENTH,
}

enum class E01DrivingMode {
    ECO,
    ECO_PLUS,
    SPORT,
}

enum class E01PowerState {
    OFF,
    ACC_LIMITED,
    ACCESSORY,
    CRANK,
    READY,
}

enum class E01WarningLevel {
    NONE,
    LEVEL_1,
    LEVEL_2,
}

data class E01VehicleWarnings(
    val lowFuel: Boolean?,
    val engineOilPressure: Boolean?,
    val electricBrakeforceDistribution: Boolean?,
    val electronicStabilityControl: Boolean?,
    val coolantTemperature: Boolean?,
    val airbag: Boolean?,
    val electricParkingBrake: Boolean?,
    val adaptiveCruiseControl: Boolean?,
    val laneDeparture: Boolean?,
    val hillAssist: Boolean?,
    val transmissionControlUnit: Boolean?,
    val transmissionOvertemperature: E01WarningLevel?,
)

data class E01InstrumentSnapshot(
    val gear: E01Gear?,
    val drivingMode: E01DrivingMode?,
    val powerState: E01PowerState?,
    val warnings: E01VehicleWarnings?,
    val capturedElapsedRealtimeMillis: Long,
)

data class E01OpeningState(
    val open: Boolean?,
    val positionPercent: Int?,
    val rawOpenState: Int?,
)

data class E01BodySnapshot(
    val frontLeftDoorOpen: Boolean?,
    val frontRightDoorOpen: Boolean?,
    val rearLeftDoorOpen: Boolean?,
    val rearRightDoorOpen: Boolean?,
    val tailgateOpen: Boolean?,
    val frontLeftWindow: E01OpeningState?,
    val frontRightWindow: E01OpeningState?,
    val rearLeftWindow: E01OpeningState?,
    val rearRightWindow: E01OpeningState?,
    val sunroof: E01OpeningState?,
    val positionLightOn: Boolean?,
    val capturedElapsedRealtimeMillis: Long,
)

enum class E01PmSensorState {
    INITIALIZING,
    COLLECTING,
    COMPLETED,
    OFF,
    ERROR,
}

data class E01CabinEnvironmentSnapshot(
    val insidePm25: Int?,
    val outsidePm25: Int?,
    val insidePm25Level: Int?,
    val outsidePm25Level: Int?,
    val pmSensorState: E01PmSensorState?,
    val aqsOn: Boolean?,
    val co2Ppm: Int?,
    val co2Level: Int?,
    val airPurifierOn: Boolean?,
    val outsideTemperatureRaw: Int?,
    val fragranceOn: Boolean?,
    val fragranceType: Int?,
    val fragranceLevel: Int?,
    val capturedElapsedRealtimeMillis: Long,
)

enum class E01TirePressureWarning {
    NONE,
    LOW,
    HIGH,
}

data class E01TireReading(
    val pressureKpa: Double?,
    val temperatureCelsius: Double?,
    val pressureWarning: E01TirePressureWarning?,
    val quickLeaking: Boolean?,
)

data class E01TireSnapshot(
    val frontLeft: E01TireReading,
    val frontRight: E01TireReading,
    val rearLeft: E01TireReading,
    val rearRight: E01TireReading,
    val capturedElapsedRealtimeMillis: Long,
)

data class E01ParkingProximityLevels(
    val frontLeft: Int?,
    val frontMiddleLeft: Int?,
    val frontMiddleRight: Int?,
    val frontRight: Int?,
    val rearLeft: Int?,
    val rearMiddleLeft: Int?,
    val rearMiddleRight: Int?,
    val rearRight: Int?,
)

data class E01ParkingSnapshot(
    val active: Boolean?,
    val rawWorkMode: Int?,
    /** GE13 exposes discrete 0..7 proximity levels, not a physical distance unit. */
    val proximity: E01ParkingProximityLevels?,
    val capturedElapsedRealtimeMillis: Long,
)

enum class E01BatteryCurrentPolarity {
    BELOW_NEUTRAL,
    AT_NEUTRAL,
    ABOVE_NEUTRAL,
}

enum class E01WirelessChargerMode {
    OFF,
    AUTO,
}

enum class E01WirelessChargingState {
    NO_DEVICE,
    CHARGING,
    OVERHEAT_OR_FOREIGN_OBJECT,
    ERROR,
    TAKE_DEVICE,
}

data class E01WirelessChargingSnapshot(
    val mode: E01WirelessChargerMode?,
    val state: E01WirelessChargingState?,
    val rawState: Int?,
    val capturedElapsedRealtimeMillis: Long,
)

data class E01EnergySnapshot(
    val eptReady: Boolean?,
    val batteryControllerModeRaw: Int?,
    /** Raw value is centered at 5000; the firmware does not expose a physical current unit. */
    val batteryCurrentRaw: Int?,
    val batteryCurrentPolarity: E01BatteryCurrentPolarity?,
    val dischargeSocThresholdPercent: Int?,
    val infrequentChargingModeOn: Boolean?,
    val wirelessCharging: E01WirelessChargingSnapshot?,
    val capturedElapsedRealtimeMillis: Long,
)

enum class E01EqualizerPreset {
    CUSTOM,
    POP,
    ROCK,
    CLASSICAL,
    JAZZ,
    VOCAL,
    STANDARD,
}

enum class E01SpeedCompensationLevel {
    LOW,
    MEDIUM,
    HIGH,
}

enum class E01NavigationMixMode {
    AUTO,
    DIRECT,
}

data class E01AudioSnapshot(
    val equalizerPreset: E01EqualizerPreset?,
    val customEqualizerBandLevelsDb: List<Int?>?,
    val faderLevel: Int?,
    val balanceLevel: Int?,
    val speedCompensationEnabled: Boolean?,
    val speedCompensationLevel: E01SpeedCompensationLevel?,
    val navigationMixMode: E01NavigationMixMode?,
    val capturedElapsedRealtimeMillis: Long,
)

internal object E01ExtendedDataDecoder {
    fun instrument(
        responses: Map<Int, ByteArray?>,
        capturedElapsedRealtimeMillis: Long,
    ): E01InstrumentSnapshot? {
        val gear = response(responses, 23, 23)?.get(23)?.let {
            when (unsigned(it)) {
                1 -> E01Gear.PARK
                2 -> E01Gear.REVERSE
                3 -> E01Gear.NEUTRAL
                4 -> E01Gear.DRIVE
                5 -> E01Gear.FIRST
                6 -> E01Gear.SECOND
                7 -> E01Gear.THIRD
                8 -> E01Gear.FOURTH
                9 -> E01Gear.FIFTH
                10 -> E01Gear.SIXTH
                11 -> E01Gear.SEVENTH
                else -> null
            }
        }
        val drivingMode = response(responses, 4, 18)?.get(18)?.let {
            when (unsigned(it)) {
                0 -> E01DrivingMode.ECO
                1 -> E01DrivingMode.ECO_PLUS
                2 -> E01DrivingMode.SPORT
                else -> null
            }
        }
        val powerMode = response(responses, 6, 11)?.get(11)?.let(::unsigned)
        val eptReady = response(responses, 9, 16)?.get(16)?.let(::strictBoolean)
        val powerState = if (eptReady == true) {
            E01PowerState.READY
        } else {
            when (powerMode) {
                0 -> E01PowerState.OFF
                1 -> E01PowerState.ACC_LIMITED
                2 -> E01PowerState.ACCESSORY
                4 -> E01PowerState.CRANK
                else -> null
            }
        }
        val warnings = warnings(responses)
        if (gear == null && drivingMode == null && powerState == null && warnings == null) return null
        return E01InstrumentSnapshot(
            gear = gear,
            drivingMode = drivingMode,
            powerState = powerState,
            warnings = warnings,
            capturedElapsedRealtimeMillis = capturedElapsedRealtimeMillis,
        )
    }

    fun body(
        responses: Map<Int, ByteArray?>,
        capturedElapsedRealtimeMillis: Long,
    ): E01BodySnapshot? {
        val doors = response(responses, 57, 4)
        val tailgate = response(responses, 58, 1)
        val positions = response(responses, 3, 18)
        val openStates = response(responses, 28, 5)
        val lights = response(responses, 2, 9)
        if (
            doors == null &&
            tailgate == null &&
            positions == null &&
            openStates == null &&
            lights == null
        ) {
            return null
        }
        return E01BodySnapshot(
            frontLeftDoorOpen = doors?.get(4)?.let(::strictBoolean),
            frontRightDoorOpen = doors?.get(2)?.let(::strictBoolean),
            rearLeftDoorOpen = doors?.get(1)?.let(::strictBoolean),
            rearRightDoorOpen = doors?.get(3)?.let(::strictBoolean),
            tailgateOpen = tailgate?.get(1)?.let(::strictBoolean),
            frontLeftWindow = opening(positions, 14, openStates, 5, sunroof = false),
            frontRightWindow = opening(positions, 15, openStates, 3, sunroof = false),
            rearLeftWindow = opening(positions, 17, openStates, 4, sunroof = false),
            rearRightWindow = opening(positions, 18, openStates, 2, sunroof = false),
            sunroof = opening(positions, 16, openStates, 1, sunroof = true),
            positionLightOn = lights?.get(9)?.let(::strictBoolean),
            capturedElapsedRealtimeMillis = capturedElapsedRealtimeMillis,
        )
    }

    fun environment(
        responses: Map<Int, ByteArray?>,
        capturedElapsedRealtimeMillis: Long,
    ): E01CabinEnvironmentSnapshot? {
        val primary = response(responses, 17, 12)
        val thirdPanel = response(responses, 18, 16)
        val other = response(responses, 22, 19)
        if (primary == null && thirdPanel == null && other == null) return null

        val co2Ppm = thirdPanel?.let {
            (unsigned16(it, 9) * 10).takeIf { value -> value in 0..5_000 }
        }
        return E01CabinEnvironmentSnapshot(
            insidePm25 = primary?.let { unsigned16(it, 2).takeIf { value -> value <= 999 } },
            outsidePm25 = primary?.let { unsigned16(it, 4).takeIf { value -> value <= 999 } },
            insidePm25Level = primary?.get(6)?.let(::unsigned)?.takeIf { it in 0..5 },
            outsidePm25Level = primary?.get(7)?.let(::unsigned)?.takeIf { it in 0..5 },
            pmSensorState = primary?.get(8)?.let(::pmSensorState),
            aqsOn = primary?.get(12)?.let(::strictBoolean),
            co2Ppm = co2Ppm,
            co2Level = thirdPanel?.get(11)?.let(::unsigned)?.takeIf { it in 0..3 },
            airPurifierOn = thirdPanel?.get(16)?.let(::strictBoolean),
            outsideTemperatureRaw = other?.get(1)?.let(::unsigned),
            fragranceOn = other?.get(17)?.let(::strictBoolean),
            fragranceType = other?.get(18)?.let(::unsigned)?.takeIf { it in 1..3 },
            fragranceLevel = other?.get(19)?.let(::unsigned)?.takeIf { it in 1..3 },
            capturedElapsedRealtimeMillis = capturedElapsedRealtimeMillis,
        )
    }

    fun tires(
        detail: ByteArray?,
        pressureWarnings: ByteArray?,
        quickLeakResponses: List<ByteArray?>,
        capturedElapsedRealtimeMillis: Long,
    ): E01TireSnapshot? {
        require(quickLeakResponses.size == TIRE_COUNT) {
            "Four quick-leak responses are required"
        }
        val pressurePayload = detail?.takeIf { it.size > 10 }
        val warningPayload = pressureWarnings?.takeIf { it.size > 11 }
        val readings = List(TIRE_COUNT) { tire ->
            val pressureRaw = pressurePayload?.get(PRESSURE_INDEX[tire])?.let(::unsigned)
            val temperatureRaw = pressurePayload?.get(TEMPERATURE_INDEX[tire])?.let(::unsigned)
            E01TireReading(
                pressureKpa = pressureRaw
                    ?.takeUnless { it == 0xff }
                    ?.times(TIRE_PRESSURE_FACTOR),
                temperatureCelsius = temperatureRaw
                    ?.takeUnless { it == 0xff }
                    ?.minus(TIRE_TEMPERATURE_OFFSET)
                    ?.toDouble(),
                pressureWarning = warningPayload
                    ?.get(WARNING_INDEX[tire])
                    ?.let(::pressureWarning),
                quickLeaking = quickLeakResponses[tire]
                    ?.takeIf { it.size > 3 }
                    ?.get(3)
                    ?.let(::strictBoolean),
            )
        }
        if (readings.all(::emptyTireReading)) return null
        return E01TireSnapshot(
            frontLeft = readings[0],
            frontRight = readings[1],
            rearLeft = readings[2],
            rearRight = readings[3],
            capturedElapsedRealtimeMillis = capturedElapsedRealtimeMillis,
        )
    }

    fun parking(
        responses: Map<Int, ByteArray?>,
        capturedElapsedRealtimeMillis: Long,
    ): E01ParkingSnapshot? {
        val modePayload = response(responses, 3, 10)
        val levelsPayload = response(responses, 6, 10)
        if (modePayload == null && levelsPayload == null) return null
        val rawMode = modePayload?.get(10)?.let(::unsigned)
        val levels = levelsPayload?.let {
            E01ParkingProximityLevels(
                frontLeft = proximityLevel(it[3]),
                frontMiddleLeft = proximityLevel(it[4]),
                frontMiddleRight = proximityLevel(it[5]),
                frontRight = proximityLevel(it[6]),
                rearLeft = proximityLevel(it[7]),
                rearMiddleLeft = proximityLevel(it[8]),
                rearMiddleRight = proximityLevel(it[9]),
                rearRight = proximityLevel(it[10]),
            )
        }
        return E01ParkingSnapshot(
            active = rawMode?.let { it in ACTIVE_PARKING_MODES },
            rawWorkMode = rawMode,
            proximity = levels,
            capturedElapsedRealtimeMillis = capturedElapsedRealtimeMillis,
        )
    }

    fun wirelessCharging(
        response: ByteArray?,
        powerModePayload: ByteArray?,
        capturedElapsedRealtimeMillis: Long,
    ): E01WirelessChargingSnapshot? {
        val payload = response?.takeIf { it.size > 2 } ?: return null
        val resultCode = unsigned(payload[1])
        val rawState = unsigned(payload[2])
        val powerMode = powerModePayload
            ?.takeIf { it.size > 11 && unsigned(it[0]) == 6 }
            ?.get(11)
            ?.let(::unsigned)
        val mode = when {
            powerMode == 0 || powerMode == 4 -> E01WirelessChargerMode.OFF
            resultCode != 0 -> null
            rawState == 6 || rawState == 7 || rawState == 0xff -> E01WirelessChargerMode.OFF
            rawState < 8 -> E01WirelessChargerMode.AUTO
            else -> null
        }
        val state = when {
            resultCode == 1 -> E01WirelessChargingState.TAKE_DEVICE
            resultCode != 0 -> null
            rawState == 2 -> E01WirelessChargingState.CHARGING
            rawState == 0 || rawState == 3 -> E01WirelessChargingState.OVERHEAT_OR_FOREIGN_OBJECT
            rawState in 4..6 -> E01WirelessChargingState.ERROR
            rawState == 101 -> E01WirelessChargingState.TAKE_DEVICE
            else -> E01WirelessChargingState.NO_DEVICE
        }
        if (mode == null && state == null) return null
        return E01WirelessChargingSnapshot(
            mode = mode,
            state = state,
            rawState = rawState,
            capturedElapsedRealtimeMillis = capturedElapsedRealtimeMillis,
        )
    }

    fun energy(
        responses: Map<Int, ByteArray?>,
        wirelessCharging: E01WirelessChargingSnapshot?,
        capturedElapsedRealtimeMillis: Long,
    ): E01EnergySnapshot? {
        val ready = response(responses, 9, 16)?.get(16)?.let(::strictBoolean)
        val battery = response(responses, 87, 5)
        val currentRaw = battery?.let { unsigned16(it, 4) }?.takeIf { it < 10_000 }
        val currentPolarity = currentRaw?.let {
            when {
                it < BATTERY_CURRENT_NEUTRAL -> E01BatteryCurrentPolarity.BELOW_NEUTRAL
                it == BATTERY_CURRENT_NEUTRAL -> E01BatteryCurrentPolarity.AT_NEUTRAL
                else -> E01BatteryCurrentPolarity.ABOVE_NEUTRAL
            }
        }
        val dischargeThreshold = response(responses, 7, 12)?.get(12)?.let(::unsigned)
            ?.takeIf { it in 20..100 }
        val infrequentCharging = response(responses, 26, 2)?.get(2)?.let(::strictBoolean)
        val batteryMode = battery?.get(3)?.let(::unsigned)?.takeUnless { it == 0xff }
        if (
            ready == null &&
            batteryMode == null &&
            currentRaw == null &&
            dischargeThreshold == null &&
            infrequentCharging == null &&
            wirelessCharging == null
        ) {
            return null
        }
        return E01EnergySnapshot(
            eptReady = ready,
            batteryControllerModeRaw = batteryMode,
            batteryCurrentRaw = currentRaw,
            batteryCurrentPolarity = currentPolarity,
            dischargeSocThresholdPercent = dischargeThreshold,
            infrequentChargingModeOn = infrequentCharging,
            wirelessCharging = wirelessCharging,
            capturedElapsedRealtimeMillis = capturedElapsedRealtimeMillis,
        )
    }

    fun audio(
        equalizerPresetResponse: ByteArray?,
        equalizerBandsResponse: ByteArray?,
        faderBalanceResponse: ByteArray?,
        firstEqualizerBandRaw: Int?,
        speedCompensationEnabledRaw: Int?,
        speedCompensationLevelRaw: Int?,
        navigationMixRaw: Int?,
        capturedElapsedRealtimeMillis: Long,
    ): E01AudioSnapshot? {
        val preset = equalizerPresetResponse
            ?.takeIf { it.size > 1 }
            ?.get(1)
            ?.let(::equalizerPreset)
        val customBands = customEqualizerBands(firstEqualizerBandRaw, equalizerBandsResponse)
        val fader = faderBalanceResponse
            ?.takeIf { it.size > 2 }
            ?.get(1)
            ?.let(::audioLevel)
        val balance = faderBalanceResponse
            ?.takeIf { it.size > 2 }
            ?.get(2)
            ?.let(::audioLevel)
        val speedEnabled = speedCompensationEnabledRaw?.let(::strictBoolean)
        val speedLevel = when (speedCompensationLevelRaw) {
            1 -> E01SpeedCompensationLevel.LOW
            2 -> E01SpeedCompensationLevel.MEDIUM
            3 -> E01SpeedCompensationLevel.HIGH
            else -> null
        }
        val navigationMix = when (navigationMixRaw) {
            0 -> E01NavigationMixMode.DIRECT
            1 -> E01NavigationMixMode.AUTO
            else -> null
        }
        if (
            preset == null &&
            customBands == null &&
            fader == null &&
            balance == null &&
            speedEnabled == null &&
            speedLevel == null &&
            navigationMix == null
        ) {
            return null
        }
        return E01AudioSnapshot(
            equalizerPreset = preset,
            customEqualizerBandLevelsDb = customBands,
            faderLevel = fader,
            balanceLevel = balance,
            speedCompensationEnabled = speedEnabled,
            speedCompensationLevel = speedLevel,
            navigationMixMode = navigationMix,
            capturedElapsedRealtimeMillis = capturedElapsedRealtimeMillis,
        )
    }

    private fun warnings(responses: Map<Int, ByteArray?>): E01VehicleWarnings? {
        val primary = response(responses, 19, 13)
        val coolant = response(responses, 45, 1)?.get(1)?.toInt()?.let {
            it in -47..-1
        }
        val airbag = nullableFaultFlag(response(responses, 44, 1), 1)
        val parkingBrake = nullableFaultFlag(response(responses, 41, 1), 1)
        val adaptiveCruise = response(responses, 50, 1)?.get(1)?.let {
            unsigned(it) == 14
        }
        val laneDeparture = nullableFaultFlag(response(responses, 52, 1), 1)
        val hillAssist = nullableFaultFlag(response(responses, 53, 1), 1)
        val tcu = listOf(
            nullableFaultFlag(response(responses, 46, 1), 1),
            response(responses, 47, 1)?.get(1)?.let { unsigned(it) == 2 },
            nullableFaultFlag(response(responses, 48, 1), 1),
            nullableFaultFlag(response(responses, 49, 1), 1),
        )
        val overtemperature = response(responses, 47, 1)?.get(1)?.let {
            when (unsigned(it)) {
                0 -> E01WarningLevel.NONE
                1 -> E01WarningLevel.LEVEL_1
                2 -> E01WarningLevel.LEVEL_2
                else -> null
            }
        }
        val result = E01VehicleWarnings(
            lowFuel = primary?.let { faultFlag(it, 3) },
            engineOilPressure = primary?.let { faultFlag(it, 5) },
            electricBrakeforceDistribution = primary?.let { faultFlag(it, 10) },
            electronicStabilityControl = primary?.let { faultFlag(it, 13) },
            coolantTemperature = coolant,
            airbag = airbag,
            electricParkingBrake = parkingBrake,
            adaptiveCruiseControl = adaptiveCruise,
            laneDeparture = laneDeparture,
            hillAssist = hillAssist,
            transmissionControlUnit = aggregateFaults(tcu),
            transmissionOvertemperature = overtemperature,
        )
        return result.takeUnless {
            it.lowFuel == null &&
                it.engineOilPressure == null &&
                it.electricBrakeforceDistribution == null &&
                it.electronicStabilityControl == null &&
                it.coolantTemperature == null &&
                it.airbag == null &&
                it.electricParkingBrake == null &&
                it.adaptiveCruiseControl == null &&
                it.laneDeparture == null &&
                it.hillAssist == null &&
                it.transmissionControlUnit == null &&
                it.transmissionOvertemperature == null
        }
    }

    private fun opening(
        positions: ByteArray?,
        positionIndex: Int,
        states: ByteArray?,
        stateIndex: Int,
        sunroof: Boolean,
    ): E01OpeningState? {
        val position = positions?.get(positionIndex)?.let(::unsigned)?.takeIf { it <= 100 }
        val rawState = states?.get(stateIndex)?.let(::unsigned)
        val open = rawState?.let {
            if (sunroof) {
                when (it) {
                    1 -> false
                    2, 4 -> true
                    else -> null
                }
            } else {
                when (it) {
                    0, 1 -> true
                    2 -> false
                    else -> null
                }
            }
        }
        if (position == null && rawState == null) return null
        return E01OpeningState(
            open = open,
            positionPercent = position,
            rawOpenState = rawState,
        )
    }

    private fun customEqualizerBands(
        firstBandRaw: Int?,
        response: ByteArray?,
    ): List<Int?>? {
        val payload = response?.takeIf { it.size > 5 }
        val bands = buildList<Int?> {
            add(firstBandRaw?.takeIf { it in 0..18 }?.minus(9))
            for (index in 1..5) {
                add(payload?.get(index)?.let(::unsigned)?.takeIf { it in 0..18 }?.minus(9))
            }
        }
        return bands.takeUnless { it.all { level -> level == null } }
    }

    private fun response(
        responses: Map<Int, ByteArray?>,
        subcode: Int,
        lastRequiredIndex: Int,
    ): ByteArray? = responses[subcode]?.takeIf {
        it.size > lastRequiredIndex && unsigned(it[0]) == subcode
    }

    private fun pmSensorState(value: Byte): E01PmSensorState? = when (unsigned(value)) {
        0 -> E01PmSensorState.INITIALIZING
        1 -> E01PmSensorState.COLLECTING
        2 -> E01PmSensorState.COMPLETED
        3 -> E01PmSensorState.OFF
        5 -> E01PmSensorState.ERROR
        else -> null
    }

    private fun pressureWarning(value: Byte): E01TirePressureWarning? = when (unsigned(value)) {
        0 -> E01TirePressureWarning.NONE
        2 -> E01TirePressureWarning.LOW
        3 -> E01TirePressureWarning.HIGH
        else -> null
    }

    private fun proximityLevel(value: Byte): Int? = unsigned(value).takeIf { it in 0..7 }

    private fun equalizerPreset(value: Byte): E01EqualizerPreset? = when (unsigned(value)) {
        0 -> E01EqualizerPreset.STANDARD
        1 -> E01EqualizerPreset.POP
        2 -> E01EqualizerPreset.ROCK
        3 -> E01EqualizerPreset.JAZZ
        4 -> E01EqualizerPreset.CLASSICAL
        5 -> E01EqualizerPreset.VOCAL
        6 -> E01EqualizerPreset.CUSTOM
        else -> null
    }

    private fun audioLevel(value: Byte): Int? =
        unsigned(value).takeIf { it in 0..18 }?.minus(9)

    private fun nullableFaultFlag(payload: ByteArray?, index: Int): Boolean? =
        payload?.takeIf { it.size > index }?.let { faultFlag(it, index) }

    private fun faultFlag(payload: ByteArray, index: Int): Boolean? = when (unsigned(payload[index])) {
        0 -> false
        1 -> true
        else -> null
    }

    private fun aggregateFaults(values: List<Boolean?>): Boolean? = when {
        values.any { it == true } -> true
        values.all { it == false } -> false
        else -> null
    }

    private fun emptyTireReading(reading: E01TireReading): Boolean =
        reading.pressureKpa == null &&
            reading.temperatureCelsius == null &&
            reading.pressureWarning == null &&
            reading.quickLeaking == null

    private fun strictBoolean(value: Int): Boolean? = when (value) {
        0 -> false
        1 -> true
        else -> null
    }

    private fun strictBoolean(value: Byte): Boolean? = strictBoolean(unsigned(value))

    private fun unsigned16(bytes: ByteArray, offset: Int): Int =
        (unsigned(bytes[offset]) shl 8) or unsigned(bytes[offset + 1])

    private fun unsigned(value: Byte): Int = value.toInt() and 0xff

    private const val TIRE_COUNT = 4
    private const val TIRE_PRESSURE_FACTOR = 1.373
    private const val TIRE_TEMPERATURE_OFFSET = 50
    private const val BATTERY_CURRENT_NEUTRAL = 5_000
    private val PRESSURE_INDEX = intArrayOf(3, 4, 5, 6)
    private val TEMPERATURE_INDEX = intArrayOf(7, 8, 9, 10)
    private val WARNING_INDEX = intArrayOf(8, 9, 10, 11)
    private val ACTIVE_PARKING_MODES = setOf(1, 2, 3, 4, 7)
}
