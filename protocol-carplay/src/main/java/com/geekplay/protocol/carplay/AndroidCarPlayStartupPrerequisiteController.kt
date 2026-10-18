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
    val microphonePermissionResolved: Boolean,
    val preciseLocationAvailable: Boolean,
    val wirelessPermissionsAvailable: Boolean,
    val vpnConsentAvailable: Boolean,
    val awaitingMicrophonePermission: Boolean = false,
    val awaitingLocationPermission: Boolean = false,
    val awaitingWirelessPermissions: Boolean = false,
    val awaitingVpnConsent: Boolean = false,
) {
    fun readyFor(
        wireless: Boolean,
        locationReportingEnabled: Boolean,
    ): Boolean =
        microphonePermissionResolved &&
            (!locationReportingEnabled || preciseLocationAvailable) &&
            if (wireless) wirelessPermissionsAvailable else vpnConsentAvailable
}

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

    data class WirelessPermissionsResolved(
        val granted: Boolean,
    ) : CarPlayStartupPrerequisiteEvent

    data class VpnConsentResolved(
        val granted: Boolean,
    ) : CarPlayStartupPrerequisiteEvent
}

/**
 * Owns every Android Activity Result contract required before CarPlay can start.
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
        microphonePermissionResolved = false,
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

    private val wirelessPermissions =
        activity.registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) {
            state = state.copy(
                wirelessPermissionsAvailable = hasRequiredWirelessPermissions(),
                awaitingWirelessPermissions = false,
            )
            onEvent(
                CarPlayStartupPrerequisiteEvent.WirelessPermissionsResolved(
                    granted = state.wirelessPermissionsAvailable,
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
                microphonePermissionResolved = true,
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

    /**
     * Re-reads permissions that may have changed in system settings while preserving whether the
     * user has already answered the microphone request in this host lifetime.
     */
    fun refresh() {
        val microphoneAvailable = hasPermission(Manifest.permission.RECORD_AUDIO)
        state = currentState(
            microphonePermissionResolved =
                state.microphonePermissionResolved || microphoneAvailable,
            vpnConsentAvailable = state.vpnConsentAvailable,
        ).copy(
            awaitingMicrophonePermission = state.awaitingMicrophonePermission,
            awaitingLocationPermission = state.awaitingLocationPermission,
            awaitingWirelessPermissions = state.awaitingWirelessPermissions,
            awaitingVpnConsent = state.awaitingVpnConsent,
        )
    }

    /**
     * Advances the ordered startup sequence by at most one external request.
     *
     * Calling this repeatedly is safe: an in-flight contract is never launched twice. The host
     * should call it again after receiving an event so it can apply typed settings consequences
     * (for example disabling location reporting after a denial) before the next request.
     */
    fun requestStartupPrerequisites(
        wireless: Boolean,
        locationReportingEnabled: Boolean,
    ) {
        refresh()
        when {
            !state.microphonePermissionResolved -> requestMicrophonePermission(
                forGainTest = false,
            )
            locationReportingEnabled && !state.preciseLocationAvailable ->
                requestLocationPermission()
            wireless -> requestWirelessPermissions()
            else -> requestVpnConsent()
        }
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
        if (state.vpnConsentAvailable || state.awaitingVpnConsent) return
        val consent = CarPlayVpnService.prepare(activity)
        if (consent == null) {
            state = state.copy(vpnConsentAvailable = true)
            return
        }
        state = state.copy(awaitingVpnConsent = true)
        vpnConsent.launch(consent)
    }

    private fun requestWirelessPermissions() {
        if (state.wirelessPermissionsAvailable || state.awaitingWirelessPermissions) return
        state = state.copy(awaitingWirelessPermissions = true)
        wirelessPermissions.launch(requiredWirelessPermissions().toTypedArray())
    }

    private fun currentState(
        microphonePermissionResolved: Boolean,
        vpnConsentAvailable: Boolean,
    ): CarPlayStartupPrerequisiteState {
        val microphoneAvailable = hasPermission(Manifest.permission.RECORD_AUDIO)
        return CarPlayStartupPrerequisiteState(
            microphoneAvailable = microphoneAvailable,
            microphonePermissionResolved =
                microphonePermissionResolved || microphoneAvailable,
            preciseLocationAvailable = hasFineLocationPermission(),
            wirelessPermissionsAvailable = hasRequiredWirelessPermissions(),
            vpnConsentAvailable = vpnConsentAvailable,
        )
    }

    private fun hasFineLocationPermission(): Boolean =
        hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasRequiredWirelessPermissions(): Boolean =
        requiredWirelessPermissions().all(::hasPermission)

    private fun hasPermission(permission: String): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun requiredWirelessPermissions(): List<String> =
        requiredCarPlayWirelessPermissions(Build.VERSION.SDK_INT)
}

internal fun requiredCarPlayWirelessPermissions(apiLevel: Int): List<String> = when {
    apiLevel >= Build.VERSION_CODES.TIRAMISU -> listOf(
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.NEARBY_WIFI_DEVICES,
    )
    apiLevel >= Build.VERSION_CODES.S -> listOf(
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.ACCESS_FINE_LOCATION,
    )
    apiLevel >= Build.VERSION_CODES.M -> listOf(
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.ACCESS_FINE_LOCATION,
    )
    else -> emptyList()
}
