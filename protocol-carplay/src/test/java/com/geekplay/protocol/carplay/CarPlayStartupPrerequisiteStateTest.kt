package com.geekplay.protocol.carplay

import android.Manifest
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayStartupPrerequisiteStateTest {
    @Test
    fun wiredStartupRequiresMicrophoneResolutionLocationAndVpnConsent() {
        val ready = readyState()

        assertTrue(
            ready.readyFor(
                wireless = false,
                locationReportingEnabled = true,
            ),
        )
        assertFalse(
            ready.copy(vpnConsentAvailable = false).readyFor(
                wireless = false,
                locationReportingEnabled = true,
            ),
        )
        assertFalse(
            ready.copy(preciseLocationAvailable = false).readyFor(
                wireless = false,
                locationReportingEnabled = true,
            ),
        )
        assertTrue(
            ready.copy(preciseLocationAvailable = false).readyFor(
                wireless = false,
                locationReportingEnabled = false,
            ),
        )
    }

    @Test
    fun wirelessStartupDoesNotDependOnVpnConsent() {
        val wirelessReady = readyState().copy(
            wirelessPermissionsAvailable = true,
            vpnConsentAvailable = false,
        )

        assertTrue(
            wirelessReady.readyFor(
                wireless = true,
                locationReportingEnabled = true,
            ),
        )
        assertFalse(
            wirelessReady.copy(wirelessPermissionsAvailable = false).readyFor(
                wireless = true,
                locationReportingEnabled = true,
            ),
        )
    }

    @Test
    fun microphoneMayBeUnavailableAfterThePermissionDecision() {
        assertTrue(
            readyState().copy(microphoneAvailable = false).readyFor(
                wireless = false,
                locationReportingEnabled = true,
            ),
        )
        assertFalse(
            readyState().copy(
                microphoneAvailable = false,
                microphonePermissionResolved = false,
            ).readyFor(
                wireless = false,
                locationReportingEnabled = true,
            ),
        )
    }

    @Test
    fun wirelessPermissionsFollowAndroidPlatformRequirements() {
        assertEquals(
            emptyList<String>(),
            requiredCarPlayWirelessPermissions(Build.VERSION_CODES.LOLLIPOP_MR1),
        )
        assertEquals(
            listOf(
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ),
            requiredCarPlayWirelessPermissions(Build.VERSION_CODES.M),
        )
        assertEquals(
            listOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ),
            requiredCarPlayWirelessPermissions(Build.VERSION_CODES.S),
        )
        assertEquals(
            listOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.NEARBY_WIFI_DEVICES,
            ),
            requiredCarPlayWirelessPermissions(Build.VERSION_CODES.TIRAMISU),
        )
    }

    private fun readyState() = CarPlayStartupPrerequisiteState(
        microphoneAvailable = true,
        microphonePermissionResolved = true,
        preciseLocationAvailable = true,
        wirelessPermissionsAvailable = true,
        vpnConsentAvailable = true,
    )
}
