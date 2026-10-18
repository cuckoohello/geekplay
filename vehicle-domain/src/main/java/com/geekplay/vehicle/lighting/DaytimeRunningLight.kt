package com.geekplay.vehicle.lighting

enum class DaytimeRunningLightState {
    OFF,
    ON,
}

enum class VehicleControlAvailability {
    AVAILABLE,
    POWER_STATE_UNAVAILABLE,
    POWER_STATE_NOT_READY,
}

data class DaytimeRunningLightSnapshot(
    val state: DaytimeRunningLightState,
    val controlAvailability: VehicleControlAvailability,
) {
    val canModify: Boolean
        get() = controlAvailability == VehicleControlAvailability.AVAILABLE
}

enum class DaytimeRunningLightUpdateStatus {
    APPLIED,
    ALREADY_APPLIED,
    UNAVAILABLE,
    POWER_STATE_NOT_READY,
    COMMAND_REJECTED,
    NOT_CONFIRMED,
}

data class DaytimeRunningLightUpdateResult(
    val status: DaytimeRunningLightUpdateStatus,
    val snapshot: DaytimeRunningLightSnapshot?,
)

/**
 * Reads and updates the vehicle's persistent daytime-running-light preference.
 *
 * Implementations must gate writes on current vehicle power state and confirm them by readback.
 */
interface DaytimeRunningLightController {
    fun read(): DaytimeRunningLightSnapshot?

    fun update(target: DaytimeRunningLightState): DaytimeRunningLightUpdateResult
}
