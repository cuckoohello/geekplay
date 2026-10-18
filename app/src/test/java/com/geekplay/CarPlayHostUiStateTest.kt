package com.geekplay

import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.RequiredUserAction
import com.geekplay.protocol.carplay.toProjectionProblem
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayHostUiStateTest {
    @Test
    fun networkSetupFailureUsesAnActionableMessage() {
        val failure = CarPlayFailure(
            stage = CarPlayFailureStage.WIRELESS_NETWORK,
            kind = CarPlayFailureKind.NETWORK_SETUP,
            detail = "Wi-Fi P2P is busy",
        )

        assertEquals(
            R.string.carplay_failure_wireless_network,
            carPlayFailureMessageResource(failure),
        )
        assertEquals(
            ProjectionProblemCategory.NETWORK,
            failure.toProjectionProblem().category,
        )
        assertEquals(
            RequiredUserAction.ENABLE_WIFI,
            failure.toProjectionProblem().requiredAction,
        )
    }

    @Test
    fun displayChangesCannotBypassSettingsOrManualRetryGates() {
        assertTrue(
            shouldReconcileDisplayChange(
                settingsOpen = false,
                retryAvailable = false,
            ),
        )
        assertFalse(
            shouldReconcileDisplayChange(
                settingsOpen = true,
                retryAvailable = false,
            ),
        )
        assertFalse(
            shouldReconcileDisplayChange(
                settingsOpen = false,
                retryAvailable = true,
            ),
        )
    }

    @Test
    fun settingsViewportCannotReplaceTheNegotiatedProjectionSize() {
        val negotiated = DisplaySize(1_920, 1_080)
        val settingsViewport = DisplaySize(1_793, 1_008)

        assertEquals(
            negotiated,
            selectProjectionDisplaySize(
                current = negotiated,
                measured = settingsViewport,
                settingsOpen = true,
            ),
        )
        assertNull(
            selectProjectionDisplaySize(
                current = null,
                measured = settingsViewport,
                settingsOpen = true,
            ),
        )
        assertEquals(
            settingsViewport,
            selectProjectionDisplaySize(
                current = negotiated,
                measured = settingsViewport,
                settingsOpen = false,
            ),
        )
    }
}
