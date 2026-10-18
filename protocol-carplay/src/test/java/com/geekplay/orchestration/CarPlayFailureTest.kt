package com.geekplay.orchestration

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayFailureTest {
    @Test
    fun failuresWithAnExternalRemedyRequireUserAction() {
        val failures = listOf(
            failure(CarPlayFailureStage.WIRELESS_NETWORK, CarPlayFailureKind.NETWORK_SETUP),
            failure(
                CarPlayFailureStage.WIRELESS_BLUETOOTH_DISCOVERY,
                CarPlayFailureKind.BACKEND_UNAVAILABLE,
            ),
            failure(
                CarPlayFailureStage.WIRELESS_BLUETOOTH_DISCOVERY,
                CarPlayFailureKind.DEVICE_DISCOVERY,
            ),
            failure(
                CarPlayFailureStage.WIRED_USB_PERMISSION,
                CarPlayFailureKind.PERMISSION_DENIED,
            ),
            failure(
                CarPlayFailureStage.WIRED_USB_PERMISSION,
                CarPlayFailureKind.PERMISSION_TIMEOUT,
            ),
            failure(CarPlayFailureStage.MFI_AUTHENTICATION, CarPlayFailureKind.ASSET_LOAD),
        )

        failures.forEach { failure ->
            assertTrue("$failure should require user action", failure.requiresUserAction)
        }
    }

    @Test
    fun transientTransportFailuresRemainAutomaticallyRecoverable() {
        val failures = listOf(
            failure(CarPlayFailureStage.WIRELESS_CONTROL, CarPlayFailureKind.IO),
            failure(CarPlayFailureStage.WIRELESS_TUNNEL, CarPlayFailureKind.CHANNEL_CLOSED),
            failure(CarPlayFailureStage.AIRPLAY_TRANSPORT, CarPlayFailureKind.NETWORK_SETUP),
        )

        failures.forEach { failure ->
            assertFalse("$failure should remain recoverable", failure.requiresUserAction)
        }
    }

    private fun failure(
        stage: CarPlayFailureStage,
        kind: CarPlayFailureKind,
    ) = CarPlayFailure(
        stage = stage,
        kind = kind,
        detail = "test",
    )
}
