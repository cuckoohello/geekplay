package com.geekplay.protocol.carplay

import android.view.Surface
import com.geekplay.airplay.AirPlayContact
import com.geekplay.airplay.AirPlayIcon
import com.geekplay.airplay.AirPlaySession
import com.geekplay.airplay.AirPlaySessionListener
import com.geekplay.media.VideoCodec
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.media.VideoDecoderFailure
import com.geekplay.platform.android.audio.NavigationAudioAdapter
import com.geekplay.platform.android.audio.NavigationAudioFocusGain
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.orchestration.CarPlayStatus
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.input.VehicleInput
import java.io.Closeable
import java.util.ArrayDeque
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe

class CarPlaySessionTest {
    @Test
    fun onlyAnEstablishedWirelessSessionIsRememberedAndPresentationReplaysDoNotEnrollAgain() {
        val runtime = FakeRuntime()
        val address = "AA:BB:CC:DD:EE:01"
        val remembered = mutableListOf<Pair<String, String?>>()
        val request = testRequest().copy(connectionMethod = CarPlayConnectionMethods.WIRELESS,
            preferredWirelessDeviceAddress = address)
        val session = DefaultCarPlaySession(initialRequest = request, createRuntime = { runtime },
            recoveryScheduler = FakeRecoveryScheduler(), onWirelessSessionEstablished = { a, n -> remembered += a to n })
        try {
            session.start()
            assertTrue(remembered.isEmpty())
            val peer = uninitializedAirPlaySession()
            runtime.uiListener.onDeviceInfo(peer, com.geekplay.airplay.AirPlayDeviceInfo("My iPhone", "id", "mac", "iPhone"))
            runtime.uiListener.onSessionActive(peer)
            assertEquals(listOf(address to "My iPhone"), remembered)
            session.attachPresentation(object : CarPlaySessionObserver {})
            runtime.uiListener.onSessionActive(peer)
            assertEquals(1, remembered.size)
        } finally { session.closeAndAwait(1_000) }
    }

    @Test
    fun wiredSessionNeverEntersTheWirelessAutoConnectList() {
        val runtime = FakeRuntime()
        var writes = 0
        val session = DefaultCarPlaySession(initialRequest = testRequest(), createRuntime = { runtime },
            recoveryScheduler = FakeRecoveryScheduler(), onWirelessSessionEstablished = { _, _ -> writes++ })
        try {
            session.start()
            runtime.uiListener.onSessionActive(uninitializedAirPlaySession())
            assertEquals(0, writes)
        } finally { session.closeAndAwait(1_000) }
    }

    @Test
    fun bluetoothSessionDeclinesMediaBeforeRoutingButRetainsVoiceAndKnob() {
        val runtime = FakeRuntime()
        val session = DefaultCarPlaySession(
            initialRequest = testRequest().copy(settings = CarPlaySettings(carBluetoothAudioEnabled = true)),
            createRuntime = { runtime },
            recoveryScheduler = FakeRecoveryScheduler(),
        )
        val router = com.geekplay.vehicle.input.VehicleInputRouter(
            executor = java.util.concurrent.Executor(Runnable::run),
        )
        try {
            session.start()
            router.bind(session)
            for (input in listOf(VehicleInput.MediaNext, VehicleInput.MediaPrevious, VehicleInput.MediaPlayPause)) {
                assertFalse(router.submit(input))
                assertFalse(session.submit(input))
            }
            assertTrue(router.submit(VehicleInput.VoiceAssistant))
            assertTrue(router.submit(VehicleInput.Rotary(1)))
            assertEquals(listOf(VehicleInput.VoiceAssistant, VehicleInput.Rotary(1)), runtime.vehicleInputs)
        } finally {
            router.close()
            session.closeAndAwait(1000)
        }
    }

