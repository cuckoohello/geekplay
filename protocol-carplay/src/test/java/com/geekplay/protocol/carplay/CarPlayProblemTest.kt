package com.geekplay.protocol.carplay

import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.RequiredUserAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayProblemTest {
    @Test
    fun aPhoneThatNeverStartsIap2IsRetryableOnEveryHeadUnit() {
        val failure = CarPlayFailure(
            stage = CarPlayFailureStage.WIRELESS_IAP2_READY,
            kind = CarPlayFailureKind.IAP2_READY,
            detail = "iPhone did not start iAP2 over Bluetooth within 10000ms",
        )

        val problem = failure.toProjectionProblem()

        assertTrue(failure.requiresUserAction)
        assertEquals(ProjectionProblemCategory.PROTOCOL, problem.category)
        assertEquals("protocol.iap2-ready", problem.diagnosticCode)
        assertEquals(RequiredUserAction.RETRY, problem.requiredAction)
        assertTrue(problem.retryable)
    }

    @Test
    fun otherProtocolFailuresKeepTheirOwnActions() {
        val network = CarPlayFailure(
            stage = CarPlayFailureStage.WIRELESS_NETWORK,
            kind = CarPlayFailureKind.NETWORK_SETUP,
            detail = "hotspot failed",
        ).toProjectionProblem()
        val release = CarPlayFailure(
            stage = CarPlayFailureStage.WIRELESS_NETWORK,
            kind = CarPlayFailureKind.NETWORK_RELEASE,
            detail = "release failed",
        ).toProjectionProblem()

        assertEquals(RequiredUserAction.ENABLE_WIFI, network.requiredAction)
        assertEquals(RequiredUserAction.RESTART_APP, release.requiredAction)
        assertNull(release.requiredAction?.takeIf { it == RequiredUserAction.RETRY })
    }
}
