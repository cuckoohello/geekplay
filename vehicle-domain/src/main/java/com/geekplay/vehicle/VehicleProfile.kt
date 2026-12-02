package com.geekplay.vehicle

enum class VehicleType {
    COMBUSTION,
    HYBRID,
    ELECTRIC,
}

/** Static vehicle facts, independent of the protocol consuming live vehicle readings. */
data class VehicleProfile(
    val type: VehicleType,
)
