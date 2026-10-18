package com.geekplay

import android.os.Handler
import android.os.Looper
import android.view.Surface
import com.geekplay.airplay.AirPlayContact
import com.geekplay.airplay.AirPlayIcon
import com.geekplay.application.ProjectionApplication
import com.geekplay.application.StopProjectionResult
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.media.host.HostProtocolPresentationCatalog
import com.geekplay.media.host.HostProtocolPresentationMountController
import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.protocol.carlife.CarLifeLaunchRequest
import com.geekplay.protocol.carplay.CarPlayCloseResult
import com.geekplay.protocol.carplay.CarPlayDisplayFacts
import com.geekplay.protocol.carplay.CarPlayLaunchRequest
import com.geekplay.protocol.carplay.CarPlayPlatformCapabilities
import com.geekplay.protocol.carplay.CarPlayPresentation
import com.geekplay.protocol.carplay.CarPlayRotationLayout
import com.geekplay.protocol.carplay.CarPlaySession
import com.geekplay.protocol.carplay.CarPlaySessionObserver
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.projection.ProtocolId
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.input.VehicleInput
import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPlaySessionControllerTest {
    private val sessions = ArrayDeque<FakeCarPlaySession>()
    private val application = ProjectionApplication(
        runtimeCatalog = testProjectionRuntimeCatalog(
            createCarPlaySession = {
                sessions.removeFirst()
            },
            createCarLifeSession = { _: CarLifeLaunchRequest ->
                error("CarLife is not used by this test")
            },
        ),
        stopCompletionExecutor = Executor(Runnable::run),
    )
    private val presentations = HostProtocolPresentationMountController(
        HostProtocolPresentationCatalog(listOf(ProtocolId("carplay"))),
    )
    private val worker = QueuedExecutor()
    private val events = RecordingObserver()
    private val controller = CarPlaySessionController(
        application = application,
        presentations = presentations,
        mainHandler = Handler(Looper.getMainLooper()),
        worker = worker,
        observer = events,
        warningTimeoutMillis = 4_000L,
    )

    @Test
    fun startMountsOnePresentationAndAggregatesScreenStreams() {
        val session = FakeCarPlaySession()
        sessions += session

        val outcome = controller.start(launchRequest())
        session.observer.onScreenStreamChanged(100, true)
        session.observer.onScreenStreamChanged(101, true)
        session.observer.onScreenStreamChanged(100, false)
        session.observer.onScreenStreamChanged(101, false)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(outcome is CarPlaySessionStartOutcome.Attached)
        assertTrue(controller.hasConnection)
        assertEquals(DisplaySize(1_280, 720), controller.displaySize)
        assertEquals("carplay", presentations.current?.protocolId?.value)
        assertEquals(listOf(true, true, true, false), events.screenStates)
        assertEquals(1, session.startCalls)
        assertEquals(1, session.attachCalls)
    }

    @Test
    fun concurrentStopRequestsShareOneOffMainStopTransaction() {
        val session = FakeCarPlaySession()
        sessions += session
        controller.start(launchRequest())
        val outcomes = mutableListOf<CarPlaySessionStopOutcome>()

        controller.stop(outcomes::add)
        controller.stop(outcomes::add)

        assertFalse(controller.hasConnection)
        assertNull(presentations.current)
        assertEquals(1, worker.pendingCount)
        assertEquals(0, session.closeCalls)

        worker.runNext()

        assertEquals(1, session.closeCalls)
        assertEquals(2, outcomes.size)
        assertTrue(outcomes.all { it.clean })
        assertTrue(outcomes.all { it.result is StopProjectionResult.Stopped })
    }

    @Test
    fun closeInvalidatesPendingOffMainStopCallbacks() {
        val session = FakeCarPlaySession()
        sessions += session
        controller.start(launchRequest())
        val outcomes = mutableListOf<CarPlaySessionStopOutcome>()

        controller.stop(outcomes::add)
        controller.close()
        worker.runNext()

        assertTrue(outcomes.isEmpty())
        assertFalse(controller.hasConnection)
        assertNull(presentations.current)
    }

    @Test
    fun detachingTheSessionClearsControllerOwnedScreenState() {
        val session = FakeCarPlaySession()
        sessions += session
        controller.start(launchRequest())
        session.observer.onScreenStreamChanged(100, true)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(controller.screenStreamActive)

        controller.stop {}

        assertFalse(controller.screenStreamActive)
        assertEquals(listOf(true, false), events.screenStates)
    }

    @Test
    fun callbacksFromDetachedObserverCannotMutateReplacementSession() {
        val first = FakeCarPlaySession()
        sessions += first
        controller.start(launchRequest())
        controller.stop {}
        worker.runNext()

        val second = FakeCarPlaySession()
        sessions += second
        controller.start(launchRequest())
        first.observer.onScreenStreamChanged(100, true)
        first.observer.onTransportError(
            CarPlayFailure(
                stage = CarPlayFailureStage.AIRPLAY_TRANSPORT,
                kind = CarPlayFailureKind.TRANSPORT_CONNECT,
                detail = "stale",
            ),
        )
        second.observer.onScreenStreamChanged(100, false)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf(false), events.screenStates)
        assertTrue(events.failures.isEmpty())
    }

    private fun launchRequest(): CarPlayLaunchRequest =
        CarPlayLaunchRequest(
            productIdentity =
                com.geekplay.configuration.ProductIdentity("Test Product", "test-product"),
            settings = CarPlaySettings(),
            capabilities = CarPlayPlatformCapabilities(
                apiLevel = 21,
                microphoneAvailable = false,
                advancedAudioChannelMappingSupported = false,
            ),
            display = CarPlayDisplayFacts(
                displaySize = DisplaySize(1_280, 720),
                maximumWidthPixels = 1_280,
                maximumHeightPixels = 720,
                safeArea = null,
                icon = AirPlayIcon(1, 1, byteArrayOf(1)),
            ),
        )

    private class RecordingObserver : CarPlaySessionControllerObserver {
        val screenStates = mutableListOf<Boolean>()
        val failures = mutableListOf<CarPlayFailure>()

        override fun onScreenStreamChanged(active: Boolean) {
            screenStates += active
        }

        override fun onTransportError(failure: CarPlayFailure) {
            failures += failure
        }
    }

    private class QueuedExecutor : Executor {
        private val tasks = ArrayDeque<Runnable>()

        val pendingCount: Int
            get() = tasks.size

        override fun execute(command: Runnable) {
            tasks += command
        }

        fun runNext() {
            tasks.removeFirst().run()
        }
    }

    private class FakeCarPlaySession : CarPlaySession {
        override val connectionMethod = CarPlayConnectionMethods.WIRELESS
        override val displaySize = DisplaySize(1_280, 720)
        override val rotationLayout: CarPlayRotationLayout? = null
        override val hasActiveAirPlayAttachment = false
        var startCalls = 0
        var attachCalls = 0
        var closeCalls = 0
        lateinit var observer: CarPlaySessionObserver

        override fun start() {
            startCalls += 1
        }

        override fun attachPresentation(observer: CarPlaySessionObserver): CarPlayPresentation {
            attachCalls += 1
            this.observer = observer
            return object : CarPlayPresentation {
                override fun replaceSurface(surface: Surface?) = Unit
                override fun detachSurface(surface: Surface) = Unit
                override fun sendTouch(contacts: List<AirPlayContact>): Boolean = true
                override fun setNightMode(night: Boolean) = Unit
                override fun updateDisplay(size: DisplaySize): Boolean = true
                override fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) = Unit
                override fun close() = Unit
            }
        }

        override fun reconcile(request: CarPlayLaunchRequest) = Unit
        override fun submit(input: VehicleInput): Boolean = true

        override fun closeAndAwait(warningTimeoutMillis: Long): CarPlayCloseResult {
            closeCalls += 1
            return CarPlayCloseResult(
                completed = true,
                exceededWarningTimeout = false,
            )
        }
    }
}
