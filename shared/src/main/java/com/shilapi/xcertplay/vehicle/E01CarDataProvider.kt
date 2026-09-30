package com.shilapi.xcertplay.vehicle

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import com.shilapi.xcertplay.transport.VehicleStatusProvider
import com.shilapi.xcertplay.transport.VehicleStatusSnapshot
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Polls GE13's read-only vehicle, cabin, radio and peripheral interfaces.
 *
 * The raw Binder calls stay on this provider's worker. The iAP2 control loop only reads the cache,
 * except for a one-time vehicle-only prewarm when identification arrives before the first poll.
 */
internal class E01CarDataProvider(
    context: Context,
    private val onDiagnostic: (String) -> Unit = {},
    private val rpc: E01RpcTransport = E01RpcClient(onDiagnostic),
    private val elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
) : VehicleStatusProvider, Closeable {
    private val appContext = context.applicationContext
    private val radio = E01RadioDataSource(context, onDiagnostic)
    private val worker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "xcertplay-e01-car-data").apply { isDaemon = true }
    }
    private val pollLock = Any()

    @Volatile private var started = false
    @Volatile private var closed = false
    @Volatile private var latest: E01CarDataSnapshot? = null
    private var lastAvailability: String? = null
    private var lastPeripheralRefreshElapsedRealtimeMillis = Long.MIN_VALUE

    @Synchronized
    fun start() {
        if (started || closed) return
        started = true
        radio.start()
        worker.scheduleWithFixedDelay(
            ::pollSafely,
            0,
            POLL_INTERVAL_MILLIS,
            TimeUnit.MILLISECONDS,
        )
    }

    fun latestData(): E01CarDataSnapshot? {
        val current = latest ?: return null
        val now = elapsedRealtime()
        val vehicle = current.vehicle?.takeIf {
            isFresh(it.capturedElapsedRealtimeMillis, now)
        }
        val instrument = current.instrument?.takeIf {
            isFresh(it.capturedElapsedRealtimeMillis, now)
        }
        val tires = current.tires?.takeIf {
            isFresh(it.capturedElapsedRealtimeMillis, now)
        }
        val body = current.body?.takeIf {
            isFresh(it.capturedElapsedRealtimeMillis, now)
        }
        val climate = current.climate?.takeIf {
            isFresh(it.capturedElapsedRealtimeMillis, now)
        }
        val environment = current.environment?.takeIf {
            isFresh(it.capturedElapsedRealtimeMillis, now)
        }
        val parking = current.parking?.takeIf {
            isFresh(it.capturedElapsedRealtimeMillis, now)
        }
        val radioSnapshot = current.radio?.takeIf {
            isFresh(it.capturedElapsedRealtimeMillis, now)
        }
        val audio = current.audio?.takeIf {
            isFresh(it.capturedElapsedRealtimeMillis, now)
        }
        val energy = current.energy
            ?.takeIf { isFresh(it.capturedElapsedRealtimeMillis, now) }
            ?.let { reading ->
                reading.copy(
                    wirelessCharging = reading.wirelessCharging?.takeIf {
                        isFresh(it.capturedElapsedRealtimeMillis, now)
                    },
                )
            }
        if (
            vehicle == null &&
            instrument == null &&
            tires == null &&
            body == null &&
            climate == null &&
            environment == null &&
            parking == null &&
            radioSnapshot == null &&
            audio == null &&
            energy == null
        ) {
            return null
        }
        return E01CarDataSnapshot(
            vehicle = vehicle,
            instrument = instrument,
            tires = tires,
            body = body,
            climate = climate,
            environment = environment,
            parking = parking,
            radio = radioSnapshot,
            audio = audio,
            energy = energy,
            capturedElapsedRealtimeMillis = current.capturedElapsedRealtimeMillis,
        )
    }

    override fun snapshot(): VehicleStatusSnapshot? {
        var vehicle = latestData()?.vehicle
        if (vehicle == null && started && !closed) {
            synchronized(pollLock) {
                vehicle = readVehicle(elapsedRealtime()) ?: latestData()?.vehicle
                vehicle?.let(::publishVehicle)
            }
        }
        val reading = vehicle ?: return null
        return reading.toVehicleStatusSnapshot(
            nowElapsedRealtimeMillis = elapsedRealtime(),
            staleAfterMillis = STALE_AFTER_MILLIS,
        )
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        worker.shutdownNow()
        radio.close()
        latest = null
    }

    private fun pollSafely() {
        if (closed) return
        try {
            synchronized(pollLock) {
                val capturedAt = elapsedRealtime()
                val responses = STANDARD_SUBCODES.associateWith(::readCanData)
                val vehicle = E01VehicleDataDecoder.vehicle(responses, capturedAt)
                val instrument = E01ExtendedDataDecoder.instrument(responses, capturedAt)
                val body = E01ExtendedDataDecoder.body(responses, capturedAt)
                val climate = E01VehicleDataDecoder.climate(responses, capturedAt)
                val environment = E01ExtendedDataDecoder.environment(responses, capturedAt)
                val parking = E01ExtendedDataDecoder.parking(responses, capturedAt)
                val radioSnapshot = radio.snapshot(capturedAt, refreshCatalog = false)
                val previous = latest
                val refreshPeripherals = shouldRefreshPeripherals(capturedAt)
                val tires = if (refreshPeripherals) readTires(capturedAt) else null
                val audio = if (refreshPeripherals) readAudio(capturedAt) else null
                val wirelessCharging = if (refreshPeripherals) {
                    readWirelessCharging(responses[6], capturedAt)
                } else {
                    previous?.energy?.wirelessCharging
                }
                if (refreshPeripherals) {
                    lastPeripheralRefreshElapsedRealtimeMillis = capturedAt
                }
                val energy = E01ExtendedDataDecoder.energy(
                    responses = responses,
                    wirelessCharging = wirelessCharging ?: previous?.energy?.wirelessCharging,
                    capturedElapsedRealtimeMillis = capturedAt,
                )
                if (
                    vehicle != null ||
                    instrument != null ||
                    tires != null ||
                    body != null ||
                    climate != null ||
                    environment != null ||
                    parking != null ||
                    radioSnapshot != null ||
                    audio != null ||
                    energy != null
                ) {
                    latest = E01CarDataSnapshot(
                        vehicle = vehicle ?: previous?.vehicle,
                        instrument = instrument ?: previous?.instrument,
                        tires = tires ?: previous?.tires,
                        body = body ?: previous?.body,
                        climate = climate ?: previous?.climate,
                        environment = environment ?: previous?.environment,
                        parking = parking ?: previous?.parking,
                        radio = radioSnapshot ?: previous?.radio,
                        audio = audio ?: previous?.audio,
                        energy = energy ?: previous?.energy,
                        capturedElapsedRealtimeMillis = capturedAt,
                    )
                }
                reportAvailability(latestData())
            }
        } catch (error: Throwable) {
            onDiagnostic("E01 car data poll failed: ${error.javaClass.simpleName}")
        }
    }

    private fun readVehicle(capturedAt: Long): E01VehicleSnapshot? =
        E01VehicleDataDecoder.vehicle(
            responses = VEHICLE_SUBCODES.associateWith(::readCanData),
            capturedElapsedRealtimeMillis = capturedAt,
        )

    private fun readTires(capturedAt: Long): E01TireSnapshot? =
        E01ExtendedDataDecoder.tires(
            detail = readRpc(GET_CAN_DATA_OPCODE, 0, 8, 7),
            pressureWarnings = readRpc(GET_CAN_DATA_OPCODE, 0, 3, 18),
            quickLeakResponses = (19..22).map { signal ->
                readRpc(GET_CAN_DATA_OPCODE, 0, 5, signal)
            },
            capturedElapsedRealtimeMillis = capturedAt,
        )

    private fun readWirelessCharging(
        powerModePayload: ByteArray?,
        capturedAt: Long,
    ): E01WirelessChargingSnapshot? =
        E01ExtendedDataDecoder.wirelessCharging(
            response = readRpc(GET_WIRELESS_CHARGING_OPCODE, 0),
            powerModePayload = powerModePayload,
            capturedElapsedRealtimeMillis = capturedAt,
        )

    private fun readAudio(capturedAt: Long): E01AudioSnapshot? =
        E01ExtendedDataDecoder.audio(
            equalizerPresetResponse = readRpc(GET_EQUALIZER_PRESET_OPCODE, 1),
            equalizerBandsResponse = readRpc(GET_EQUALIZER_BANDS_OPCODE, 1),
            faderBalanceResponse = readRpc(GET_FADER_BALANCE_OPCODE, 1),
            firstEqualizerBandRaw = readSystemSetting("EQHZ"),
            speedCompensationEnabledRaw = readSystemSetting("speedModeDriveSwitch"),
            speedCompensationLevelRaw = readSystemSetting("speedModeDrive"),
            navigationMixRaw = readSystemSetting("NAVI_MIX_SWITCH"),
            capturedElapsedRealtimeMillis = capturedAt,
        )

    private fun readCanData(subcode: Int): ByteArray? {
        val request = ByteArray(RPC_DATA_LENGTH)
        request[0] = subcode.toByte()
        return rpc.getMessage(GET_CAN_DATA_OPCODE, request)
    }

    private fun readRpc(opcode: Int, vararg requestBytes: Int): ByteArray? {
        val request = ByteArray(RPC_DATA_LENGTH)
        requestBytes.forEachIndexed { index, value ->
            require(value in 0..0xff) { "RPC request byte must be unsigned" }
            request[index] = value.toByte()
        }
        return rpc.getMessage(opcode, request)
    }

    private fun readSystemSetting(name: String): Int? = runCatching {
        Settings.System.getString(appContext.contentResolver, name)?.toIntOrNull()
    }.getOrNull()

    private fun publishVehicle(vehicle: E01VehicleSnapshot) {
        val previous = latest
        latest = E01CarDataSnapshot(
            vehicle = vehicle,
            instrument = previous?.instrument,
            tires = previous?.tires,
            body = previous?.body,
            climate = previous?.climate,
            environment = previous?.environment,
            parking = previous?.parking,
            radio = previous?.radio,
            audio = previous?.audio,
            energy = previous?.energy,
            capturedElapsedRealtimeMillis = vehicle.capturedElapsedRealtimeMillis,
        )
    }

    private fun reportAvailability(snapshot: E01CarDataSnapshot?) {
        val availability = buildString {
            append("vehicle=${snapshot?.vehicle != null}")
            append(" instrument=${snapshot?.instrument != null}")
            append(" tires=${snapshot?.tires != null}")
            append(" body=${snapshot?.body != null}")
            append(" climate=${snapshot?.climate != null}")
            append(" environment=${snapshot?.environment != null}")
            append(" parking=${snapshot?.parking != null}")
            append(" radio=${snapshot?.radio != null}")
            append(" audio=${snapshot?.audio != null}")
            append(" energy=${snapshot?.energy != null}")
        }
        if (availability != lastAvailability) {
            lastAvailability = availability
            onDiagnostic("E01 car data $availability")
        }
    }

    private fun shouldRefreshPeripherals(capturedAt: Long): Boolean =
        lastPeripheralRefreshElapsedRealtimeMillis == Long.MIN_VALUE ||
            capturedAt < lastPeripheralRefreshElapsedRealtimeMillis ||
            capturedAt - lastPeripheralRefreshElapsedRealtimeMillis >= PERIPHERAL_POLL_INTERVAL_MILLIS

    private fun isFresh(capturedAt: Long, now: Long): Boolean =
        capturedAt <= now && now - capturedAt <= STALE_AFTER_MILLIS

    private companion object {
        const val GET_CAN_DATA_OPCODE = 1881
        const val GET_WIRELESS_CHARGING_OPCODE = 1649
        const val GET_EQUALIZER_PRESET_OPCODE = 812
        const val GET_EQUALIZER_BANDS_OPCODE = 827
        const val GET_FADER_BALANCE_OPCODE = 805
        const val RPC_DATA_LENGTH = 25
        const val POLL_INTERVAL_MILLIS = 10_000L
        const val PERIPHERAL_POLL_INTERVAL_MILLIS = 30_000L
        const val STALE_AFTER_MILLIS = 90_000L

        val VEHICLE_SUBCODES = listOf(2, 3, 7, 19, 24, 25, 29)
        val STANDARD_SUBCODES = listOf(
            2,
            3,
            4,
            6,
            7,
            9,
            17,
            18,
            19,
            20,
            22,
            23,
            24,
            25,
            26,
            28,
            29,
            41,
            44,
            45,
            46,
            47,
            48,
            49,
            50,
            52,
            53,
            57,
            58,
            87,
        )
    }
}

internal fun E01VehicleSnapshot.toVehicleStatusSnapshot(
    nowElapsedRealtimeMillis: Long,
    staleAfterMillis: Long,
): VehicleStatusSnapshot? {
    require(staleAfterMillis >= 0) { "staleAfterMillis must not be negative" }
    val age = nowElapsedRealtimeMillis - capturedElapsedRealtimeMillis
    if (age < 0 || age > staleAfterMillis) return null
    if (batteryPercent == null && estimatedRangeKm == null) return null
    return VehicleStatusSnapshot(
        rangeKm = estimatedRangeKm,
        rangeWarning = null,
        batteryPercent = batteryPercent,
        currentChargeWh = null,
        maxChargeWh = null,
        maxRangeKm = null,
        charging = when (chargeState) {
            E01ChargeState.CHARGING -> true
            E01ChargeState.COMPLETED, E01ChargeState.DISCHARGING -> false
            E01ChargeState.ERROR, null -> null
        },
    )
}
