package com.geekplay.transport

import com.geekplay.iap2.body.Iap2BodyBuilder
import com.geekplay.iap2.message.Iap2Messages
import com.geekplay.iap2.wire.Iap2Frame
import com.geekplay.vehicle.status.VehicleChargingConnector
import com.geekplay.vehicle.status.VehicleStatusSnapshot
import com.geekplay.vehicle.status.VehicleStatusSource
import kotlin.math.min
import kotlin.math.roundToLong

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
 * Removes the declaration when no fresh reading is available and narrows it to supplied fields.
 */
fun Iap2IdentificationConfig.withVehicleStatusFrom(
    source: VehicleStatusSource?,
): Iap2IdentificationConfig {
    if (vehicleStatusProfile == null) return this
    val reading = source?.snapshot()
        ?: return copy(vehicleStatusProfile = null)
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
        connectors: Set<VehicleChargingConnector>,
        capabilities: VehicleStatusCapabilities,
    ) {
        group(20) {
            u16(0, 3)
            string(1, name)
            u8(2, ENGINE_TYPE_ELECTRIC)
            string(6, name)
            string(8, name)
            connectors.sortedBy(VehicleChargingConnector::ordinal).forEach { connector ->
                connector.wireValues.forEach { wireValue -> u8(11, wireValue) }
            }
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
                u16(3, range.coerceAtMost(0xffff))
                u16(11, range.coerceAtMost(0xffff))
            }
            status.rangeWarning?.let { warning ->
                bool(6, warning)
                bool(15, warning)
            }
            optionalU32(21, status.minChargeWh?.coerceAtMost(0xffff_ffffL))
            optionalU32(22, status.currentChargeWh?.coerceAtMost(0xffff_ffffL))
            optionalU32(23, status.maxChargeWh?.coerceAtMost(0xffff_ffffL))
            optionalU32(
                24,
                status.batteryPercent
                    ?.times(1_000)
                    ?.roundToLong(),
            )
            status.charging?.let { bool(25, it) }
            optionalU16(30, status.maxRangeKm?.coerceAtMost(0xffff))
        }

    private val VehicleChargingConnector.wireValues: IntArray
        get() = when (this) {
            VehicleChargingConnector.CCS2_TYPE2 -> intArrayOf(1, 4)
            VehicleChargingConnector.GB_T -> intArrayOf(5, 6)
            VehicleChargingConnector.CCS1_J1772 -> intArrayOf(0, 2)
        }
}

/** Serves Start/StopVehicleStatusUpdates inside a control-session receive loop. */
internal class Iap2VehicleStatusReporter(
    private val source: VehicleStatusSource?,
    private val onProgress: (String) -> Unit,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var active = false
    private var lastSentNanos = 0L

    fun handle(frame: Iap2Frame, send: (Iap2Frame) -> Unit): Boolean = when (frame.messageId) {
        Iap2VehicleStatus.START_VEHICLE_STATUS_UPDATES -> {
            active = source != null
            onProgress("iap2 rx=0xa100 start-vehicle-status source=${source != null}")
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
        if (active) {
            min(remainingMillis, Iap2VehicleStatus.UPDATE_INTERVAL_MILLIS)
        } else {
            remainingMillis
        }

    private fun sendNow(send: (Iap2Frame) -> Unit) {
        val status = source?.snapshot() ?: return
        send(Iap2VehicleStatus.update(status))
        lastSentNanos = nanoTime()
        onProgress(
            "iap2 tx=0xa101 vehicle-status fields=${VehicleStatusCapabilities.from(status)}",
        )
    }

    private companion object {
        const val NANOS_PER_MILLISECOND = 1_000_000L
    }
}
