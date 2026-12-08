package com.geekplay

import com.geekplay.protocol.carlife.CarLifeFailureKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeControllerRepairPolicyTest {
    @Test
    fun onlySppBootstrapFailuresAreControllerShaped() {
        assertTrue(
            CarLifeControllerRepairPolicy.isRepairableFailure(
                CarLifeFailureKind.WIRELESS_BOOTSTRAP_FAILED,
            ),
        )
        assertTrue(
            CarLifeControllerRepairPolicy.isRepairableFailure(
                CarLifeFailureKind.WIRELESS_BOOTSTRAP_TIMEOUT,
            ),
        )
        (CarLifeFailureKind.entries - setOf(
            CarLifeFailureKind.WIRELESS_BOOTSTRAP_FAILED,
            CarLifeFailureKind.WIRELESS_BOOTSTRAP_TIMEOUT,
        )).forEach { kind ->
            assertFalse(
                "$kind must stay outside the controller repair offer",
                CarLifeControllerRepairPolicy.isRepairableFailure(kind),
            )
        }
    }
}
