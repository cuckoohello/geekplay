package com.geekplay

import android.os.Handler
import android.os.Looper
import android.view.Surface
import com.geekplay.application.ProjectionApplication
import com.geekplay.application.StopProjectionResult
import com.geekplay.media.host.HostProtocolPresentationCatalog
import com.geekplay.media.host.HostProtocolPresentationMountController
import com.geekplay.projection.ProtocolId
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.protocol.carlife.CarLifeConnectionException
import com.geekplay.protocol.carlife.CarLifeCloseResult
import com.geekplay.protocol.carlife.CarLifeFailure
import com.geekplay.protocol.carlife.CarLifeFailureKind
import com.geekplay.protocol.carlife.CarLifeLaunchRequest
import com.geekplay.protocol.carlife.CarLifePresentation
import com.geekplay.protocol.carlife.CarLifeSession
import com.geekplay.protocol.carlife.CarLifeSessionObserver
import com.geekplay.protocol.carlife.CarLifeStatus
import com.geekplay.protocol.carlife.CarLifeWirelessEndpointProvider
import com.geekplay.protocol.carplay.CarPlayLaunchRequest
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.input.VehicleInput
import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeSessionControllerTest {
    private val sessions = ArrayDeque<FakeCarLifeSession>()
    private val application = ProjectionApplication(
        runtimeCatalog = testProjectionRuntimeCatalog(
            createCarPlaySession = { _: CarPlayLaunchRequest ->
                error("CarPlay is not used by this test")
            },
            createCarLifeSession = {
                sessions.removeFirst()
            },
        ),
        stopCompletionExecutor = Executor(Runnable::run),
    )
    private val presentations = HostProtocolPresentationMountController(
        HostProtocolPresentationCatalog(listOf(ProtocolId("carlife"))),
    )
    private val events = RecordingObserver()
    private val controller = CarLifeSessionController(
        application = application,
        presentations = presentations,
        mainHandler = Handler(Looper.getMainLooper()),
        worker = Executor(Runnable::run),
        observer = events,
        warningTimeoutMillis = 4_000L,
    )

    @Test
    fun metricsReachOnlyTheCurrentlyAttachedPresentation() {
        val session = FakeCarLifeSession(DisplaySize(1280, 720))
        sessions += session
        controller.start(wirelessRequest(session.displaySize))
        val monitor = com.geekplay.media.MediaMetricsMonitor()
        controller.setMediaMetricsMonitor(monitor)
        assertEquals(listOf(monitor), session.metricUpdates)
        controller.stop()
        controller.setMediaMetricsMonitor(com.geekplay.media.MediaMetricsMonitor())
        assertEquals(listOf(monitor), session.metricUpdates)
        shadowOf(Looper.getMainLooper()).idle()
        controller.close()
    }

    @Test
    fun startOwnsOneCarLifePresentationAndPublishesTypedState() {
        val session = FakeCarLifeSession(DisplaySize(1_280, 720))
        sessions += session

        assertEquals(
            CarLifeSessionStartOutcome.Attached,
            controller.start(wirelessRequest(session.displaySize)),
        )
        session.observer.onStatus(CarLifeStatus.Running)
        session.observer.onScreenStreamChanged(true)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(controller.hasConnection)
        assertEquals(CarLifeConnectionMethods.HOTSPOT, controller.activeMethod)
        assertEquals(session.displaySize, controller.displaySize)
        assertEquals(listOf(session.displaySize), events.attachedSizes)
        assertEquals(listOf(CarLifeStatus.Running), events.statuses)
        assertEquals(listOf(true), events.screenStates)
        assertEquals(1, session.startCalls)
        assertEquals(1, session.attachCalls)
        assertEquals("carlife", presentations.current?.protocolId?.value)
    }

    @Test
    fun concurrentStopRequestsShareTheSameStopTransaction() {
        val session = FakeCarLifeSession(DisplaySize(1_280, 720))
        sessions += session
        controller.start(wirelessRequest(session.displaySize))
        val results = mutableListOf<StopProjectionResult>()

        controller.stop(results::add)
        controller.stop(results::add)

        assertTrue(controller.hasConnection)
        assertTrue(controller.stopInProgress)
        assertNotNull(presentations.current)
        assertEquals(1, session.closeCalls)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(controller.hasConnection)
        assertNull(presentations.current)
        assertFalse(controller.stopInProgress)
        assertEquals(2, results.size)
        assertTrue(results.all { it is StopProjectionResult.Stopped })
    }

    @Test
    fun timedOutRestartStillReportsTheFinalRestoreFailureAfterTheTimeout() {
        val failure = CarLifeConnectionException(CarLifeFailureKind.NETWORK_RELEASE_FAILED, "Wi-Fi stayed off")
        val session = FakeCarLifeSession(DisplaySize(1_280, 720)).apply {
            closeResults += CarLifeCloseResult(completed = false, exceededWarningTimeout = true)
            closeResults += CarLifeCloseResult(completed = true, exceededWarningTimeout = false, networkRestoreFailure = failure)
        }
        sessions += session
        controller.start(wirelessRequest(session.displaySize))

        controller.stop { result ->
            assertEquals(StopProjectionResult.Incomplete(true), result)
            assertTrue(events.failures.isEmpty())
        }
        // The inline completion executor delivers the late result before stop() returns.
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(controller.hasConnection)
        assertEquals(listOf(CarLifeFailure(CarLifeFailureKind.NETWORK_RELEASE_FAILED, "Wi-Fi stayed off")), events.failures)
    }

    @Test
    fun detachingTheSessionClearsControllerOwnedScreenState() {
        val session = FakeCarLifeSession(DisplaySize(1_280, 720))
        sessions += session
        controller.start(wirelessRequest(session.displaySize))
        session.observer.onScreenStreamChanged(true)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(controller.isScreenStreamActive)

        controller.stop()

        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(controller.isScreenStreamActive)
        assertEquals(listOf(true, false), events.screenStates)
    }

    @Test
    fun callbacksFromDetachedObserverCannotMutateReplacementSession() {
        val first = FakeCarLifeSession(DisplaySize(1_280, 720))
        sessions += first
        controller.start(wirelessRequest(first.displaySize))
        controller.stop()
        shadowOf(Looper.getMainLooper()).idle()

        val second = FakeCarLifeSession(DisplaySize(1_920, 1_080))
        sessions += second
        controller.start(wirelessRequest(second.displaySize))
        first.observer.onScreenStreamChanged(true)
        first.observer.onTransportError(
            CarLifeFailure(CarLifeFailureKind.DEVICE_DETACHED, "stale"),
        )
        second.observer.onScreenStreamChanged(false)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(second.displaySize, controller.displaySize)
        assertEquals(listOf(false), events.screenStates)
        assertTrue(events.failures.isEmpty())
    }

    @Test
    fun hostUiRequestFromTheAttachedSessionReachesTheControllerObserver() {
        val session = FakeCarLifeSession(DisplaySize(1_280, 720))
        sessions += session
        controller.start(wirelessRequest(session.displaySize))

        session.observer.onHostUiRequested()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, events.hostUiRequests)
    }

    private fun wirelessRequest(size: DisplaySize): CarLifeLaunchRequest =
        CarLifeLaunchRequest(
            connectionMethod = CarLifeConnectionMethods.HOTSPOT,
            displaySize = size,
            wirelessEndpointProvider = NoOpEndpoint,
        )

    private class RecordingObserver : CarLifeSessionControllerObserver {
        val attachedSizes = mutableListOf<DisplaySize>()
        val statuses = mutableListOf<CarLifeStatus>()
        val screenStates = mutableListOf<Boolean>()
        val failures = mutableListOf<CarLifeFailure>()
        var hostUiRequests = 0

        override fun onSessionAttached(displaySize: DisplaySize) {
            attachedSizes += displaySize
        }

        override fun onStatus(status: CarLifeStatus) {
            statuses += status
        }

        override fun onScreenStreamChanged(active: Boolean) {
            screenStates += active
        }

        override fun onTransportError(error: CarLifeFailure) {
            failures += error
        }

        override fun onHostUiRequested() {
            hostUiRequests += 1
        }
    }

    private class FakeCarLifeSession(
        override val displaySize: DisplaySize,
    ) : CarLifeSession {
        override val connectionMethod = CarLifeConnectionMethods.HOTSPOT
        var startCalls = 0
        var attachCalls = 0
        var closeCalls = 0
        val closeResults = ArrayDeque<CarLifeCloseResult>()
        lateinit var observer: CarLifeSessionObserver
        val metricUpdates = mutableListOf<com.geekplay.media.MediaMetricsMonitor?>()

        override fun start() {
            startCalls += 1
        }

        override fun updateAppearance(
            appearance: com.geekplay.configuration.HostAppearance,
        ) = Unit

        override fun attachPresentation(observer: CarLifeSessionObserver): CarLifePresentation {
            attachCalls += 1
            this.observer = observer
            return object : CarLifePresentation {
                override fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) { metricUpdates += monitor }
                override fun replaceSurface(surface: Surface?) = Unit
                override fun detachSurface(surface: Surface) = Unit
                override fun sendTouch(
                    action: Int,
                    viewX: Float,
                    viewY: Float,
                    viewWidth: Int,
                    viewHeight: Int,
                ): Boolean = true

                override fun close() = Unit
            }
        }

        override fun submit(input: VehicleInput): Boolean = true

        override fun closeAndAwait(warningTimeoutMillis: Long): CarLifeCloseResult {
            closeCalls += 1
            return closeResults.pollFirst() ?: CarLifeCloseResult(
                completed = true,
                exceededWarningTimeout = false,
            )
        }
    }

    private data object NoOpEndpoint : CarLifeWirelessEndpointProvider {
        override fun awaitPhoneAddress(onStatus: (CarLifeStatus) -> Unit): String =
            "192.0.2.1"

        override fun close() = Unit
    }
}
