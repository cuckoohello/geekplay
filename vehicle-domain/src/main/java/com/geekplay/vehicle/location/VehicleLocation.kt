package com.geekplay.vehicle.location

import java.io.Closeable

enum class VehicleLocationProvider { UNKNOWN, GPS, NETWORK, FUSED }

/** One validated head-unit location fix, timestamped in both UTC and monotonic time domains. */
data class VehicleLocationFix(
    val latitudeDegrees: Double,
    val longitudeDegrees: Double,
    val altitudeMeters: Double?,
    val bearingDegrees: Double?,
    val speedMetersPerSecond: Double?,
    val accuracyMeters: Double?,
    val timestampMillis: Long,
    val receivedElapsedRealtimeMillis: Long,
    val satellitesUsed: Int = 0,
    val satellitesVisible: Int = 0,
    val provider: VehicleLocationProvider = VehicleLocationProvider.UNKNOWN,
) {
    init {
        require(latitudeDegrees.isFinite() && latitudeDegrees in -90.0..90.0)
        require(longitudeDegrees.isFinite() && longitudeDegrees in -180.0..180.0)
        require(altitudeMeters == null || altitudeMeters.isFinite())
        require(bearingDegrees == null || bearingDegrees.isFinite())
        require(speedMetersPerSecond == null || speedMetersPerSecond.isFinite())
        require(accuracyMeters == null || accuracyMeters.isFinite())
        require(satellitesUsed >= 0)
        require(satellitesVisible >= 0)
    }
}

fun interface VehicleLocationSource {
    /**
     * Starts updates and returns their ownership handle, or `null` when no Android provider or
     * permission is available. Closing the handle must synchronously stop future callbacks.
     */
    fun observe(observer: (VehicleLocationFix) -> Unit): Closeable?
}
