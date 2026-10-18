package com.geekplay

import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.protocol.carlife.CarLifeConnectionException
import com.geekplay.protocol.carlife.CarLifeFailure
import com.geekplay.protocol.carlife.CarLifeFailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeFailurePresenterTest {
    private val context = RuntimeEnvironment.getApplication().applicationContext
    private val presenter = CarLifeFailurePresenter(context)

    @Test
    fun connectionExceptionRetainsTypedFailureAndNormalizesDiagnosticDetail() {
        val result = presenter.present(
            CarLifeConnectionException(
                failureKind = CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT,
                message = " phone\n  discovery   timed out ",
            ),
        )

        assertEquals(CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT, result.failure.kind)
        assertEquals("CarLife failure CL-113: phone discovery timed out", result.logMessage)
        assertEquals(ProjectionProblemCategory.NETWORK, result.problem.category)
        assertFalse(result.clearUsbTransitionTimeout)
    }

    @Test
    fun aoaTimeoutRequestsOnlyItsOwnedUsbCleanup() {
        val result = presenter.present(
            CarLifeFailure(
                kind = CarLifeFailureKind.AOA_SWITCH_TIMEOUT,
                detail = "timeout",
            ),
        )

        assertTrue(result.clearUsbTransitionTimeout)
        assertTrue(result.stage.contains("CL-103"))
    }

    @Test
    fun unknownThrowableBecomesTypedInternalFailure() {
        val result = presenter.present(IllegalStateException())

        assertEquals(CarLifeFailureKind.INTERNAL, result.failure.kind)
        assertTrue(result.logMessage.contains("CL-900"))
        assertTrue(
            result.logMessage.contains(
                context.getString(R.string.carlife_failure_unknown),
            ),
        )
    }
}
