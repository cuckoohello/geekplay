package com.geekplay.protocol.carlife

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** Android capability facts. Neither microphone nor GPS grants are a transport prerequisite. */
data class CarLifeStartupPrerequisiteState(
    val microphoneAvailable: Boolean,
    val preciseLocationAvailable: Boolean,
    val awaitingLocationPermission: Boolean = false,
)

sealed interface CarLifeStartupPrerequisiteEvent {
    data class LocationPermissionResolved(
        val preciseLocationGranted: Boolean,
        val approximateLocationGranted: Boolean,
    ) : CarLifeStartupPrerequisiteEvent
}

/**
 * Owns CarLife-specific Android Activity Result contracts.
 *
 * USB permission and AOA re-enumeration remain with the CarLife wired transport flow: unlike the
 * microphone decision, those prerequisites are scoped to one concrete USB device rather than the
 * whole protocol session.
 */
class AndroidCarLifeStartupPrerequisiteController(
    private val activity: ComponentActivity,
    private val onEvent: (CarLifeStartupPrerequisiteEvent) -> Unit,
) {
    var state = CarLifeStartupPrerequisiteState(hasMicrophonePermission(), hasPreciseLocationPermission())
        private set

    private val locationPermission =
        activity.registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) { result ->
            state = state.copy(
                preciseLocationAvailable =
                    result[Manifest.permission.ACCESS_FINE_LOCATION] == true,
                awaitingLocationPermission = false,
            )
            onEvent(
                CarLifeStartupPrerequisiteEvent.LocationPermissionResolved(
                    preciseLocationGranted = state.preciseLocationAvailable,
                    approximateLocationGranted =
                        result[Manifest.permission.ACCESS_COARSE_LOCATION] == true,
                ),
            )
        }

    fun refresh() {
        state = state.copy(
            microphoneAvailable = hasMicrophonePermission(),
            preciseLocationAvailable = hasPreciseLocationPermission(),
        )
    }

    fun requestLocationPermission() {
        refresh()
        if (state.preciseLocationAvailable || state.awaitingLocationPermission) return
        state = state.copy(awaitingLocationPermission = true)
        locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    private fun hasMicrophonePermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasPreciseLocationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
}
