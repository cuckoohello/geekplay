package com.shilapi.xcertplay.vehicle

/** Read-only, normalized GE13 vehicle data. Null fields were unavailable in the latest poll. */
data class E01VehicleSnapshot(
    val batteryPercent: Double?,
    val estimatedRangeKm: Int?,
    val chargeState: E01ChargeState?,
    val chargingConnectorConnected: Boolean?,
    val odometerKm: Double?,
    val averageFuelConsumption: Double?,
    val fuelLevel: Double?,
    val speedKmh: Double?,
    val capturedElapsedRealtimeMillis: Long,
)

enum class E01ChargeState {
    CHARGING,
    COMPLETED,
    ERROR,
    DISCHARGING,
}

data class E01TemperatureSetting(
    val celsius: Double?,
    val isLow: Boolean,
) {
    init {
        require((celsius != null) != isLow) {
            "A temperature setting must be either a Celsius value or LOW"
        }
    }
}

data class E01ClimateSnapshot(
    val hvacOn: Boolean?,
    val airConditioningOn: Boolean?,
    val automaticModeOn: Boolean?,
    val maximumCoolingOn: Boolean?,
    val recirculationOn: Boolean?,
    val blowerLevel: Int?,
    val blowerMode: Int?,
    val dualZoneOn: Boolean?,
    val leftTemperature: E01TemperatureSetting?,
    val rightTemperature: E01TemperatureSetting?,
    val frontDefrostOn: Boolean?,
    val rearDefrostOn: Boolean?,
    val rearControlsLocked: Boolean?,
    val ionizerModeRaw: Int?,
    val driverSeatHeatingLevel: Int?,
    val passengerSeatHeatingLevel: Int?,
    val driverSeatVentilationLevel: Int?,
    val passengerSeatVentilationLevel: Int?,
    val driverSeatMassageLevel: Int?,
    val parkingPreconditioningOn: Boolean?,
    val ptcHeatingOn: Boolean?,
    val ecoClimateOn: Boolean?,
    val seatDisplayRequested: Boolean?,
    val capturedElapsedRealtimeMillis: Long,
)

enum class E01RadioBand {
    FM,
    AM,
}

enum class E01RadioPlaybackState {
    IDLE,
    PLAYING,
    PAUSED,
    INTERRUPTED,
    SEEKING,
    CAROUSELING,
    SCANNING,
    MUTED,
    CLOSED,
    UNKNOWN,
}

data class E01RadioStation(
    val band: E01RadioBand,
    val frequencyKhz: Int,
    val name: String?,
    val favorite: Boolean,
)

data class E01RadioSnapshot(
    val band: E01RadioBand?,
    val frequencyKhz: Int?,
    val stationName: String?,
    val playbackState: E01RadioPlaybackState,
    val scannedStations: List<E01RadioStation>?,
    val favoriteStations: List<E01RadioStation>?,
    val capturedElapsedRealtimeMillis: Long,
)

data class E01CarDataSnapshot(
    val vehicle: E01VehicleSnapshot?,
    val instrument: E01InstrumentSnapshot?,
    val tires: E01TireSnapshot?,
    val body: E01BodySnapshot?,
    val climate: E01ClimateSnapshot?,
    val environment: E01CabinEnvironmentSnapshot?,
    val parking: E01ParkingSnapshot?,
    val radio: E01RadioSnapshot?,
    val audio: E01AudioSnapshot?,
    val energy: E01EnergySnapshot?,
    val capturedElapsedRealtimeMillis: Long,
)

internal object E01VehicleDataDecoder {
    private const val BATTERY_SOC = 25
    private const val ESTIMATED_RANGE = 7
    private const val CHARGE_STATE = 3
    private const val CHARGING_CONNECTOR = 29
    private const val ODOMETER_AND_CONSUMPTION = 24
    private const val FUEL_LEVEL = 19
    private const val SPEED = 2
    private const val HVAC_PRIMARY = 17
    private const val HVAC_SECONDARY = 22
    private const val HVAC_THIRD_PANEL = 18
    private const val HVAC_SEATS = 3
    private const val HVAC_SEAT_OTHER = 4
    private const val HVAC_PARKING = 20

