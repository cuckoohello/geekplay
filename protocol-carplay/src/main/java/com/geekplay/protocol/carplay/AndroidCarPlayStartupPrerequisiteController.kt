package com.geekplay.protocol.carplay

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.geekplay.network.CarPlayVpnService

/**
 * Factual Android prerequisite state for starting or recovering a CarPlay session.
 *
 * The state deliberately contains no UI copy and no session lifecycle state. The protocol host
 * decides when a session should start; this controller only owns permission/consent contracts and
 * reports whether the Android prerequisites for that decision are satisfied.
 */
data class CarPlayStartupPrerequisiteState(
    val microphoneAvailable: Boolean,
    val preciseLocationAvailable: Boolean,
    val vpnConsentAvailable: Boolean,
    val awaitingMicrophonePermission: Boolean = false,
    val awaitingLocationPermission: Boolean = false,
    val awaitingVpnConsent: Boolean = false,
)

/** Typed outcomes that require protocol-presentation or settings decisions by the host. */
sealed interface CarPlayStartupPrerequisiteEvent {
    data class MicrophonePermissionResolved(
        val granted: Boolean,
        val requestedForGainTest: Boolean,
    ) : CarPlayStartupPrerequisiteEvent

    data class LocationPermissionResolved(
        val preciseLocationGranted: Boolean,
        val approximateLocationGranted: Boolean,
    ) : CarPlayStartupPrerequisiteEvent

    data class VpnConsentResolved(
        val granted: Boolean,
    ) : CarPlayStartupPrerequisiteEvent
}

/**
 * Owns wired VPN consent and optional CarPlay feature permissions.
 *
 * This type must be constructed while the host Activity is being created, before it reaches
 * STARTED. Keeping contract registration and its state in the CarPlay vertical prevents the
 * generic host or presentation coordinator from acquiring protocol-specific permission flags.
 */
class AndroidCarPlayStartupPrerequisiteController(
    private val activity: ComponentActivity,
    private val onEvent: (CarPlayStartupPrerequisiteEvent) -> Unit,
) {
    var state: CarPlayStartupPrerequisiteState = currentState(
        vpnConsentAvailable = false,
    )
        private set

    private var microphoneRequestedForGainTest = false

    private val vpnConsent =
        activity.registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            state = state.copy(
                vpnConsentAvailable = result.resultCode == Activity.RESULT_OK,
                awaitingVpnConsent = false,
            )
            onEvent(
                CarPlayStartupPrerequisiteEvent.VpnConsentResolved(
                    granted = state.vpnConsentAvailable,
                ),
            )
        }

    private val microphonePermission =
        activity.registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            val requestedForGainTest = microphoneRequestedForGainTest
            microphoneRequestedForGainTest = false
            state = state.copy(
                microphoneAvailable = granted,
                awaitingMicrophonePermission = false,
            )
            onEvent(
                CarPlayStartupPrerequisiteEvent.MicrophonePermissionResolved(
                    granted = granted,
                    requestedForGainTest = requestedForGainTest,
                ),
            )
        }

    private val locationPermission =
        activity.registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) { grants ->
            state = state.copy(
                preciseLocationAvailable = hasFineLocationPermission(),
                awaitingLocationPermission = false,
            )
            onEvent(
                CarPlayStartupPrerequisiteEvent.LocationPermissionResolved(
                    preciseLocationGranted = state.preciseLocationAvailable,
                    approximateLocationGranted =
                        grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true,
                ),
            )
        }

    fun refresh() {
        state = state.copy(
            microphoneAvailable = hasPermission(Manifest.permission.RECORD_AUDIO),
            preciseLocationAvailable = hasFineLocationPermission(),
        )
    }

    fun requestWiredTransportConsent() {
        refresh()
        requestVpnConsent()
    }

    fun requestLocationPermission() {
        refresh()
        if (state.preciseLocationAvailable || state.awaitingLocationPermission) return
        state = state.copy(awaitingLocationPermission = true)
        locationPermission.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ),
        )
    }

    /**
     * Returns true when the gain test may start immediately. Otherwise a typed microphone result
     * event is emitted after the user answers the permission request.
     */
    fun requestMicrophoneForGainTest(): Boolean {
        refresh()
        if (state.microphoneAvailable) return true
        microphoneRequestedForGainTest = true
        requestMicrophonePermission(forGainTest = true)
        return false
    }

    fun cancelMicrophoneGainTestRequest() {
        microphoneRequestedForGainTest = false
    }

    private fun requestMicrophonePermission(forGainTest: Boolean) {
        if (state.microphoneAvailable || state.awaitingMicrophonePermission) return
        microphoneRequestedForGainTest =
            microphoneRequestedForGainTest || forGainTest
        state = state.copy(awaitingMicrophonePermission = true)
        microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun requestVpnConsent() {
        if (state.awaitingVpnConsent) return
        val consent = CarPlayVpnService.prepare(activity)
        if (consent == null) {
            state = state.copy(vpnConsentAvailable = true)
            return
        }
        state = state.copy(vpnConsentAvailable = false, awaitingVpnConsent = true)
        vpnConsent.launch(consent)
    }

    private fun currentState(vpnConsentAvailable: Boolean) = CarPlayStartupPrerequisiteState(
        microphoneAvailable = hasPermission(Manifest.permission.RECORD_AUDIO),
        preciseLocationAvailable = hasFineLocationPermission(),
        vpnConsentAvailable = vpnConsentAvailable,
    )

    private fun hasFineLocationPermission(): Boolean =
        hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasPermission(permission: String): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
