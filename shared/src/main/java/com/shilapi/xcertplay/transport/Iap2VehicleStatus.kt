package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.iap2.body.Iap2BodyBuilder
import com.shilapi.xcertplay.iap2.message.Iap2Messages
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import kotlin.math.min
import kotlin.math.roundToLong

/** One vehicle reading. Null means the source did not provide that field. */
data class VehicleStatusSnapshot(
    val rangeKm: Int? = null,
    val rangeWarning: Boolean? = null,
    val batteryPercent: Double? = null,
    val minChargeWh: Long? = null,
    val currentChargeWh: Long? = null,
    val maxChargeWh: Long? = null,
    val maxRangeKm: Int? = null,
    val charging: Boolean? = null,
) {
    init {
        require(
            rangeKm != null ||
                rangeWarning != null ||
                batteryPercent != null ||
                minChargeWh != null ||
                currentChargeWh != null ||
                maxChargeWh != null ||
                maxRangeKm != null ||
                charging != null,
        ) {
            "At least one vehicle status field is required"
        }
    }
}

/** Supplies cached vehicle status to the iAP2 control loop. */
fun interface VehicleStatusProvider {
    fun snapshot(): VehicleStatusSnapshot?
}

/** The charging inlets declared by the vehicle information component. */
enum class EvChargingConnectors(internal vararg val wireValues: Int) {
    CCS2_TYPE2(1, 4),
    GB_T(5, 6),
    CCS1_J1772(0, 2),
}

data class VehicleStatusCapabilities(
    val range: Boolean,
    val rangeWarning: Boolean,
    val electricChargeInfo: Boolean,
    val maxRange: Boolean,
) {
    companion object {
        val FULL = VehicleStatusCapabilities(
            range = true,
            rangeWarning = true,
            electricChargeInfo = true,
            maxRange = true,
        )

        fun from(snapshot: VehicleStatusSnapshot): VehicleStatusCapabilities =
            VehicleStatusCapabilities(
                range = snapshot.rangeKm != null,
                rangeWarning = snapshot.rangeWarning != null,
                electricChargeInfo =
                    snapshot.batteryPercent != null ||
                        snapshot.minChargeWh != null ||
                        snapshot.currentChargeWh != null ||
                        snapshot.maxChargeWh != null ||
                        snapshot.charging != null,
                maxRange = snapshot.maxRangeKm != null,
            )
    }
}

/**
 * Removes the vehicle declaration when no reading is available and narrows its advertised
 * capabilities to fields the provider actually supplied.
 */
fun Iap2IdentificationConfig.withVehicleStatusFrom(
    provider: VehicleStatusProvider?,
): Iap2IdentificationConfig {
    if (!vehicleStatusEnabled) return this
    val reading = provider?.snapshot()
        ?: return copy(vehicleStatusEnabled = false)
    return copy(vehicleStatusCapabilities = VehicleStatusCapabilities.from(reading))
}

object Iap2VehicleStatus {
    const val START_VEHICLE_STATUS_UPDATES = 0xA100
    const val VEHICLE_STATUS_UPDATE = 0xA101
    const val STOP_VEHICLE_STATUS_UPDATES = 0xA102
    const val UPDATE_INTERVAL_MILLIS = 30_000L

    private const val ENGINE_TYPE_ELECTRIC = 2

    /** IdentificationInformation parameters 20 (VehicleInformation) and 21 (VehicleStatus). */
    fun Iap2BodyBuilder.electricVehicleComponents(
        name: String,
        connectors: EvChargingConnectors,
        capabilities: VehicleStatusCapabilities,
    ) {
        group(20) {
            u16(0, 3)
            string(1, name)
            u8(2, ENGINE_TYPE_ELECTRIC)
            string(6, name)
            string(8, name)
            for (connector in connectors.wireValues) u8(11, connector)
        }
        group(21) {
            u16(0, 4)
            string(1, name)
            optionalVoid(3, capabilities.range)
            optionalVoid(6, capabilities.rangeWarning)
            optionalVoid(11, capabilities.range)
            optionalVoid(15, capabilities.rangeWarning)
            optionalVoid(21, capabilities.electricChargeInfo)
            optionalVoid(30, capabilities.maxRange)
        }
    }

    fun update(status: VehicleStatusSnapshot): Iap2Frame =
        Iap2Messages.buildRaw(VEHICLE_STATUS_UPDATE) {
            status.rangeKm?.let { range ->
                u16(3, range.coerceIn(0, 0xffff))
                u16(11, range.coerceIn(0, 0xffff))
            }
            status.rangeWarning?.let { warning ->
                bool(6, warning)
                bool(15, warning)
            }
            optionalU32(21, status.minChargeWh?.coerceAtLeast(0))
            optionalU32(22, status.currentChargeWh?.coerceAtLeast(0))
            optionalU32(23, status.maxChargeWh?.coerceAtLeast(0))
            optionalU32(
                24,
                status.batteryPercent
                    ?.coerceIn(0.0, 100.0)
                    ?.times(1_000)
                    ?.roundToLong(),
            )
            status.charging?.let { bool(25, it) }
            optionalU16(30, status.maxRangeKm?.coerceIn(0, 0xffff))
        }
}

/** Serves Start/StopVehicleStatusUpdates inside a control-session receive loop. */
internal class Iap2VehicleStatusReporter(
    private val provider: VehicleStatusProvider?,
    private val onProgress: (String) -> Unit,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var active = false
    private var lastSentNanos = 0L

    fun handle(frame: Iap2Frame, send: (Iap2Frame) -> Unit): Boolean = when (frame.messageId) {
        Iap2VehicleStatus.START_VEHICLE_STATUS_UPDATES -> {
            active = provider != null
            onProgress("iap2 rx=0xa100 start-vehicle-status provider=${provider != null}")
            if (active) sendNow(send)
            true
        }
        Iap2VehicleStatus.STOP_VEHICLE_STATUS_UPDATES -> {
            active = false
            onProgress("iap2 rx=0xa102 stop-vehicle-status")
            true
        }
        else -> false
    }

    fun tick(send: (Iap2Frame) -> Unit) {
        val intervalNanos = Iap2VehicleStatus.UPDATE_INTERVAL_MILLIS * NANOS_PER_MILLISECOND
        if (active && nanoTime() - lastSentNanos >= intervalNanos) sendNow(send)
    }

    fun pollTimeout(remainingMillis: Long): Long =
        if (active) min(remainingMillis, Iap2VehicleStatus.UPDATE_INTERVAL_MILLIS) else remainingMillis

    private fun sendNow(send: (Iap2Frame) -> Unit) {
        val status = provider?.snapshot() ?: return
        send(Iap2VehicleStatus.update(status))
        lastSentNanos = nanoTime()
        onProgress("iap2 tx=0xa101 vehicle-status fields=${VehicleStatusCapabilities.from(status)}")
    }

    private companion object {
        const val NANOS_PER_MILLISECOND = 1_000_000L
    }
}
