package com.geekplay.protocol.carlife

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** Immutable Android prerequisite facts consumed by CarLife session orchestration. */
data class CarLifeStartupPrerequisiteState(
    val microphoneAvailable: Boolean,
    val microphonePermissionResolved: Boolean,
    val awaitingMicrophonePermission: Boolean = false,
) {
    val readyToStart: Boolean
        get() = microphonePermissionResolved
}

sealed interface CarLifeStartupPrerequisiteEvent {
    data class MicrophonePermissionResolved(
        val granted: Boolean,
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
    var state: CarLifeStartupPrerequisiteState = currentState(
        microphonePermissionResolved = false,
    )
        private set

    private val microphonePermission =
        activity.registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            state = state.copy(
                microphoneAvailable = granted,
                microphonePermissionResolved = true,
                awaitingMicrophonePermission = false,
            )
            onEvent(
                CarLifeStartupPrerequisiteEvent.MicrophonePermissionResolved(granted),
            )
        }

    fun refresh() {
        val microphoneAvailable = hasMicrophonePermission()
        state = currentState(
            microphonePermissionResolved =
                state.microphonePermissionResolved || microphoneAvailable,
        ).copy(
            awaitingMicrophonePermission = state.awaitingMicrophonePermission,
        )
    }

    /**
     * Resolves the microphone capability exactly once per Activity lifetime.
     *
     * Permission denial is a resolved optional capability, not a permanent startup blocker:
     * CarLife may continue without microphone uplink.
     */
    fun requestStartupPrerequisites() {
        refresh()
        if (
            state.microphonePermissionResolved ||
            state.awaitingMicrophonePermission
        ) {
            return
        }
        state = state.copy(awaitingMicrophonePermission = true)
        microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun currentState(
        microphonePermissionResolved: Boolean,
    ): CarLifeStartupPrerequisiteState {
        val microphoneAvailable = hasMicrophonePermission()
        return CarLifeStartupPrerequisiteState(
            microphoneAvailable = microphoneAvailable,
            microphonePermissionResolved =
                microphonePermissionResolved || microphoneAvailable,
        )
    }

    private fun hasMicrophonePermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
}