    fun vehicle(
        responses: Map<Int, ByteArray?>,
        capturedElapsedRealtimeMillis: Long,
    ): E01VehicleSnapshot? {
        val batteryPercent = response(responses, BATTERY_SOC, 4)?.let {
            unsigned16(it, 3).takeIf { raw -> raw <= 1_000 }?.div(10.0)
        }
        val estimatedRangeKm = response(responses, ESTIMATED_RANGE, 11)?.let {
            unsigned16(it, 10).takeIf { range -> range <= 3_000 }
        }
        val chargeState = response(responses, CHARGE_STATE, 22)?.let {
            when (unsigned(it[22])) {
                1 -> E01ChargeState.CHARGING
                2 -> E01ChargeState.COMPLETED
                3 -> E01ChargeState.ERROR
                7 -> E01ChargeState.DISCHARGING
                else -> null
            }
        }
        val chargingConnectorConnected = response(responses, CHARGING_CONNECTOR, 1)?.let {
            strictBoolean(it[1])
        }
        val odometerPayload = response(responses, ODOMETER_AND_CONSUMPTION, 6)
        val odometerKm = odometerPayload?.let {
            unsigned24(it, 2).div(10.0)
        }
        val averageFuelConsumption = odometerPayload?.let {
            unsigned16(it, 5).takeUnless { raw -> raw == 0xffff }?.times(0.01)
        }
        val fuelLevel = response(responses, FUEL_LEVEL, 4)?.let {
            unsigned(it[4]).takeUnless { raw -> raw == 0xff }?.times(0.5)
        }
        val speedKmh = response(responses, SPEED, 11)?.let {
            (unsigned16(it, 10) * 0.05625).takeIf { speed -> speed <= 400.0 }
        }

        if (
            batteryPercent == null &&
            estimatedRangeKm == null &&
            chargeState == null &&
            chargingConnectorConnected == null &&
            odometerKm == null &&
            averageFuelConsumption == null &&
            fuelLevel == null &&
            speedKmh == null
        ) {
            return null
        }
        return E01VehicleSnapshot(
            batteryPercent = batteryPercent,
            estimatedRangeKm = estimatedRangeKm,
            chargeState = chargeState,
            chargingConnectorConnected = chargingConnectorConnected,
            odometerKm = odometerKm,
            averageFuelConsumption = averageFuelConsumption,
            fuelLevel = fuelLevel,
            speedKmh = speedKmh,
            capturedElapsedRealtimeMillis = capturedElapsedRealtimeMillis,
        )
    }

    fun climate(
        responses: Map<Int, ByteArray?>,
        capturedElapsedRealtimeMillis: Long,
    ): E01ClimateSnapshot? {
        val primary = response(responses, HVAC_PRIMARY, 20)
        val secondary = response(responses, HVAC_SECONDARY, 3)
        val thirdPanel = response(responses, HVAC_THIRD_PANEL, 16)
        val seats = response(responses, HVAC_SEATS, 4)
        val seatOther = response(responses, HVAC_SEAT_OTHER, 1)
        val parking = response(responses, HVAC_PARKING, 1)
        if (
            primary == null &&
            secondary == null &&
            thirdPanel == null &&
            seats == null &&
            seatOther == null &&
            parking == null
        ) {
            return null
        }

        return E01ClimateSnapshot(
            hvacOn = primary?.get(17)?.let(::strictBoolean),
            airConditioningOn = primary?.get(1)?.let(::strictBoolean),
            automaticModeOn = primary?.get(9)?.let(::strictBoolean),
            maximumCoolingOn = primary?.get(10)?.let(::strictBoolean),
            recirculationOn = primary?.get(11)?.let { oneIsOn(it, 3) },
            blowerLevel = primary?.get(13)?.let(::unsigned)?.takeIf { it in 0..8 },
            blowerMode = primary?.get(16)?.let(::unsigned)?.takeIf { it in 0..6 },
            dualZoneOn = primary?.get(14)?.let(::strictBoolean),
            leftTemperature = primary?.get(19)?.let(::temperature),
            rightTemperature = primary?.get(20)?.let(::temperature),
            frontDefrostOn = secondary?.get(2)?.let(::strictBoolean),
            rearDefrostOn = secondary?.get(3)?.let(::strictBoolean),
            rearControlsLocked = primary?.get(18)?.let(::strictBoolean),
            ionizerModeRaw = primary?.get(15)?.let(::unsigned)?.takeIf { it in 0..3 },
            driverSeatHeatingLevel = seats?.get(1)?.let(::seatLevel),
            passengerSeatHeatingLevel = seats?.get(2)?.let(::seatLevel),
            driverSeatVentilationLevel = seats?.get(4)?.let(::seatLevel),
            passengerSeatVentilationLevel = seats?.get(3)?.let(::seatLevel),
            driverSeatMassageLevel = seatOther?.get(1)?.let(::seatLevel),
            parkingPreconditioningOn = parking?.get(1)?.let { oneIsOn(it, 2) },
            ptcHeatingOn = thirdPanel?.get(4)?.let(::strictBoolean),
            ecoClimateOn = thirdPanel?.get(6)?.let(::strictBoolean),
            seatDisplayRequested = thirdPanel?.get(15)?.let(::strictBoolean),
            capturedElapsedRealtimeMillis = capturedElapsedRealtimeMillis,
        )
    }