    @Test
    fun bluetoothNavigationPreferenceDoesNotWriteOemMixingOrUpdateLocalAudio() {
        val runtime = FakeRuntime()
        val session = DefaultCarPlaySession(
            initialRequest = testRequest().copy(settings = CarPlaySettings(carBluetoothAudioEnabled = true)),
            createRuntime = { runtime },
            navigationAudioAdapter = NavigationAudioAdapter { error("Bluetooth audio has no local route") },
            recoveryScheduler = FakeRecoveryScheduler(),
        )
        try {
            session.start()
            runtime.uiListener.onSessionActive(uninitializedAirPlaySession())
            assertTrue(session.updateNavigationAudioPolicy(NavigationAudioPolicy.HARDWARE))
            assertTrue(runtime.navigationRoutes.isEmpty())
        } finally {
            session.closeAndAwait(1000)
        }
    }

    @Test
    fun vehicleInputUsesSessionRuntimeWithoutPresentationOwnership() {
        val runtime = FakeRuntime()
        val session = testSession(runtime)
        session.start()

        assertTrue(session.submit(VehicleInput.MediaNext))
        assertEquals(listOf(VehicleInput.MediaNext), runtime.vehicleInputs)
    }

    @Test
    fun liveNavigationChangeAppliesThePlatformsRouteWithoutRestartingCarPlay() {
        val runtime = FakeRuntime()
        val calls = mutableListOf<NavigationAudioPolicy>()
        val route = NavigationAudioOutputPlan(10, NavigationAudioFocusGain.MAY_DUCK, useLegacyStream = true)
        val session = DefaultCarPlaySession(
            initialRequest = testRequest(),
            createRuntime = { runtime },
            navigationAudioAdapter = NavigationAudioAdapter { policy ->
                calls += policy
                route
            },
            recoveryScheduler = FakeRecoveryScheduler(),
        )
        try {
            session.start()
            assertFalse(session.updateNavigationAudioPolicy(NavigationAudioPolicy.HARDWARE))
            runtime.uiListener.onSessionActive(uninitializedAirPlaySession())
            assertTrue(session.updateNavigationAudioPolicy(NavigationAudioPolicy.HARDWARE))
            assertEquals(listOf(NavigationAudioPolicy.HARDWARE), calls)
            assertEquals(listOf(route), runtime.navigationRoutes)
            assertEquals(listOf("start"), runtime.lifecycleEvents)
        } finally {
            session.closeAndAwait(1000)
        }
    }

