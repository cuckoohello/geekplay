package com.geekplay

import com.geekplay.application.StopProjectionResult
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class CarLifeStopTransactionControllerTest {
    private var stopCallback: ((StopProjectionResult) -> Unit)? = null
    private var canStart = true
    private val starts = mutableListOf<CarLifeStopOperation>()
    private val completions = mutableListOf<CarLifeStopCompletion>()
    private val controller = CarLifeStopTransactionController(
        canStart = { canStart },
        stopSession = { callback -> stopCallback = callback },
        onStarting = starts::add,
        onCompleted = completions::add,
    )

    @Test
    fun onePendingTransactionRetainsItsExactOperation() {
        val target = target()
        val restart = CarLifeStopOperation.RestartSession(
            clearVideoGeometry = true,
        )

        assertTrue(controller.restartSession(clearVideoGeometry = true))
        assertFalse(controller.switchProtocol(target))
        assertFalse(controller.disconnect())
        assertFalse(controller.usbDetached())
        assertFalse(controller.exitApplication())
        assertTrue(controller.inProgress)
        assertFalse(controller.switchingProtocol)

        requireNotNull(stopCallback)(StopProjectionResult.Stopped(false))

        assertFalse(controller.inProgress)
        assertEquals(listOf(restart), starts)
        assertEquals(
            listOf(
                CarLifeStopCompletion(
                    operation = restart,
                    result = StopProjectionResult.Stopped(false),
                ),
            ),
            completions,
        )
        assertTrue(completions.single().clean)
    }

    @Test
    fun switchRetainsDestinationAndReportsItsTransactionKind() {
        val target = target()

        assertTrue(controller.switchProtocol(target))
        assertTrue(controller.switchingProtocol)

        requireNotNull(stopCallback)(StopProjectionResult.NoSession)

        assertFalse(controller.switchingProtocol)
        assertEquals(
            CarLifeStopOperation.SwitchProtocol(target),
            completions.single().operation,
        )
        assertTrue(completions.single().clean)
    }

    @Test
    fun failedStopCompletesTheOwnerAndAllowsAnotherTransaction() {
        assertTrue(controller.disconnect())

        requireNotNull(stopCallback)(StopProjectionResult.Incomplete(true))

        assertFalse(controller.inProgress)
        assertFalse(completions.single().clean)
        assertEquals(
            CarLifeStopOperation.Disconnect,
            completions.single().operation,
        )
        assertTrue(controller.usbDetached())
    }

    @Test
    fun restartDoesNotHaveACleanStopWhenNetworkRestorationFailed() {
        val failure = IllegalStateException("Wi-Fi did not restore")
        assertTrue(controller.restartSession(clearVideoGeometry = false))

        requireNotNull(stopCallback)(StopProjectionResult.Stopped(false, cleanupFailure = failure))

        assertFalse(controller.inProgress)
        assertFalse(completions.single().clean)
        assertSame(failure, completions.single().cleanupFailure)
    }

    @Test
    fun transactionCannotAttachToAStopOwnedElsewhere() {
        canStart = false

        assertFalse(controller.exitApplication())

        assertFalse(controller.inProgress)
        assertEquals(null, stopCallback)
        assertTrue(starts.isEmpty())
        assertTrue(completions.isEmpty())
    }

    @Test
    fun closeInvalidatesThePendingStopCallback() {
        assertTrue(controller.exitApplication())

        controller.close()
        requireNotNull(stopCallback)(StopProjectionResult.NoSession)

        assertFalse(controller.inProgress)
        assertTrue(completions.isEmpty())
        assertFalse(controller.disconnect())
    }

    @Test
    fun closeRacingWorkerCompletionNeverPublishesAfterCloseReturns() {
        repeat(500) {
            var callback: ((StopProjectionResult) -> Unit)? = null
            val start = CountDownLatch(1)
            val closeReturned = AtomicBoolean(false)
            val latePublications = AtomicInteger(0)
            val racingController = CarLifeStopTransactionController(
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
                requireNotNull(callback)(StopProjectionResult.NoSession)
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
            methodKey = CarPlayConnectionMethods.WIRELESS,
            trigger = ProjectionLaunchTrigger.USER_START,
        )
}
