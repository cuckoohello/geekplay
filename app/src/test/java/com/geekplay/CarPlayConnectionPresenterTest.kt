package com.geekplay

import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.RequiredUserAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayConnectionPresenterTest {
    @Test
    fun oneUpdateAtomicallyReplacesAllPresentationFacts() {
        var changes = 0
        val presenter = CarPlayConnectionPresenter { changes += 1 }
        val problem = ProjectionProblem(
            protocolId = ProtocolId("carplay"),
            category = ProjectionProblemCategory.NETWORK,
            diagnosticCode = "network.unavailable",
            requiredAction = RequiredUserAction.ENABLE_WIFI,
            retryable = true,
        )

        presenter.update(
            stage = "Failed",
            requiresAttention = true,
            retryAvailable = true,
            problem = problem,
        )

        assertEquals("Failed", presenter.state.stage)
        assertTrue(presenter.state.requiresAttention)
        assertTrue(presenter.state.retryAvailable)
        assertEquals(problem, presenter.state.problem)
        assertEquals(1, changes)

        presenter.update("Retrying")

        assertEquals("Retrying", presenter.state.stage)
        assertFalse(presenter.state.requiresAttention)
        assertFalse(presenter.state.retryAvailable)
        assertNull(presenter.state.problem)
        assertEquals(2, changes)
    }
}