    @Test
    fun liveFocusEditsReachMediaWithoutRebuildingCarPlayAndRejectChannelEdits() {
        val runtime = FakeRuntime()
        val request = testRequest()
        val session = DefaultCarPlaySession(request, { runtime }, recoveryScheduler = FakeRecoveryScheduler())
        val outputs = request.audioOutputs.withFocus(com.geekplay.vehicle.audio.AudioOutputRole.ASSISTANT, true)
        try {
            session.start()
            assertFalse(session.updateAudioOutputs(outputs))
            runtime.uiListener.onSessionActive(uninitializedAirPlaySession())
            assertTrue(session.updateAudioOutputs(outputs))
            assertEquals(listOf(outputs), runtime.audioOutputUpdates)
            assertEquals(listOf("start"), runtime.lifecycleEvents)
            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                session.updateAudioOutputs(outputs.with(com.geekplay.vehicle.audio.AudioOutputRole.ASSISTANT, 19))
            }
        } finally { session.closeAndAwait(1_000) }
    }

    @Test
    fun physicalUsbDisconnectStopsRecoveryEvenWithoutAnActivityPresentation() {
        val runtime = FakeRuntime()
        val scheduler = FakeRecoveryScheduler()
        val session = testSession(runtime, scheduler)
        var disconnected = 0
        session.observeWiredDeviceDisconnect { disconnected++ }
        session.start()

        runtime.reportStatus(CarPlayStatus.WiredDeviceDetached)
        runtime.uiListener.onTransportError("USB endpoint closed")
        runtime.reportStatus(CarPlayStatus.WiredDeviceDetached)

        assertEquals(1, disconnected)
        assertTrue(scheduler.delays.isEmpty())
    }

    @Test
    fun replacingPresentationRetiresOldCommandsWithoutClearingNewMetrics() {
        val runtime = FakeRuntime()
        val session = testSession(runtime)
        val first = session.attachPresentation(CarPlaySessionObserverStub())
        val second = session.attachPresentation(CarPlaySessionObserverStub())
        val monitor = MediaMetricsMonitor()
        session.start()

        second.setMediaMetricsMonitor(monitor)
        first.close()

        assertFalse(first.sendTouch(emptyList()))
        assertTrue(second.sendTouch(emptyList()))
        assertEquals(listOf(monitor), runtime.metricUpdates)

        second.close()

        assertEquals(listOf(monitor, null), runtime.metricUpdates)
        assertEquals(0, runtime.uiAttachmentCloses)
        assertEquals(0, runtime.screenAttachmentCloses)
    }

    @Test
    fun replacementPresentationCanExplicitlyClearPreviousMetricsMonitor() {
        val runtime = FakeRuntime()
        val session = testSession(runtime)
        val first = session.attachPresentation(CarPlaySessionObserverStub())
        val monitor = MediaMetricsMonitor()
        session.start()
        first.setMediaMetricsMonitor(monitor)
        val second = session.attachPresentation(CarPlaySessionObserverStub())

        second.setMediaMetricsMonitor(null)

        assertEquals(listOf(monitor, null), runtime.metricUpdates)
    }

    @Test
    fun presentationForwardsStatusLogsStreamsAndTransportErrors() {
        val runtime = FakeRuntime()
        val scheduler = FakeRecoveryScheduler()
        val events = mutableListOf<String>()
        val session = testSession(runtime, scheduler)
        session.attachPresentation(
            object : CarPlaySessionObserver {
                override fun onStatus(status: CarPlayStatus) {
                    events += "status:$status"
                }

                override fun onDebugLog(message: String) {
                    events += "log:$message"
                }

                override fun onHostUiRequested() {
                    events += "host-ui"
                }

                override fun onScreenStreamChanged(type: Int, active: Boolean) {
                    events += "screen:$type:$active"
                }

                override fun onTransportError(failure: CarPlayFailure) {
                    events += "transport:${failure.detail}"
                }
            },
        )
        session.start()

        runtime.reportStatus(CarPlayStatus.MfiReady)
        runtime.uiListener.onDebugLog("ready")
        runtime.uiListener.onHostUiRequested(uninitializedAirPlaySession())
        runtime.screenListener(110, true)
        runtime.uiListener.onTransportError("lost")

        assertEquals(
            listOf(
                "status:MfiReady",
                "log:ready",
                "host-ui",
                "screen:110:true",
                "transport:lost",
            ),
            events,
        )
        assertEquals(listOf(2_000L), scheduler.delays)
    }

    @Test
    fun terminalFailureRecoversWithoutPresentationAttached() {
        val first = FakeRuntime()
        val second = FakeRuntime()
        val runtimes = ArrayDeque(listOf(first, second))
        val scheduler = FakeRecoveryScheduler()
        val session = DefaultCarPlaySession(
            initialRequest = testRequest(),
            createRuntime = { runtimes.removeFirst() },
            recoveryScheduler = scheduler,
        )
        session.start()

        first.uiListener.onSessionEnded(uninitializedAirPlaySession())
        scheduler.runNext()

        assertEquals(
            listOf(
                "start",
                "close-controller",
                "await-controller:${Long.MAX_VALUE}",
                "close-media",
            ),
            first.lifecycleEvents,
        )
        assertEquals(listOf("start"), second.lifecycleEvents)
        assertEquals(0, runtimes.size)
    }

    @Test
    fun duplicateTerminalSignalsCoalesceIntoOneRecovery() {
        val first = FakeRuntime()
        val second = FakeRuntime()
        val runtimes = ArrayDeque(listOf(first, second))
        val scheduler = FakeRecoveryScheduler()
        val session = DefaultCarPlaySession(
            initialRequest = testRequest(),
            createRuntime = { runtimes.removeFirst() },
            recoveryScheduler = scheduler,
        )
        session.start()

        first.uiListener.onSessionEnded(uninitializedAirPlaySession())
        first.uiListener.onTransportError("lost")
        first.reportStatus(
            CarPlayStatus.Failed(
                failure("failed"),
            ),
        )

        assertEquals(1, scheduler.pendingCount)
        scheduler.runNext()
        assertEquals(listOf("start"), second.lifecycleEvents)
        assertEquals(0, runtimes.size)
    }

    @Test
    fun userActionFailurePausesRecoveryUntilExplicitReconcile() {
        val first = FakeRuntime()
        val replacement = FakeRuntime()
        val runtimes = ArrayDeque(listOf(first, replacement))
        val scheduler = FakeRecoveryScheduler()
        val session = DefaultCarPlaySession(
            initialRequest = testRequest(),
            createRuntime = { runtimes.removeFirst() },
            recoveryScheduler = scheduler,
        )
        session.start()

        first.reportStatus(
            CarPlayStatus.Failed(
                CarPlayFailure(
                    stage = CarPlayFailureStage.WIRELESS_NETWORK,
                    kind = CarPlayFailureKind.NETWORK_SETUP,
                    detail = "Wi-Fi P2P is busy",
                ),
            ),
        )

        assertEquals(0, scheduler.pendingCount)

        session.reconcile(testRequest("manual retry"))
        assertEquals(1, scheduler.pendingCount)
        scheduler.runNext()

        assertEquals(listOf("start"), replacement.lifecycleEvents)
        assertEquals(0, runtimes.size)
    }

    @Test
    fun closingSessionCancelsStaleRecovery() {
        val first = FakeRuntime()
        val second = FakeRuntime()
        val runtimes = ArrayDeque(listOf(first, second))
        val scheduler = FakeRecoveryScheduler()
        val session = DefaultCarPlaySession(
            initialRequest = testRequest(),
            createRuntime = { runtimes.removeFirst() },
            recoveryScheduler = scheduler,
        )
        session.start()
        first.uiListener.onTransportError("lost")

        val result = session.closeAndAwait(4_000)
        scheduler.runAll()

        assertEquals(CarPlayCloseResult(completed = true, exceededWarningTimeout = false), result)
        assertEquals(1, runtimes.size)
        assertTrue(scheduler.isClosed)
        assertEquals(0, scheduler.pendingCount)
    }

    @Test
    fun recoveryReplaysSurfaceNightModeAndMetricsToReplacementRuntime() {
        val first = FakeRuntime()
        val second = FakeRuntime()
        val runtimes = ArrayDeque(listOf(first, second))
        val scheduler = FakeRecoveryScheduler()
        val monitor = MediaMetricsMonitor()
        val surface = uninitializedSurface()
        val session = DefaultCarPlaySession(
            initialRequest = testRequest(),
            createRuntime = { runtimes.removeFirst() },
            recoveryScheduler = scheduler,
        )
        val presentation = session.attachPresentation(CarPlaySessionObserverStub())
        presentation.replaceSurface(surface)
        presentation.setNightMode(true)
        presentation.setMediaMetricsMonitor(monitor)
        session.start()

        first.uiListener.onTransportError("lost")
        scheduler.runNext()

        listOf(first, second).forEach { runtime ->
            assertEquals(listOf(110, 111), runtime.surfaceSets.map { it.first })
            assertTrue(runtime.surfaceSets.all { it.second === surface })
            assertEquals(listOf(true), runtime.nightModes)
            assertEquals(listOf(monitor), runtime.metricUpdates)
        }
    }





    @Test
    fun replacementPresentationReceivesCachedRuntimeState() {
        val runtime = FakeRuntime()
        val session = testSession(runtime)
        session.start()
        runtime.reportStatus(CarPlayStatus.MfiReady)
        runtime.uiListener.onSessionActive(uninitializedAirPlaySession())
        runtime.screenListener(110, true)
        val events = mutableListOf<String>()

        session.attachPresentation(
            object : CarPlaySessionObserver {
                override fun onStatus(status: CarPlayStatus) {
                    events += "status:$status"
                }

                override fun onSessionActive() {
                    events += "active"
                }

                override fun onScreenStreamChanged(type: Int, active: Boolean) {
                    events += "screen:$type:$active"
                }
            },
        )

        assertEquals(
            listOf(
                "status:MfiReady",
                "active",
                "screen:110:true",
            ),
            events,
        )
    }

    @Test
    fun iapTunnelFailureUsesExtendedRecoveryDelay() {
        val runtime = FakeRuntime()
        val scheduler = FakeRecoveryScheduler()
        val session = testSession(runtime, scheduler)
        session.start()

        runtime.reportStatus(
            CarPlayStatus.Failed(
                failure(
                    detail = "message text is deliberately unrelated",
                    stage = CarPlayFailureStage.WIRELESS_TUNNEL,
                ),
            ),
        )

        assertEquals(listOf(15_000L), scheduler.delays)
    }

    @Test
    fun reconcileCoalescesRequestsAndStartsOnlyLatestRuntime() {
        val first = FakeRuntime()
        val replacement = FakeRuntime()
        val runtimes = ArrayDeque(listOf(first, replacement))
        val scheduler = FakeRecoveryScheduler()
        val createdModels = mutableListOf<String>()
        val session = DefaultCarPlaySession(
            initialRequest = testRequest("initial"),
            createRuntime = { request ->
                createdModels += request.settings.model
                runtimes.removeFirst()
            },
            recoveryScheduler = scheduler,
        )
        session.start()

        session.reconcile(testRequest("intermediate"))
        session.reconcile(testRequest("latest"))

        assertEquals(1, scheduler.pendingCount)
        scheduler.runNext()
        assertEquals(listOf("initial", "latest"), createdModels)
        assertEquals(listOf("start"), replacement.lifecycleEvents)
        assertEquals(DisplaySize(1_280, 720), session.displaySize)
    }

    @Test
    fun reconcileRejectsAConnectionMethodChangeWithinTheOwnedSession() {
        val session = testSession(FakeRuntime())
        session.start()

        assertThrows(IllegalArgumentException::class.java) {
            session.reconcile(
                testRequest().copy(connectionMethod = CarPlayConnectionMethods.USB),
            )
        }

        assertEquals(CarPlayConnectionMethods.WIRELESS, session.connectionMethod)
    }

    @Test
    fun callbacksFromReplacedRuntimeCannotScheduleAnotherRecovery() {
        val first = FakeRuntime()
        val replacement = FakeRuntime()
        val runtimes = ArrayDeque(listOf(first, replacement))
        val scheduler = FakeRecoveryScheduler()
        val session = DefaultCarPlaySession(
            initialRequest = testRequest("initial"),
            createRuntime = { runtimes.removeFirst() },
            recoveryScheduler = scheduler,
        )
        session.start()
        session.reconcile(testRequest("latest"))
        scheduler.runNext()

        first.uiListener.onTransportError("stale")

        assertEquals(0, scheduler.pendingCount)
    }

    @Test
    fun incompleteReconcileTeardownDoesNotConstructReplacement() {
        val first = FakeRuntime(ArrayDeque(listOf(false)))
        val replacement = FakeRuntime()
        val runtimes = ArrayDeque(listOf(first, replacement))
        val scheduler = FakeRecoveryScheduler()
        var constructions = 0
        val session = DefaultCarPlaySession(
            initialRequest = testRequest(),
            createRuntime = {
                constructions++
                runtimes.removeFirst()
            },
            recoveryScheduler = scheduler,
        )
        session.start()

        session.reconcile(testRequest("latest"))
        scheduler.runNext()

        assertEquals(1, constructions)
        assertEquals(emptyList<String>(), replacement.lifecycleEvents)
    }

    @Test
    fun closeWaitsForControllerBeforeClosingMedia() {
        val runtime = FakeRuntime(ArrayDeque(listOf(false, true)))
        val session = testSession(runtime)
        session.start()

        val result = session.closeAndAwait(4_000)

        assertEquals(CarPlayCloseResult(completed = true, exceededWarningTimeout = true), result)
        assertEquals(
            listOf(
                "start",
                "close-controller",
                "await-controller:4000",
                "await-controller:${Long.MAX_VALUE}",
                "close-media",
            ),
            runtime.lifecycleEvents,
        )
    }

    @Test
    fun incompleteControllerTeardownKeepsMediaOpen() {
        val runtime = FakeRuntime(ArrayDeque(listOf(false, false)))
        val session = testSession(runtime)
        session.start()

        val result = session.closeAndAwait(4_000)

        assertEquals(CarPlayCloseResult(completed = false, exceededWarningTimeout = true), result)
        assertFalse("close-media" in runtime.lifecycleEvents)
        assertFalse(session.hasActiveAirPlayAttachment)
    }

    @Test
    fun repeatedCloseFinishesTheRetainedRuntimeWithoutClosingControllerTwice() {
        val runtime = FakeRuntime(ArrayDeque(listOf(false, false, true)))
        val session = testSession(runtime)
        session.start()

        val first = session.closeAndAwait(4_000)
        val second = session.closeAndAwait(Long.MAX_VALUE)

        assertEquals(CarPlayCloseResult(completed = false, exceededWarningTimeout = true), first)
        assertEquals(CarPlayCloseResult(completed = true, exceededWarningTimeout = false), second)
        assertEquals(1, runtime.lifecycleEvents.count { it == "close-controller" })
        assertEquals(1, runtime.lifecycleEvents.count { it == "close-media" })
    }

    private fun testSession(
        runtime: FakeRuntime,
        scheduler: FakeRecoveryScheduler = FakeRecoveryScheduler(),
    ): DefaultCarPlaySession =
        DefaultCarPlaySession(
            initialRequest = testRequest(),
            createRuntime = { runtime },
            recoveryScheduler = scheduler,
        )

    private fun failure(
        detail: String,
        stage: CarPlayFailureStage = CarPlayFailureStage.WIRELESS_CONTROL,
    ): CarPlayFailure =
        CarPlayFailure(
            stage = stage,
            kind = CarPlayFailureKind.CHANNEL_CLOSED,
            detail = detail,
        )

    private fun testRequest(model: String = "test"): CarPlayLaunchRequest =
        CarPlayLaunchRequest(
            productIdentity =
                com.geekplay.configuration.ProductIdentity("Test Product", "test-product"),
            settings = CarPlaySettings(model = model),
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

    private fun uninitializedSurface(): Surface {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe")
        field.isAccessible = true
        return (field.get(null) as Unsafe).allocateInstance(Surface::class.java) as Surface
    }

    private fun uninitializedAirPlaySession(): AirPlaySession {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe")
        field.isAccessible = true
        return (field.get(null) as Unsafe).allocateInstance(AirPlaySession::class.java)
            as AirPlaySession
    }

    private class CarPlaySessionObserverStub : CarPlaySessionObserver

    private class FakeRecoveryScheduler : CarPlayRecoveryScheduler {
        private data class Task(
            val delayMillis: Long,
            val block: () -> Unit,
            var cancelled: Boolean = false,
        )

        private val tasks = ArrayDeque<Task>()
        val delays = mutableListOf<Long>()
        var isClosed = false
            private set

        val pendingCount: Int
            get() = tasks.count { !it.cancelled }

        override fun schedule(delayMillis: Long, task: () -> Unit): Closeable {
            check(!isClosed)
            delays += delayMillis
            val scheduled = Task(delayMillis, task)
            tasks += scheduled
            return Closeable { scheduled.cancelled = true }
        }

        fun runNext() {
            while (tasks.isNotEmpty()) {
                val task = tasks.removeFirst()
                if (!task.cancelled) {
                    task.block()
                    return
                }
            }
        }

        fun runAll() {
            while (tasks.isNotEmpty()) runNext()
        }

        override fun close() {
            isClosed = true
            tasks.forEach { it.cancelled = true }
        }
    }

    private class FakeRuntime(
        private val awaitResponses: ArrayDeque<Boolean> = ArrayDeque(listOf(true)),
    ) : CarPlaySessionRuntime {
        override var hasActiveAirPlayAttachment = false
        lateinit var uiListener: AirPlaySessionListener
        lateinit var reportStatus: (CarPlayStatus) -> Unit
        lateinit var screenListener: (Int, Boolean) -> Unit
        lateinit var videoFailureListener: (VideoDecoderFailure) -> Unit
        var uiAttachmentCloses = 0
        var screenAttachmentCloses = 0
        var touchCalls = 0
        val surfaceSets = mutableListOf<Pair<Int, Surface>>()
        val surfaceClears = mutableListOf<Pair<Int, Surface>>()
        val nightModes = mutableListOf<Boolean>()
        val viewAreas = mutableListOf<Int>()
        val metricUpdates = mutableListOf<MediaMetricsMonitor?>()
        val vehicleInputs = mutableListOf<VehicleInput>()
        val lifecycleEvents = mutableListOf<String>()
        val navigationRoutes = mutableListOf<NavigationAudioOutputPlan>()
        val audioOutputUpdates = mutableListOf<com.geekplay.vehicle.audio.AudioOutputSettings>()

        override fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean =
            audioOutputUpdates.add(settings)

        override fun updateNavigationAudioOutputPlan(plan: NavigationAudioOutputPlan): Boolean =
            navigationRoutes.add(plan)

        override fun start() {
            lifecycleEvents += "start"
        }

        override fun attachUi(
            listener: AirPlaySessionListener,
            reportStatus: (CarPlayStatus) -> Unit,
        ): Closeable {
            uiListener = listener
            this.reportStatus = reportStatus
            return Closeable { uiAttachmentCloses++ }
        }

        override fun attachScreenStreamListener(
            listener: (Int, Boolean) -> Unit,
        ): Closeable {
            screenListener = listener
            return Closeable { screenAttachmentCloses++ }
        }

        override fun attachVideoDecoderFailureListener(
            listener: (VideoDecoderFailure) -> Unit,
        ): Closeable {
            videoFailureListener = listener
            return Closeable {}
        }

        override fun setSurface(type: Int, surface: Surface) {
            surfaceSets += type to surface
        }

        override fun clearSurface(type: Int, surface: Surface) {
            surfaceClears += type to surface
        }

        override fun sendTouch(contacts: List<AirPlayContact>): Boolean {
            touchCalls++
            return true
        }

        override fun submit(input: VehicleInput): Boolean {
            vehicleInputs += input
            return true
        }

        override fun setNightMode(night: Boolean): Boolean {
            nightModes += night
            return true
        }

        override fun showViewArea(index: Int): Boolean {
            viewAreas += index
            return true
        }

        override fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) {
            metricUpdates += monitor
        }

        override fun closeController() {
            hasActiveAirPlayAttachment = false
            lifecycleEvents += "close-controller"
        }

        override fun awaitControllerClosed(timeoutMillis: Long): Boolean {
            lifecycleEvents += "await-controller:$timeoutMillis"
            return awaitResponses.removeFirst()
        }

        override fun closeMedia() {
            lifecycleEvents += "close-media"
        }
    }
}
