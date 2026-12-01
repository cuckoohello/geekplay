package com.geekplay

import com.geekplay.application.ProjectionPhase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectionSessionServiceTest {
    @Test
    fun requestedConnectionKeepsForegroundPriorityDuringItsStartupGraceWindow() {
        assertTrue(
            shouldKeepProjectionSessionService(
                phase = ProjectionPhase.IDLE,
                observedProjectionOwnership = false,
                startupDeadlineReached = false,
            ),
        )
        assertFalse(
            shouldKeepProjectionSessionService(
                phase = ProjectionPhase.IDLE,
                observedProjectionOwnership = false,
                startupDeadlineReached = true,
            ),
        )
    }

    @Test
    fun runningStoppingAndRecoveryOwnershipAlwaysKeepTheService() {
        listOf(
            ProjectionPhase.RUNNING,
            ProjectionPhase.STOPPING,
            ProjectionPhase.RECOVERING,
        ).forEach { phase ->
            assertTrue(
                shouldKeepProjectionSessionService(
                    phase = phase,
                    observedProjectionOwnership = true,
                    startupDeadlineReached = true,
                ),
            )
        }
    }

    @Test
    fun terminalIdleStopsImmediatelyAfterProjectionOwnershipWasObserved() {
        assertFalse(
            shouldKeepProjectionSessionService(
                phase = ProjectionPhase.IDLE,
                observedProjectionOwnership = true,
                startupDeadlineReached = false,
            ),
        )
    }
}