    private fun response(
        responses: Map<Int, ByteArray?>,
        subcode: Int,
        lastRequiredIndex: Int,
    ): ByteArray? = responses[subcode]?.takeIf {
        it.size > lastRequiredIndex && unsigned(it[0]) == subcode
    }

    private fun temperature(rawByte: Byte): E01TemperatureSetting? {
        val raw = unsigned(rawByte)
        return when (raw) {
            in 0..30 -> E01TemperatureSetting(
                celsius = (raw - 1) / 2.0 + 17.5,
                isLow = false,
            )
            31 -> E01TemperatureSetting(celsius = null, isLow = true)
            else -> null
        }
    }

    private fun strictBoolean(value: Byte): Boolean? = when (unsigned(value)) {
        0 -> false
        1 -> true
        else -> null
    }

    private fun oneIsOn(value: Byte, maximumValid: Int): Boolean? =
        unsigned(value).takeIf { it in 0..maximumValid }?.let { it == 1 }

    private fun seatLevel(value: Byte): Int? = unsigned(value).takeIf { it in 0..4 }

    private fun unsigned16(bytes: ByteArray, offset: Int): Int =
        (unsigned(bytes[offset]) shl 8) or unsigned(bytes[offset + 1])

    private fun unsigned24(bytes: ByteArray, offset: Int): Int =
        (unsigned(bytes[offset]) shl 16) or
            (unsigned(bytes[offset + 1]) shl 8) or
            unsigned(bytes[offset + 2])

    private fun unsigned(value: Byte): Int = value.toInt() and 0xff
}

internal object E01RadioDataDecoder {
    fun station(
        frequencyKhz: Int,
        bandId: Int,
        name: String?,
        favorite: Boolean,
    ): E01RadioStation? {
        val band = band(bandId) ?: return null
        if (!validFrequency(band, frequencyKhz)) return null
        return E01RadioStation(
            band = band,
            frequencyKhz = frequencyKhz,
            name = name?.trim()?.takeIf(String::isNotEmpty),
            favorite = favorite,
        )
    }

    fun snapshot(
        bandId: Int?,
        frequencyKhz: Int?,
        status: Int?,
        namedStations: List<E01RadioStation>?,
        scannedStations: List<E01RadioStation>?,
        favoriteStations: List<E01RadioStation>?,
        capturedElapsedRealtimeMillis: Long,
    ): E01RadioSnapshot {
        val band = bandId?.let(::band)
        val validFrequency = frequencyKhz?.takeIf { band != null && validFrequency(band, it) }
        val stationName = namedStations?.firstOrNull {
            it.band == band && it.frequencyKhz == validFrequency
        }?.name
        return E01RadioSnapshot(
            band = band,
            frequencyKhz = validFrequency,
            stationName = stationName,
            playbackState = status?.let(::playbackState) ?: E01RadioPlaybackState.UNKNOWN,
            scannedStations = scannedStations,
            favoriteStations = favoriteStations,
            capturedElapsedRealtimeMillis = capturedElapsedRealtimeMillis,
        )
    }

    private fun band(id: Int): E01RadioBand? = when (id) {
        0 -> E01RadioBand.FM
        1 -> E01RadioBand.AM
        else -> null
    }

    private fun validFrequency(band: E01RadioBand, frequencyKhz: Int): Boolean = when (band) {
        E01RadioBand.FM -> frequencyKhz in 87_500..108_000 && frequencyKhz % 100 == 0
        E01RadioBand.AM -> frequencyKhz in 531..1_629 && frequencyKhz % 9 == 0
    }

    private fun playbackState(status: Int): E01RadioPlaybackState = when (status) {
        0x6000 -> E01RadioPlaybackState.IDLE
        0x1001 -> E01RadioPlaybackState.PLAYING
        0x1000 -> E01RadioPlaybackState.PAUSED
        0x1002 -> E01RadioPlaybackState.INTERRUPTED
        0x2000, 0x2001 -> E01RadioPlaybackState.SEEKING
        0x3000, 0x3001 -> E01RadioPlaybackState.CAROUSELING
        0x4000 -> E01RadioPlaybackState.SCANNING
        0x5000 -> E01RadioPlaybackState.MUTED
        0x7000 -> E01RadioPlaybackState.CLOSED
        else -> E01RadioPlaybackState.UNKNOWN
    }
}
