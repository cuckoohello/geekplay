package com.geekplay.vehicle.status

import java.io.Closeable

enum class VehicleChargingConnector {
    CCS2_TYPE2,
    GB_T,
    CCS1_J1772,
}

data class VehicleStatusProfile(
    val chargingConnectors: Set<VehicleChargingConnector>,
) {
    init {
        require(chargingConnectors.isNotEmpty()) {
            "At least one charging connector is required"
        }
    }
}

/**
 * One vehicle reading. Null means the source did not provide that field.
 */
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
        require(rangeKm == null || rangeKm >= 0) { "rangeKm must not be negative" }
        require(maxRangeKm == null || maxRangeKm >= 0) {
            "maxRangeKm must not be negative"
        }
        require(batteryPercent == null || batteryPercent in 0.0..100.0) {
            "batteryPercent must be in 0..100"
        }
        require(minChargeWh == null || minChargeWh >= 0) {
            "minChargeWh must not be negative"
        }
        require(currentChargeWh == null || currentChargeWh >= 0) {
            "currentChargeWh must not be negative"
        }
        require(maxChargeWh == null || maxChargeWh >= 0) {
            "maxChargeWh must not be negative"
        }
    }
}

interface VehicleStatusSource : Closeable {
    /** Starts source-owned polling. Implementations must be idempotent. */
    fun start()

    /** Returns only a current cached reading, or null when unavailable or stale. */
    fun snapshot(): VehicleStatusSnapshot?
}

fun interface VehicleStatusSourceFactory {
    fun create(): VehicleStatusSource
}
