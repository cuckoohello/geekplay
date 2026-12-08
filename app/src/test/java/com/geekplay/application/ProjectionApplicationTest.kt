package com.geekplay.application

import com.geekplay.protocol.carplay.AttachCarPlayResult
import com.geekplay.protocol.carplay.CarPlayConnection
import com.geekplay.protocol.carplay.ReconcileCarPlayResult
import com.geekplay.protocol.carplay.StartCarPlayResult
import com.geekplay.protocol.carplay.attachCarPlay
import com.geekplay.protocol.carplay.reconcileCarPlay
import com.geekplay.protocol.carplay.startCarPlaySession
import com.geekplay.protocol.carplay.stop
import com.geekplay.protocol.carlife.AttachCarLifeResult
import com.geekplay.protocol.carlife.CarLifeConnection
import com.geekplay.protocol.carlife.StartCarLifeResult
import com.geekplay.protocol.carlife.attachCarLife
import com.geekplay.protocol.carlife.startCarLifeSession
import com.geekplay.protocol.carlife.stopCarLife

import com.geekplay.projection.ConnectionMethodKey

import android.view.Surface
import com.geekplay.airplay.AirPlayContact
import com.geekplay.airplay.AirPlayIcon
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.orchestration.CarPlayStatus
import com.geekplay.protocol.carlife.CarLifeCloseResult
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.protocol.carlife.CarLifeLaunchRequest
import com.geekplay.protocol.carlife.CarLifePresentation
import com.geekplay.protocol.carlife.CarLifeSession
import com.geekplay.protocol.carlife.CarLifeSessionObserver
import com.geekplay.protocol.carlife.CarLifeStatus
import com.geekplay.protocol.carplay.CarPlayCloseResult
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carplay.CarPlayDisplayFacts
import com.geekplay.protocol.carplay.CarPlayLaunchRequest
import com.geekplay.protocol.carplay.CarPlayPlatformCapabilities
import com.geekplay.protocol.carplay.CarPlayPresentation
import com.geekplay.protocol.carplay.CarPlaySession
import com.geekplay.protocol.carplay.CarPlaySessionObserver
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputRouter
import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectionApplicationTest {
    @Test
    fun vehicleInputBindsOnlyWhileTheCarPlaySessionIsActive() {
        val router = VehicleInputRouter(executor = Executor(Runnable::run))
        val application = testApplication(vehicleInputRouter = router)
        val session = FakeSession()
        val connection =
            (application.start(session) as StartCarPlayResult.Started).connection

        assertFalse(application.submit(VehicleInput.MediaNext))
        session.observer.onSessionActive()
        assertTrue(application.submit(VehicleInput.MediaNext))
        assertEquals(listOf(VehicleInput.MediaNext), session.vehicleInputs)
        session.onClose = {
            assertFalse(application.submit(VehicleInput.MediaPrevious))
        }

        assertTrue(application.stop(connection, 4_000) is StopProjectionResult.Stopped)
        assertFalse(application.submit(VehicleInput.MediaNext))
    }

    @Test
    fun carPlayHostUiRequestReachesTheActivityObserver() {
        val application = testApplication()
        val session = FakeSession()
        var requests = 0
        application.startCarPlaySession(
            object : CarPlaySessionObserver {
                override fun onHostUiRequested() {
                    requests += 1
                }
            },
        ) { session }

        session.observer.onHostUiRequested()

        assertEquals(1, requests)
    }

    @Test
    fun staleCarPlayObserverCannotCaptureReplacementInputGeneration() {
        val router = VehicleInputRouter(executor = Executor(Runnable::run))
        val application = testApplication(vehicleInputRouter = router)
        val first = FakeSession()
        val firstConnection =
            (application.start(first) as StartCarPlayResult.Started).connection
        val staleObserver = first.observer
        first.observer.onSessionActive()
        assertTrue(application.stop(firstConnection, 4_000) is StopProjectionResult.Stopped)

        val second = FakeSession()
        application.start(second)
        second.observer.onSessionActive()
        staleObserver.onSessionActive()

        assertTrue(application.submit(VehicleInput.MediaPlayPause))
        assertTrue(first.vehicleInputs.isEmpty())
        assertEquals(listOf(VehicleInput.MediaPlayPause), second.vehicleInputs)
    }

    @Test
    fun carLifeUsesTheSameVehicleInputGenerationOwnership() {
        val router = VehicleInputRouter(executor = Executor(Runnable::run))
        val application = testApplication(vehicleInputRouter = router)
        val session = FakeCarLifeSession()
        val connection =
            (application.start(session) as StartCarLifeResult.Started).connection

        assertFalse(application.submit(VehicleInput.VoiceAssistant))
        session.observer.onSessionActive()
        assertTrue(application.submit(VehicleInput.VoiceAssistant))
        assertEquals(listOf(VehicleInput.VoiceAssistant), session.vehicleInputs)

        assertTrue(
            application.stopCarLife(connection, 4_000) is StopProjectionResult.Stopped,
        )
        assertFalse(application.submit(VehicleInput.VoiceAssistant))
    }

    @Test
    fun startPublishesOwnershipBeforeStartingAndBusyDoesNotConstruct() {
        val application = testApplication()
        val session = FakeSession()
        session.onStart = {
            assertEquals(ProjectionPhase.RUNNING, application.phase)
        }

        val first = application.start(session)
        var secondConstructed = false
        val second = application.startCarPlaySession(observer) {
            secondConstructed = true
            FakeSession()
        }

        assertTrue(first is StartCarPlayResult.Started)
        assertEquals(StartCarPlayResult.Busy, second)
        assertFalse(secondConstructed)
        assertEquals(1, session.startCalls)
    }

    @Test
    fun activityReattachmentDoesNotConstructOrRestartSession() {
        val application = testApplication()
        val session = FakeSession()
        application.start(session)

        val attached = application.attachCarPlay(observer)

        assertTrue(attached is AttachCarPlayResult.Attached)
        assertEquals(2, session.attachCalls)
        assertEquals(1, session.startCalls)
    }

    @Test
    fun carLifeOwnsTheSameLeaseAndBlocksCarPlayUntilTeardownCompletes() {
        val application = testApplication()
        val carLifeSession = FakeCarLifeSession()

        val started = application.start(carLifeSession)
        var carPlayConstructed = false
        val blocked = application.startCarPlaySession(observer) {
            carPlayConstructed = true
            FakeSession()
        }

        assertTrue(started is StartCarLifeResult.Started)
        assertEquals(StartCarPlayResult.Busy, blocked)
        assertFalse(carPlayConstructed)
        assertEquals(CarLifeConnectionMethods.WIFI_DIRECT, application.activeMethod)
        assertEquals(AttachCarPlayResult.NoSession, application.attachCarPlay(observer))
        assertTrue(application.attachCarLife(carLifeObserver) is AttachCarLifeResult.Attached)

        val connection = (started as StartCarLifeResult.Started).connection
        assertTrue(
            application.stopCarLife(connection, 4_000) is StopProjectionResult.Stopped,
        )
        assertEquals(ProjectionPhase.IDLE, application.phase)
    }

    @Test
    fun carPlayOwnershipBlocksCarLifeConstruction() {
        val application = testApplication()
        application.start(FakeSession())
        var carLifeConstructed = false

        val blocked = application.startCarLifeSession(carLifeObserver) {
            carLifeConstructed = true
            FakeCarLifeSession()
        }

        assertEquals(StartCarLifeResult.Busy, blocked)
        assertFalse(carLifeConstructed)
        assertEquals(AttachCarLifeResult.NoSession, application.attachCarLife(carLifeObserver))
    }

    @Test
    fun incompleteCarLifeTeardownBlocksBothProtocolReplacements() {
        val application = testApplication()
        val session = FakeCarLifeSession(
            closeResult = CarLifeCloseResult(
                completed = false,
                exceededWarningTimeout = true,
            ),
        )
        val connection =
            (application.start(session) as StartCarLifeResult.Started).connection

        val stopped = application.stopCarLife(connection, 4_000)
        val carPlayReplacement = application.start(FakeSession())
        val carLifeReplacement = application.start(FakeCarLifeSession())

        assertEquals(StopProjectionResult.Incomplete(true), stopped)
        assertEquals(ProjectionPhase.STOPPING, application.phase)
        assertEquals(StartCarPlayResult.Busy, carPlayReplacement)
        assertEquals(StartCarLifeResult.Busy, carLifeReplacement)
    }

    @Test
    fun incompleteCarLifeTeardownReturnsToIdleAfterTheSameLeaseCompletes() {
        val stopExecutor = ManualExecutor()
        val application = testApplication(stopExecutor)
        val session = FakeCarLifeSession(
            closeResult = CarLifeCloseResult(
                completed = false,
                exceededWarningTimeout = true,
            ),
        )
        val connection =
            (application.start(session) as StartCarLifeResult.Started).connection

        assertEquals(
            StopProjectionResult.Incomplete(true),
            application.stopCarLife(connection, 4_000),
        )
        assertEquals(ProjectionPhase.STOPPING, application.phase)

        session.closeResult = CarLifeCloseResult(
            completed = true,
            exceededWarningTimeout = false,
        )
        stopExecutor.runNext()

        assertEquals(ProjectionPhase.IDLE, application.phase)
        assertTrue(application.start(FakeSession()) is StartCarPlayResult.Started)
    }

    @Test
    fun stopUnpublishesBeforeTeardownAndReturnsToIdleOnlyAfterCompletion() {
        val application = testApplication()
        val session = FakeSession()
        session.onClose = {
            assertEquals(ProjectionPhase.STOPPING, application.phase)
            assertEquals(AttachCarPlayResult.NoSession, application.attachCarPlay(observer))
        }
        val connection = (application.start(session) as StartCarPlayResult.Started).connection

        val stopped = application.stop(connection, warningTimeoutMillis = 4_000)

        assertEquals(StopProjectionResult.Stopped(false), stopped)
        assertEquals(ProjectionPhase.IDLE, application.phase)
    }

    @Test
    fun incompleteTeardownKeepsReplacementBlocked() {
        val application = testApplication()
        val session = FakeSession(
            closeResult = CarPlayCloseResult(
                completed = false,
                exceededWarningTimeout = true,
            ),
        )
        val connection = (application.start(session) as StartCarPlayResult.Started).connection

        val stopped = application.stop(connection, warningTimeoutMillis = 4_000)
        val replacement = application.start(FakeSession())

        assertEquals(StopProjectionResult.Incomplete(true), stopped)
        assertEquals(ProjectionPhase.STOPPING, application.phase)
        assertEquals(StartCarPlayResult.Busy, replacement)
    }

    @Test
    fun incompleteCarPlayTeardownReturnsToIdleAfterTheSameLeaseCompletes() {
        val stopExecutor = ManualExecutor()
        val application = testApplication(stopExecutor)
        val session = FakeSession(
            closeResult = CarPlayCloseResult(
                completed = false,
                exceededWarningTimeout = true,
            ),
        )
        val connection = (application.start(session) as StartCarPlayResult.Started).connection

        assertEquals(
            StopProjectionResult.Incomplete(true),
            application.stop(connection, warningTimeoutMillis = 4_000),
        )
        assertEquals(ProjectionPhase.STOPPING, application.phase)

        session.closeResult = CarPlayCloseResult(
            completed = true,
            exceededWarningTimeout = false,
        )
        stopExecutor.runNext()

        assertEquals(ProjectionPhase.IDLE, application.phase)
        assertTrue(application.start(FakeCarLifeSession()) is StartCarLifeResult.Started)
    }

    @Test
    fun staleConnectionCannotStopNewerSession() {
        val application = testApplication()
        val first = (application.start(FakeSession()) as StartCarPlayResult.Started).connection
        assertTrue(application.stop(first, 4_000) is StopProjectionResult.Stopped)
        val second = (application.start(FakeSession()) as StartCarPlayResult.Started).connection

        val staleStop = application.stop(first, 4_000)

        assertEquals(StopProjectionResult.NotOwner, staleStop)
        assertEquals(ProjectionPhase.RUNNING, application.phase)
        assertTrue(application.stop(second, 4_000) is StopProjectionResult.Stopped)
    }

    @Test
    fun startupFailureClosesPartialSessionAndRestoresIdle() {
        val application = testApplication()
        val session = FakeSession().apply {
            startFailure = IllegalStateException("boom")
        }

        val result = application.start(session)

        assertTrue(result is StartCarPlayResult.Failed)
        assertEquals(1, session.closeCalls)
        assertEquals(ProjectionPhase.IDLE, application.phase)
    }

    @Test
    fun reconcileKeepsSessionOwnershipAndPresentationAttached() {
        val application = testApplication()
        val session = FakeSession()
        val connection = (application.start(session) as StartCarPlayResult.Started).connection
        val request = launchRequest()

        val result = application.reconcileCarPlay(connection, request)

        assertEquals(ReconcileCarPlayResult.Accepted, result)
        assertEquals(listOf(request), session.reconcileRequests)
        assertEquals(ProjectionPhase.RUNNING, application.phase)
        assertEquals(1, session.startCalls)
        assertEquals(1, session.attachCalls)
    }

    @Test
    fun staleConnectionCannotReconcileNewerSession() {
        val application = testApplication()
        val first = (application.start(FakeSession()) as StartCarPlayResult.Started).connection
        assertTrue(application.stop(first, 4_000) is StopProjectionResult.Stopped)
        val secondSession = FakeSession()
        application.start(secondSession)

        val result = application.reconcileCarPlay(first, launchRequest())

        assertEquals(ReconcileCarPlayResult.NotOwner, result)
        assertTrue(secondSession.reconcileRequests.isEmpty())
    }


    private fun testApplication(
        stopCompletionExecutor: Executor = Executor(Runnable::run),
        createCarPlaySession: (CarPlayLaunchRequest) -> CarPlaySession = {
            error("Public CarPlay factory is not used by these tests")
        },
        createCarLifeSession: (CarLifeLaunchRequest) -> CarLifeSession = {
            error("Public CarLife factory is not used by these tests")
        },
        vehicleInputRouter: VehicleInputRouter = VehicleInputRouter(),
    ): ProjectionApplication =
        ProjectionApplication(
            runtimeCatalog = com.geekplay.testProjectionRuntimeCatalog(
                createCarPlaySession,
                createCarLifeSession,
            ),
            stopCompletionExecutor = stopCompletionExecutor,
            vehicleInputRouter = vehicleInputRouter,
        )

    private fun ProjectionApplication.start(session: FakeSession): StartCarPlayResult =
        startCarPlaySession(observer) { session }

    private fun ProjectionApplication.start(
        session: FakeCarLifeSession,
    ): StartCarLifeResult =
        startCarLifeSession(carLifeObserver) { session }

    private object Observer : CarPlaySessionObserver
    private val observer: CarPlaySessionObserver = Observer
    private object CarLifeObserver : CarLifeSessionObserver
    private val carLifeObserver: CarLifeSessionObserver = CarLifeObserver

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

    private fun carLifeLaunchRequest(): CarLifeLaunchRequest =
        CarLifeLaunchRequest(
            connectionMethod = CarLifeConnectionMethods.WIFI_DIRECT,
            displaySize = DisplaySize(1_280, 720),
            microphoneEnabled = false,
            wirelessEndpointProvider = object :
                com.geekplay.protocol.carlife.CarLifeWirelessEndpointProvider {
                override fun awaitPhoneAddress(
                    onStatus: (CarLifeStatus) -> Unit,
                ): String = "192.168.49.2"

                override fun close() = Unit
            },
        )

    private class FakeSession(
        var closeResult: CarPlayCloseResult =
            CarPlayCloseResult(completed = true, exceededWarningTimeout = false),
    ) : CarPlaySession {
        override val connectionMethod = CarPlayConnectionMethods.WIRELESS
        override val displaySize = DisplaySize(1_280, 720)
        override var hasActiveAirPlayAttachment = false
        var startCalls = 0
        var attachCalls = 0
        var closeCalls = 0
        val reconcileRequests = mutableListOf<CarPlayLaunchRequest>()
        var startFailure: Throwable? = null
        var onStart: () -> Unit = {}
        var onClose: () -> Unit = {}
        val vehicleInputs = mutableListOf<VehicleInput>()
        lateinit var observer: CarPlaySessionObserver

        override fun start() {
            startCalls++
            onStart()
            startFailure?.let { throw it }
        }

        override fun attachPresentation(observer: CarPlaySessionObserver): CarPlayPresentation {
            attachCalls++
            this.observer = observer
            return FakePresentation()
        }

        override fun reconcile(request: CarPlayLaunchRequest) {
            reconcileRequests += request
        }
        override fun reconcileDisplay(display: com.geekplay.protocol.carplay.CarPlayDisplayFacts) = false

        override fun submit(input: VehicleInput): Boolean {
            vehicleInputs += input
            return true
        }

        override fun closeAndAwait(warningTimeoutMillis: Long): CarPlayCloseResult {
            closeCalls++
            onClose()
            return closeResult
        }
    }

    private class FakePresentation : CarPlayPresentation {
        override fun replaceSurface(surface: Surface?) = Unit
        override fun detachSurface(surface: Surface) = Unit
        override fun sendTouch(contacts: List<AirPlayContact>): Boolean = true
        override fun setNightMode(night: Boolean) = Unit
        override fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) = Unit
        override fun close() = Unit
    }

    private class FakeCarLifeSession(
        var closeResult: CarLifeCloseResult =
            CarLifeCloseResult(completed = true, exceededWarningTimeout = false),
    ) : CarLifeSession {
        override val connectionMethod = CarLifeConnectionMethods.WIFI_DIRECT
        override val displaySize = DisplaySize(1_280, 720)
        var startCalls = 0
        var attachCalls = 0
        var closeCalls = 0
        val vehicleInputs = mutableListOf<VehicleInput>()
        lateinit var observer: CarLifeSessionObserver

        override fun start() {
            startCalls++
        }

        override fun updateAppearance(
            appearance: com.geekplay.configuration.HostAppearance,
        ) = Unit

        override fun attachPresentation(observer: CarLifeSessionObserver): CarLifePresentation {
            attachCalls++
            this.observer = observer
            return FakeCarLifePresentation()
        }

        override fun submit(input: VehicleInput): Boolean {
            vehicleInputs += input
            return true
        }

        override fun closeAndAwait(warningTimeoutMillis: Long): CarLifeCloseResult {
            closeCalls++
            return closeResult
        }
    }

    private class FakeCarLifePresentation : CarLifePresentation {
        override fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) = Unit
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


    private class ManualExecutor : Executor {
        private val commands = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            commands += command
        }

        fun runNext() {
            commands.removeFirst().run()
        }
    }
}
