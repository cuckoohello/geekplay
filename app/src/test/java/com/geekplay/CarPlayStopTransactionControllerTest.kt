package com.geekplay

import com.geekplay.application.StopProjectionResult
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class CarPlayStopTransactionControllerTest {
    private var stopCallback: ((CarPlaySessionStopOutcome) -> Unit)? = null
    private var canStart = true
    private val starts = mutableListOf<CarPlayStopOperation>()
    private val completions = mutableListOf<CarPlayStopCompletion>()
    private val controller = CarPlayStopTransactionController(
        canStart = { canStart },
        stopSession = { callback -> stopCallback = callback },
        onStarting = starts::add,
        onCompleted = completions::add,
    )

    @Test
    fun onePendingTransactionRetainsItsExactOperation() {
        val target = target()
        val operation = CarPlayStopOperation.SwitchProtocol(target)

        assertTrue(controller.switchProtocol(target))
        assertFalse(controller.disconnect())
        assertFalse(controller.exitApplication())
        assertTrue(controller.inProgress)

        val outcome = outcome(StopProjectionResult.Stopped(false), clean = true)
        requireNotNull(stopCallback)(outcome)

        assertFalse(controller.inProgress)
        assertEquals(listOf(operation), starts)
        assertEquals(
            listOf(
                CarPlayStopCompletion(
                    operation = operation,
                    outcome = outcome,
                ),
            ),
            completions,
        )
    }

    @Test
    fun failedStopCompletesTheOwnerAndAllowsAnotherTransaction() {
        assertTrue(controller.disconnect())
        val outcome = outcome(StopProjectionResult.Incomplete(true), clean = false)

        requireNotNull(stopCallback)(outcome)

        assertFalse(controller.inProgress)
        assertEquals(
            CarPlayStopOperation.Disconnect,
            completions.single().operation,
        )
        assertEquals(outcome, completions.single().outcome)
        assertTrue(controller.exitApplication())
    }

    @Test
    fun exitRetainsItsDistinctOperation() {
        assertTrue(controller.exitApplication())
        val outcome = outcome(StopProjectionResult.NoSession, clean = true)

        requireNotNull(stopCallback)(outcome)

        assertEquals(
            listOf(CarPlayStopOperation.ExitApplication),
            starts,
        )
        assertEquals(
            CarPlayStopOperation.ExitApplication,
            completions.single().operation,
        )
    }

    @Test
    fun transactionCannotAttachToAStopOwnedElsewhere() {
        canStart = false

        assertFalse(controller.disconnect())

        assertFalse(controller.inProgress)
        assertEquals(null, stopCallback)
        assertTrue(starts.isEmpty())
        assertTrue(completions.isEmpty())
    }

    @Test
    fun closeInvalidatesThePendingStopCallback() {
        assertTrue(controller.exitApplication())

        controller.close()
        requireNotNull(stopCallback)(
            outcome(StopProjectionResult.NoSession, clean = true),
        )

        assertFalse(controller.inProgress)
        assertTrue(completions.isEmpty())
        assertFalse(controller.disconnect())
    }

    @Test
    fun closeRacingWorkerCompletionNeverPublishesAfterCloseReturns() {
        repeat(500) {
            var callback: ((CarPlaySessionStopOutcome) -> Unit)? = null
            val start = CountDownLatch(1)
            val closeReturned = AtomicBoolean(false)
            val latePublications = AtomicInteger(0)
            val racingController = CarPlayStopTransactionController(
                canStart = { true },
                stopSession = { callback = it },
                onStarting = {},
                onCompleted = {
                    Thread.yield()
                    if (closeReturned.get()) latePublications.incrementAndGet()
                },
            )
            assertTrue(racingController.disconnect())
            val completionWorker = thread {
                start.await()
                requireNotNull(callback)(
                    outcome(StopProjectionResult.NoSession, clean = true),
                )
            }
            val closeWorker = thread {
                start.await()
                racingController.close()
                closeReturned.set(true)
            }
            start.countDown()
            completionWorker.join()
            closeWorker.join()
            assertEquals(0, latePublications.get())
        }
    }

    private fun target() =
        ProjectionLaunchTarget(
            methodKey = CarLifeConnectionMethods.WIFI_DIRECT,
            trigger = ProjectionLaunchTrigger.USER_START,
        )

    private fun outcome(
        result: StopProjectionResult,
        clean: Boolean,
    ) = CarPlaySessionStopOutcome(result = result, clean = clean)
}
