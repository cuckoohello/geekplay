package com.geekplay

import com.geekplay.ui.host.HostDaytimeRunningLightStatus
import com.geekplay.ui.host.HostDaytimeRunningLightUiState
import com.geekplay.vehicle.lighting.DaytimeRunningLightSnapshot
import com.geekplay.vehicle.lighting.DaytimeRunningLightState
import com.geekplay.vehicle.lighting.VehicleControlAvailability

internal fun DaytimeRunningLightControlState.toHostUiState():
    HostDaytimeRunningLightUiState =
    when (this) {
        DaytimeRunningLightControlState.Unsupported ->
            HostDaytimeRunningLightUiState()
        is DaytimeRunningLightControlState.Loading ->
            previous.toHostUiState(
                status = HostDaytimeRunningLightStatus.LOADING,
                enabled = false,
            )
        is DaytimeRunningLightControlState.Ready ->
            snapshot.toHostUiState(
                status = snapshot.readyStatus,
                enabled = snapshot.canModify,
            )
        is DaytimeRunningLightControlState.Updating ->
            snapshot.toHostUiState(
                status = HostDaytimeRunningLightStatus.UPDATING,
                enabled = false,
            )
        is DaytimeRunningLightControlState.Failed -> {
            val status = when (failure) {
                DaytimeRunningLightControlFailure.READ_UNAVAILABLE ->
                    HostDaytimeRunningLightStatus.READ_FAILED
                DaytimeRunningLightControlFailure.POWER_STATE_NOT_READY ->
                    HostDaytimeRunningLightStatus.POWER_STATE_NOT_READY
                DaytimeRunningLightControlFailure.COMMAND_REJECTED ->
                    HostDaytimeRunningLightStatus.COMMAND_REJECTED
                DaytimeRunningLightControlFailure.NOT_CONFIRMED ->
                    HostDaytimeRunningLightStatus.NOT_CONFIRMED
            }
            snapshot.toHostUiState(
                status = status,
                enabled =
                    snapshot?.canModify == true &&
                        failure in retryableCommandFailures,
            )
        }
    }

private val DaytimeRunningLightSnapshot.readyStatus: HostDaytimeRunningLightStatus
    get() = when (controlAvailability) {
        VehicleControlAvailability.AVAILABLE ->
            HostDaytimeRunningLightStatus.READY
        VehicleControlAvailability.POWER_STATE_UNAVAILABLE ->
            HostDaytimeRunningLightStatus.POWER_STATE_UNAVAILABLE
        VehicleControlAvailability.POWER_STATE_NOT_READY ->
            HostDaytimeRunningLightStatus.POWER_STATE_NOT_READY
    }

private fun DaytimeRunningLightSnapshot?.toHostUiState(
    status: HostDaytimeRunningLightStatus,
    enabled: Boolean,
): HostDaytimeRunningLightUiState =
    HostDaytimeRunningLightUiState(
        supported = true,
        checked = this?.state == DaytimeRunningLightState.ON,
        enabled = enabled,
        status = status,
    )

private val retryableCommandFailures = setOf(
    DaytimeRunningLightControlFailure.COMMAND_REJECTED,
    DaytimeRunningLightControlFailure.NOT_CONFIRMED,
)
