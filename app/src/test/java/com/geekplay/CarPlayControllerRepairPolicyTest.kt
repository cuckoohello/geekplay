package com.geekplay

import com.geekplay.orchestration.CarPlayFailureKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayControllerRepairPolicyTest {
    @Test
    fun offersRepairOnlyForAnIap2ReadyFailure() {
        assertTrue(
            CarPlayControllerRepairPolicy.isRepairableFailure(
                CarPlayFailureKind.IAP2_READY,
            ),
        )
        (CarPlayFailureKind.entries - CarPlayFailureKind.IAP2_READY).forEach { kind ->
            assertFalse(
                "$kind must stay outside the controller repair offer",
                CarPlayControllerRepairPolicy.isRepairableFailure(kind),
            )
        }
    }
}
