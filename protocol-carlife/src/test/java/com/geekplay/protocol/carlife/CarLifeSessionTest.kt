package com.geekplay.protocol.carlife

import android.hardware.usb.UsbDevice
import android.os.Process
import android.view.MotionEvent
import com.geekplay.media.MainMediaAudioBuffer
import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothHandoffResult
import com.geekplay.platform.android.network.HeadUnitNetworkAdapter
import com.geekplay.platform.android.network.HeadUnitNetworkAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkBackend
import com.geekplay.platform.android.network.HeadUnitNetworkDeadline
import com.geekplay.platform.android.network.HeadUnitNetworkEndpoint
import com.geekplay.platform.android.network.HeadUnitNetworkLease
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkReadiness
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.platform.android.network.HeadUnitNetworkResource
import com.geekplay.platform.android.network.HeadUnitNetworkRestoreFailure
import com.geekplay.platform.android.network.HeadUnitNetworkRestoreOutcome
import com.geekplay.platform.android.network.HeadUnitWifiCredentials
import com.geekplay.platform.android.network.HeadUnitWifiSecurity
import com.geekplay.projection.runtime.ProjectionSessionLifecycleObserver
import com.geekplay.transport.BlockingDuplexByteStream
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.input.VehicleInput
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeSessionTest {
    @Test
    fun activeSessionForwardsSharedFocusUpdatesWithoutRecreatingMedia() {
        lateinit var media: RecordingMedia
        val session = session(BlockingScriptedStream(authenticate = true), createMedia = { sender, _ ->
            RecordingMedia(sender).also { media = it }
        })
        val observer = RecordingObserver()
        session.attachPresentation(observer)
        val outputs = com.geekplay.vehicle.audio.AudioOutputSettings(
            assistant = com.geekplay.vehicle.audio.AudioOutputRoute(requestFocus = true))
        try {
            assertFalse(session.updateAudioOutputs(outputs))
            session.start()
            assertTrue(observer.active.await(2, TimeUnit.SECONDS))
            assertTrue(session.updateAudioOutputs(outputs))
            assertEquals(listOf(outputs), media.audioOutputUpdates)
            assertFalse(media.closed)
        } finally { assertTrue(session.closeAndAwait(2_000).completed) }
        assertFalse(session.updateAudioOutputs(outputs))
    }

    @Test
    fun phoneGoToDesktopCommandReachesTheAttachedHostObserver() {
        val command = CarLifeFrameCodec.encode(
            CarLifeFrame(
                channel = CarLifeChannel.COMMAND,
                serviceType = CarLifeService.MOBILE_GO_TO_DESKTOP,
            ),
        )
        val session = session(BlockingScriptedStream(command, authenticate = true))
        val observer = RecordingObserver()
        session.attachPresentation(observer)
        try {
            session.start()
            assertTrue(observer.hostUiRequested.await(2, TimeUnit.SECONDS))
            assertEquals(1, observer.hostUiRequests)
        } finally {
            assertTrue(session.closeAndAwait(2_000).completed)
        }
    }

    @Test
    fun onlyEstablishedBluetoothBootstrappedWifiDirectSessionsAreRemembered() {
        for (method in listOf(CarLifeConnectionMethods.WIFI_DIRECT, CarLifeConnectionMethods.HOTSPOT, CarLifeConnectionMethods.USB)) {
            val stream = BlockingScriptedStream(authenticate = true)
            val records = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String?>>()
            val endpoint = object : CarLifeWirelessEndpointProvider {
                override fun awaitPhoneAddress(onStatus: (CarLifeStatus) -> Unit) = "192.168.43.2"
                override fun close() = Unit
            }
            val request = CarLifeLaunchRequest(connectionMethod = method, displaySize = DisplaySize(1920, 720),
                microphoneEnabled = false,
                usbDevice = if (method == CarLifeConnectionMethods.USB) usbDevice() else null,
                wirelessEndpointProvider = if (method == CarLifeConnectionMethods.USB) null else endpoint)
            val session = DefaultCarLifeSession(context = org.robolectric.RuntimeEnvironment.getApplication(), request = request,
                handshake = CarLifeHandshake(CarLifeHandshakeConfigCompiler.compile(request)),
                openStream = { stream },
                openTransport = { CarLifeUsbFrameTransport(stream) },
                createMedia = { sender, _ -> RecordingMedia(sender) },
                presentationDispatcher = DirectPresentationDispatcher(),
                onWirelessSessionEstablished = { records += "AA:BB:CC:DD:EE:01" to "My Android" })
            val observer = RecordingObserver()
            session.attachPresentation(observer)
            assertTrue(records.isEmpty())
            try {
                session.start()
                assertTrue(observer.active.await(2, TimeUnit.SECONDS))
                assertEquals(if (method == CarLifeConnectionMethods.WIFI_DIRECT) 1 else 0, records.size)
                session.attachPresentation(RecordingObserver())
                assertEquals(if (method == CarLifeConnectionMethods.WIFI_DIRECT) 1 else 0, records.size)
            } finally { assertTrue(session.closeAndAwait(2_000).completed) }
        }
    }

    @Test
    fun headUnitAudioCompletesBluetoothHandoffWhileVehicleAudioKeepsIt() {
        for (vehicleAudio in listOf(false, true)) {
            val stream = BlockingScriptedStream(authenticate = true)
            val calls = AtomicInteger()
            val handoff = CountDownLatch(1)
            val endpoint = object : CarLifeWirelessEndpointProvider {
                override fun awaitPhoneAddress(
                    onStatus: (CarLifeStatus) -> Unit,
                ): String = "192.168.43.2"

                override fun close() = Unit

                override fun completeBluetoothHandoff(
                    isCancelled: () -> Boolean,
                ): WirelessBluetoothHandoffResult {
                    calls.incrementAndGet()
                    handoff.countDown()
                    return WirelessBluetoothHandoffResult.Completed("test")
                }
            }
            val request = CarLifeLaunchRequest(
                connectionMethod = CarLifeConnectionMethods.HOTSPOT,
                displaySize = DisplaySize(1920, 720),
                microphoneEnabled = false,
                carBluetoothAudioEnabled = vehicleAudio,
                wirelessEndpointProvider = endpoint,
            )
            val session = DefaultCarLifeSession(
                context = RuntimeEnvironment.getApplication(),
                request = request,
                handshake = CarLifeHandshake(CarLifeHandshakeConfigCompiler.compile(request)),
                openStream = { stream },
                openTransport = { CarLifeUsbFrameTransport(stream) },
                createMedia = { sender, _ -> RecordingMedia(sender) },
                presentationDispatcher = DirectPresentationDispatcher(),
            )
            val observer = RecordingObserver()
            session.attachPresentation(observer)
            try {
                session.start()
                assertTrue(observer.active.await(2, TimeUnit.SECONDS))
                if (vehicleAudio) {
                    assertFalse(handoff.await(300, TimeUnit.MILLISECONDS))
                    assertEquals(0, calls.get())
                } else {
                    assertTrue(handoff.await(2, TimeUnit.SECONDS))
                    assertEquals(1, calls.get())
                }
            } finally {
                assertTrue(session.closeAndAwait(2_000).completed)
            }
        }
    }

    @Test
    fun onlyTheCurrentPresentationCanOwnTheMediaMetricsMonitor() {
        lateinit var media: RecordingMedia
        val session = session(BlockingScriptedStream(), createMedia = { sender, _ ->
            RecordingMedia(sender).also { media = it }
        })
        val firstMonitor = com.geekplay.media.MediaMetricsMonitor()
        val secondMonitor = com.geekplay.media.MediaMetricsMonitor()
        try {
            val first = session.attachPresentation(RecordingObserver())
            first.setMediaMetricsMonitor(firstMonitor)
            val second = session.attachPresentation(RecordingObserver())
            second.setMediaMetricsMonitor(secondMonitor)
            first.setMediaMetricsMonitor(null)
            first.close()
            assertEquals(listOf(firstMonitor, null, secondMonitor), media.metricUpdates)
            second.close()
            assertEquals(listOf(firstMonitor, null, secondMonitor, null), media.metricUpdates)
            second.setMediaMetricsMonitor(firstMonitor)
            assertEquals(4, media.metricUpdates.size)
        } finally { assertTrue(session.closeAndAwait(1_000).completed) }
    }

    @Test
    fun physicalUsbDisconnectReachesRuntimeOwnerWithoutAPresentation() {
        lateinit var onDetach: () -> Unit
        var unregisters = 0
        val session = session(BlockingScriptedStream(), watchUsbDevice = { listener ->
            onDetach = listener
            java.io.Closeable { unregisters++ }
        })
        val runtime = CarLifeProjectionSession(session)
        var disconnects = 0
        runtime.start(object : com.geekplay.projection.runtime.ProjectionSessionLifecycleObserver {
            override fun onPhysicalTransportDisconnected() { disconnects++ }
        })
        try {
            onDetach()
            assertEquals(1, disconnects)
        } finally {
            runtime.closeAndAwait(2_000)
        }
        assertEquals(1, unregisters)
    }

    @Test
    fun stoppingWhileWaitingForWirelessPhonePreservesTheLeaseRestoreFailure() {
        val ready = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closeCalls = AtomicInteger()
        val lease = object : HeadUnitNetworkLease {
            override val endpoint = HeadUnitNetworkEndpoint(
                credentials = HeadUnitWifiCredentials("Test hotspot", "", HeadUnitWifiSecurity.OPEN),
                channel = 0,
                frequencyMHz = null,
                bssid = null,
                interfaceName = null,
                hostAddress = null,
                bandLabel = "Auto",
                backend = HeadUnitNetworkBackend.OEM_PRIVATE_SOFT_AP,
            )

            override fun close(): HeadUnitNetworkRestoreOutcome {
                closeCalls.incrementAndGet()
                release.countDown()
                return HeadUnitNetworkRestoreOutcome(
                    failures = listOf(HeadUnitNetworkRestoreFailure(HeadUnitNetworkResource.WIFI_STATION, "Wi-Fi stayed off")),
                )
            }
        }
        val network = HeadUnitNetworkRequest(HeadUnitNetworkMode.SYSTEM_HOTSPOT)
        val endpoint = AndroidCarLifeWirelessEndpointProvider(
            context = RuntimeEnvironment.getApplication(),
            transportMode = CarLifeTransportMode.WIFI_HOTSPOT,
            network = network,
            productDisplayName = "Test head unit",
            selectedCandidate = null,
            networkAdapterFactory = HeadUnitNetworkAdapterFactory {
                object : HeadUnitNetworkAdapter {
                    override val label = "Test network"
                    override fun readiness(mode: HeadUnitNetworkMode) = HeadUnitNetworkReadiness.READY
                    override fun acquire(request: HeadUnitNetworkRequest, deadline: HeadUnitNetworkDeadline) = lease
                }
            },
            bluetoothAdapterFactory = WirelessBluetoothAdapterFactory { error("Hotspot does not use Bluetooth") },
            onWifiSession = { _, _, _ -> },
        )
        val request = CarLifeLaunchRequest(
            connectionMethod = CarLifeConnectionMethods.HOTSPOT,
            displaySize = DisplaySize(1920, 720),
            microphoneEnabled = false,
            wirelessEndpointProvider = endpoint,
        )
        val session = CarLifeProjectionSession(DefaultCarLifeSession(context = org.robolectric.RuntimeEnvironment.getApplication(),
            request = request,
            handshake = CarLifeHandshake(CarLifeHandshakeConfigCompiler.compile(request)),
            openStream = { error("unused") },
            openTransport = {
                endpoint.awaitPhoneAddress { status ->
                    if (status is CarLifeStatus.WirelessNetworkReady) {
                        ready.countDown()
                        release.await(2, TimeUnit.SECONDS)
                        throw java.io.EOFException("test: skip actual phone discovery")
                    }
                }
                error("unused")
            },
            createMedia = { sender, _ -> RecordingMedia(sender) },
            presentationDispatcher = DirectPresentationDispatcher(),
        ))
        session.start(object : ProjectionSessionLifecycleObserver {})
        val result = try {
            assertTrue(ready.await(2, TimeUnit.SECONDS))
            session.closeAndAwait(2_000)
        } finally {
            release.countDown()
            session.closeAndAwait(2_000)
        }

        assertTrue(result.completed)
        val cleanup = result.cleanupFailure as CarLifeConnectionException
        assertEquals(CarLifeFailureKind.NETWORK_RELEASE_FAILED, cleanup.failureKind)
        assertEquals("WIFI_STATION: Wi-Fi stayed off", cleanup.message)
        assertEquals(1, closeCalls.get())
    }

    @Test
    fun launchRequestUsesTheSharedFreshInstallAudioBufferDefault() {
        val request = CarLifeLaunchRequest(
            connectionMethod = CarLifeConnectionMethods.WIFI_DIRECT,
            displaySize = DisplaySize(1_280, 720),
            wirelessEndpointProvider = object : CarLifeWirelessEndpointProvider {
                override fun awaitPhoneAddress(
                    onStatus: (CarLifeStatus) -> Unit,
                ): String = "192.168.49.2"

                override fun close() = Unit
            },
        )

        assertEquals(
            MainMediaAudioBuffer.DEFAULT_DURATION_MS,
            request.mainMediaAudioBufferDurationMs,
        )
    }

    @Test
    fun latencySensitiveRuntimeThreadsUseDisplayPriority() {
        assertEquals(
            Process.THREAD_PRIORITY_DISPLAY,
            carLifeRuntimeThreadPriority(CarLifeRuntimeThread.SESSION),
        )
        assertEquals(
            Process.THREAD_PRIORITY_DISPLAY,
            carLifeRuntimeThreadPriority(CarLifeRuntimeThread.PRESENTATION),
        )
        assertEquals(
            Process.THREAD_PRIORITY_DEFAULT,
            carLifeRuntimeThreadPriority(CarLifeRuntimeThread.HEARTBEAT),
        )
        assertEquals("carlife-session", CarLifeRuntimeThread.SESSION.threadName)
        assertEquals("carlife-presentation", CarLifeRuntimeThread.PRESENTATION.threadName)
    }

    @Test
    fun sessionRunsTheHandshakeAndReportsTheFirstVideoProof() {
        val incoming = listOf(
            command(
                CarLifeService.VIDEO_ENCODER_INIT_DONE,
                CarLifeProtoCodec.encode(CarLifeVideoEncoderInfo(1280, 720, 30)),
            ),
            CarLifeFrame(
                channel = CarLifeChannel.VIDEO,
                serviceType = CarLifeService.VIDEO_DATA,
                payload = hex("000000016742001f"),
            ),
        ).map(CarLifeFrameCodec::encode).reduce(ByteArray::plus)
        val stream = BlockingScriptedStream(
            incoming.copyOfRange(0, 7),
            incoming.copyOfRange(7, 31),
            incoming.copyOfRange(31, incoming.size),
            authenticate = true,
        )
        val observer = RecordingObserver()
        lateinit var media: RecordingMedia
        val session = session(
            stream = stream,
            createMedia = { sender, _ ->
                RecordingMedia(sender).also { media = it }
            },
        )
        val presentation = session.attachPresentation(observer)

        session.start()

        val proofDeadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        assertTrue(observer.running.await(2, TimeUnit.SECONDS))
        val deliveryWaitNanos = (proofDeadlineNanos - System.nanoTime()).coerceAtLeast(0)
        assertTrue(media.firstVideoAccepted.await(deliveryWaitNanos, TimeUnit.NANOSECONDS))
        assertEquals(
            listOf(
                CarLifeService.HU_PROTOCOL_VERSION,
                CarLifeService.HU_STATISTICS,
                CarLifeService.HU_DEVICE_INFO,
                CarLifeService.HU_FEATURE_CONFIG_RESPONSE,
                CarLifeService.HU_AUTHENTICATION_RESULT_ACK,
                CarLifeService.VIDEO_ENCODER_INIT,
            ),
            synchronized(stream.sent) {
                stream.sent
                    .map(CarLifeFrameCodec::decode)
                    .map(CarLifeFrame::serviceType)
                    .filterNot { it == CarLifeService.VIDEO_HEARTBEAT }
            },
        )
        assertEquals(CarLifeVideoEncoderInfo(1280, 720, 30), media.videoInfo)
        assertTrue(synchronized(media.accepted) {
            media.accepted.any { it.serviceType == CarLifeService.VIDEO_DATA }
        })
        assertTrue(session.submit(VehicleInput.MediaNext))
        assertTrue(stream.awaitSent(CarLifeService.TOUCH_HARD_KEY))

        val closeResult = session.closeAndAwait(1_000)

        assertTrue(closeResult.completed)
        assertTrue(observer.ended.await(1, TimeUnit.SECONDS))
        assertTrue(media.closed)
        presentation.close()
    }

    @Test
    fun presentationReattachmentDoesNotReopenOrRestartTheTransport() {
        val stream = BlockingScriptedStream(authenticate = true)
        val opens = AtomicInteger()
        val firstObserver = RecordingObserver()
        val secondObserver = RecordingObserver()
        val session = session(
            stream = stream,
            onOpen = opens::incrementAndGet,
        )
        val first = session.attachPresentation(firstObserver)
        session.start()
        assertTrue(firstObserver.active.await(2, TimeUnit.SECONDS))

        val second = session.attachPresentation(secondObserver)

        assertTrue(secondObserver.active.await(1, TimeUnit.SECONDS))
        assertEquals(1, opens.get())
        assertEquals(CarLifeStatus.PreparingDisplay, secondObserver.statuses.last())
        first.close()
        second.close()
        assertTrue(session.closeAndAwait(1_000).completed)
    }

    @Test
    fun establishedSessionStartsThemeAndGpsWhilePhoneControlsGpsSubscription() {
        val incoming = listOf(
            command(
                CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START,
                hex("080010011800"),
            ),
            command(
                CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_STOP,
                hex("080010011800"),
            ),
        ).map(CarLifeFrameCodec::encode).reduce(ByteArray::plus)
        val gps = RecordingGpsPublisher()
        val theme = RecordingThemePublisher()
        val observer = RecordingObserver()
        val stream = BlockingScriptedStream(incoming, authenticate = true)
        val request = CarLifeLaunchRequest(
            usbDevice = usbDevice(),
            connectionMethod = CarLifeConnectionMethods.USB,
            displaySize = DisplaySize(1920, 720),
            microphoneEnabled = false,
            locationReportingEnabled = true,
            locationSource = com.geekplay.vehicle.location.VehicleLocationSource { null },
        )
        val session = DefaultCarLifeSession(context = org.robolectric.RuntimeEnvironment.getApplication(),
            request = request,
            handshake = CarLifeHandshake(CarLifeHandshakeConfigCompiler.compile(request)),
            openStream = { stream },
            createMedia = { sender, _ -> RecordingMedia(sender) },
            presentationDispatcher = DirectPresentationDispatcher(),
            gpsPublisherFactory = { gps },
            themePublisherFactory = { theme },
        )
        session.attachPresentation(observer)

        session.start()

        assertTrue(observer.active.await(2, TimeUnit.SECONDS))
        assertTrue(gps.reportingChanged.await(2, TimeUnit.SECONDS))
        assertEquals(1, gps.startCount)
        assertEquals(
            listOf(true, false),
            synchronized(gps.reportingChanges) { gps.reportingChanges.toList() },
        )
        assertEquals(1, theme.establishedCount)
        session.updateAppearance(com.geekplay.configuration.HostAppearance.DARK)
        assertEquals(
            listOf(com.geekplay.configuration.HostAppearance.DARK),
            theme.appearanceUpdates,
        )
        assertTrue(session.closeAndAwait(1_000).completed)
        assertEquals(1, gps.closeCount)
        assertEquals(1, theme.closeCount)
    }

    @Test
    fun heartbeatContinuesWhileTheUsbReaderIsWaitingForMoreFrames() {
        val stream = BlockingScriptedStream(
            CarLifeFrameCodec.encode(
                command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, hex("0801")),
            ),
        )
        val session = session(stream)
        session.attachPresentation(RecordingObserver())

        session.start()

        assertTrue(stream.heartbeatSent.await(2, TimeUnit.SECONDS))
        assertEquals(
            listOf(
                CarLifeService.HU_PROTOCOL_VERSION,
                CarLifeService.HU_STATISTICS,
                CarLifeService.VIDEO_HEARTBEAT,
            ),
            synchronized(stream.sent) {
                stream.sent.take(3).map {
                    CarLifeFrameCodec.decode(it).serviceType
                }
            },
        )
        assertTrue(session.closeAndAwait(1_000).completed)
    }

    @Test
    fun closeUnblocksTheReaderAndReleasesMediaAfterTransportClose() {
        val stream = BlockingScriptedStream()
        lateinit var media: RecordingMedia
        val session = session(
            stream = stream,
            createMedia = { sender, _ ->
                RecordingMedia(sender) {
                    assertTrue(stream.closed)
                }.also { media = it }
            },
        )
        session.attachPresentation(RecordingObserver())
        session.start()
        assertTrue(stream.readStarted.await(1, TimeUnit.SECONDS))

        val result = session.closeAndAwait(1_000)

        assertTrue(result.completed)
        assertFalse(result.exceededWarningTimeout)
        assertTrue(stream.closed)
        assertTrue(media.closed)
    }

    @Test
    fun sessionVehicleInputIsDispatchedOffTheCallingThread() {
        val stream = BlockingScriptedStream(authenticate = true)
        val dispatcher = QueuedPresentationDispatcher()
        val observer = RecordingObserver()
        val session = session(
            stream = stream,
            presentationDispatcher = dispatcher,
        )
        session.attachPresentation(observer)
        session.start()
        assertTrue(observer.active.await(2, TimeUnit.SECONDS))

        assertTrue(session.submit(VehicleInput.MediaNext))
        assertFalse(stream.hasSent(CarLifeService.TOUCH_HARD_KEY))

        dispatcher.runNext()

        assertTrue(stream.awaitSent(CarLifeService.TOUCH_HARD_KEY))
        assertTrue(session.closeAndAwait(1_000).completed)
    }

    @Test
    fun pendingTouchMovesCollapseToLatestBeforeGestureEnd() {
        val stream = BlockingScriptedStream()
        val dispatcher = QueuedPresentationDispatcher()
        lateinit var media: RecordingMedia
        val session = session(
            stream = stream,
            createMedia = { sender, _ ->
                RecordingMedia(sender).also { media = it }
            },
            presentationDispatcher = dispatcher,
        )
        val presentation = session.attachPresentation(RecordingObserver())
        session.start()
        assertTrue(stream.readStarted.await(1, TimeUnit.SECONDS))

        assertTrue(presentation.sendTouch(MotionEvent.ACTION_DOWN, 10f, 20f, 100, 100))
        assertTrue(presentation.sendTouch(MotionEvent.ACTION_MOVE, 20f, 30f, 100, 100))
        assertTrue(presentation.sendTouch(MotionEvent.ACTION_MOVE, 30f, 40f, 100, 100))
        assertTrue(presentation.sendTouch(MotionEvent.ACTION_MOVE, 40f, 50f, 100, 100))
        assertTrue(presentation.sendTouch(MotionEvent.ACTION_UP, 40f, 50f, 100, 100))
        assertTrue(presentation.sendTouch(MotionEvent.ACTION_DOWN, 70f, 80f, 100, 100))
        assertTrue(presentation.sendTouch(MotionEvent.ACTION_UP, 70f, 80f, 100, 100))

        repeat(5) { dispatcher.runNext() }

        assertEquals(
            listOf(
                RecordingMedia.Touch(MotionEvent.ACTION_DOWN, 10f, 20f),
                RecordingMedia.Touch(MotionEvent.ACTION_MOVE, 40f, 50f),
                RecordingMedia.Touch(MotionEvent.ACTION_UP, 40f, 50f),
                RecordingMedia.Touch(MotionEvent.ACTION_DOWN, 70f, 80f),
                RecordingMedia.Touch(MotionEvent.ACTION_UP, 70f, 80f),
            ),
            media.touches,
        )
        presentation.close()
        assertTrue(session.closeAndAwait(1_000).completed)
    }

    @Test
    fun incompleteCloseKeepsWaitingForTheSameSessionTeardown() {
        val stream = StubbornStream()
        val session = session(stream)
        session.attachPresentation(RecordingObserver())
        session.start()
        assertTrue(stream.readStarted.await(1, TimeUnit.SECONDS))

        val first = session.closeAndAwait(10)

        assertFalse(first.completed)
        assertTrue(first.exceededWarningTimeout)
        stream.release()
        val second = session.closeAndAwait(1_000)
        assertTrue(second.completed)
    }

    @Test
    fun protocolNegotiationTimeoutClosesAStalledSession() {
        val observer = RecordingObserver()
        val session = session(
            stream = BlockingScriptedStream(),
            protocolTimeoutMillis = 20,
            frameReadTimeoutMillis = 5,
        )
        session.attachPresentation(observer)

        session.start()

        assertTrue(observer.failed.await(1, TimeUnit.SECONDS))
        assertEquals(CarLifeFailureKind.PROTOCOL_TIMEOUT, observer.failures.single().kind)
        assertTrue(session.closeAndAwait(1_000).completed)
    }

    @Test
    fun protocolTimeoutReportsStateExpectedFramesAndLastFrame() {
        val trace = mutableListOf<String>()
        val stream = BlockingScriptedStream(
            CarLifeFrameCodec.encode(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1))),
            CarLifeFrameCodec.encode(command(CarLifeService.MOBILE_DEVICE_INFO, CarLifeProtoCodec.encode(CarLifeTestPhone().info))),
        )
        val observer = RecordingObserver()
        val session = session(
            stream = stream,
            protocolTimeoutMillis = 50,
            frameReadTimeoutMillis = 5,
            trace = { synchronized(trace) { trace += it } },
        )
        session.attachPresentation(observer)

        session.start()

        assertTrue(observer.failed.await(1, TimeUnit.SECONDS))
        val failure = observer.failures.single()
        assertEquals(CarLifeFailureKind.PROTOCOL_TIMEOUT, failure.kind)
        assertTrue(failure.detail.orEmpty().contains("WAITING_FOR_AUTHENTICATION"))
        assertTrue(failure.detail.orEmpty().contains("MOBILE_AUTHENTICATION_RESULT"))
        assertTrue(failure.detail.orEmpty().contains("MOBILE_DEVICE_INFO"))
        assertTrue(failure.detail.orEmpty().contains("HU_DEVICE_INFO"))
        val text = synchronized(trace) { trace.joinToString("\n") }
        assertTrue(text.contains("[RX] 0x10002 PROTOCOL_VERSION_MATCH_STATUS"))
        assertTrue(text.contains("[RX] 0x10004 MOBILE_DEVICE_INFO"))
        assertTrue(text.contains("[TX] 0x18003 HU_DEVICE_INFO"))
        assertTrue(text.contains("[TIMEOUT]"))
        assertTrue(text.contains("[DIAGNOSIS] phone did not send MOBILE_AUTHENTICATION_RESULT"))
        assertTrue(session.closeAndAwait(1_000).completed)
    }

    @Test
    fun sessionConnectsLegacyPhone() {
        val trace = mutableListOf<String>()
        val stream = BlockingScriptedStream(
            authenticate = true,
        )
        val observer = RecordingObserver()
        val session = session(
            stream = stream,
            trace = { synchronized(trace) { trace += it } },
        )
        session.attachPresentation(observer)

        session.start()

        assertTrue(observer.active.await(2, TimeUnit.SECONDS))
        assertTrue(stream.awaitSent(CarLifeService.VIDEO_ENCODER_INIT))
        val text = synchronized(trace) { trace.joinToString("\n") }
        assertTrue(text.contains("[AUTH] established"))
        assertTrue(text.contains("HU_DEVICE_INFO"))
        assertTrue(session.closeAndAwait(1_000).completed)
    }

    @Test
    fun firstVideoTimeoutClosesAnAuthenticatedSession() {
        val observer = RecordingObserver()
        val session = session(
            stream = BlockingScriptedStream(authenticate = true),
            mediaStartTimeoutMillis = 20,
            frameReadTimeoutMillis = 5,
        )
        session.attachPresentation(observer)

        session.start()

        assertTrue(observer.failed.await(1, TimeUnit.SECONDS))
        assertEquals(CarLifeFailureKind.MEDIA_START_FAILED, observer.failures.single().kind)
        assertTrue(session.closeAndAwait(1_000).completed)
    }

    @Test
    fun wirelessConnectionFailurePreservesThePlatformBackendFact() {
        val observer = RecordingObserver()
        val endpoint = object : CarLifeWirelessEndpointProvider {
            override fun awaitPhoneAddress(
                onStatus: (CarLifeStatus) -> Unit,
            ): String = error("unused")

            override fun close() = Unit
        }
        val request = CarLifeLaunchRequest(
            connectionMethod = CarLifeConnectionMethods.WIFI_DIRECT,
            displaySize = DisplaySize(1_920, 720),
            microphoneEnabled = false,
            wirelessEndpointProvider = endpoint,
        )
        val session = DefaultCarLifeSession(context = org.robolectric.RuntimeEnvironment.getApplication(),
            request = request,
            handshake = CarLifeHandshake(CarLifeHandshakeConfigCompiler.compile(request)),
            openStream = { error("unused") },
            openTransport = {
                throw CarLifeConnectionException(
                    failureKind = CarLifeFailureKind.WIRELESS_BOOTSTRAP_FAILED,
                    message = "platform SPP failed",
                    wirelessBackend = WirelessBluetoothBackendType.PLATFORM_SPP,
                )
            },
            createMedia = { sender, _ -> RecordingMedia(sender) },
            presentationDispatcher = DirectPresentationDispatcher(),
        )
        session.attachPresentation(observer)

        session.start()

        assertTrue(observer.failed.await(1, TimeUnit.SECONDS))
        assertEquals(
            WirelessBluetoothBackendType.PLATFORM_SPP,
            observer.failures.single().wirelessBackend,
        )
        assertTrue(session.closeAndAwait(1_000).completed)
    }

    private fun session(
        stream: BlockingDuplexByteStream,
        onOpen: () -> Unit = {},
        protocolTimeoutMillis: Long = DefaultCarLifeSession.PROTOCOL_TIMEOUT_MILLIS,
        mediaStartTimeoutMillis: Long = DefaultCarLifeSession.MEDIA_START_TIMEOUT_MILLIS,
        frameReadTimeoutMillis: Long = DefaultCarLifeSession.FRAME_READ_TIMEOUT_MILLIS,
        presentationDispatcher: CarLifePresentationDispatcher =
            DirectPresentationDispatcher(),
        gpsPublisherFactory: (CarLifeFrameSender) -> CarLifeGpsPublisher =
            { NoOpCarLifeGpsPublisher },
        themePublisherFactory: (CarLifeFrameSender) -> CarLifeThemePublisher =
            { NoOpCarLifeThemePublisher },
        createMedia: (CarLifeFrameSender, CarLifeVideoEncoderInfo) -> CarLifeSessionMedia =
            { sender, _ -> RecordingMedia(sender) },
        watchUsbDevice: ((onDetach: () -> Unit) -> java.io.Closeable)? = null,
        trace: (String) -> Unit = {},
    ): DefaultCarLifeSession {
        val request = CarLifeLaunchRequest(
            usbDevice = usbDevice(),
            connectionMethod = CarLifeConnectionMethods.USB,
            displaySize = DisplaySize(1920, 720),
            microphoneEnabled = false,
        )
        return DefaultCarLifeSession(context = org.robolectric.RuntimeEnvironment.getApplication(),
            request = request,
            handshake = CarLifeHandshake(CarLifeHandshakeConfigCompiler.compile(request)),
            openStream = {
                onOpen()
                stream
            },
            createMedia = createMedia,
            protocolTimeoutMillis = protocolTimeoutMillis,
            mediaStartTimeoutMillis = mediaStartTimeoutMillis,
            frameReadTimeoutMillis = frameReadTimeoutMillis,
            presentationDispatcher = presentationDispatcher,
            gpsPublisherFactory = gpsPublisherFactory,
            themePublisherFactory = themePublisherFactory,
            watchUsbDevice = watchUsbDevice,
            traceSink = trace,
        )
    }

    private fun command(serviceType: Int, payload: ByteArray): CarLifeFrame =
        CarLifeFrame(
            channel = CarLifeChannel.COMMAND,
            serviceType = serviceType,
            payload = payload,
        )

    private fun usbDevice(): UsbDevice =
        Shadow.newInstanceOf(UsbDevice::class.java).also { device ->
            ReflectionHelpers.setField(device, "mName", "test-accessory")
            ReflectionHelpers.setField(device, "mVendorId", 0x18d1)
            ReflectionHelpers.setField(device, "mProductId", 0x2d00)
        }

    private class RecordingObserver : CarLifeSessionObserver {
        val active = CountDownLatch(1)
        val running = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val failed = CountDownLatch(1)
        val hostUiRequested = CountDownLatch(1)
        val statuses = mutableListOf<CarLifeStatus>()
        val failures = mutableListOf<CarLifeFailure>()
        var hostUiRequests = 0

        override fun onSessionActive() {
            active.countDown()
        }

        override fun onSessionEnded() {
            ended.countDown()
        }

        override fun onStatus(status: CarLifeStatus) {
            synchronized(statuses) {
                statuses += status
            }
            if (status == CarLifeStatus.Running) running.countDown()
        }

        override fun onTransportError(error: CarLifeFailure) {
            synchronized(failures) {
                failures += error
            }
            failed.countDown()
        }

        override fun onHostUiRequested() {
            hostUiRequests += 1
            hostUiRequested.countDown()
        }
    }

    private class RecordingGpsPublisher : CarLifeGpsPublisher {
        var startCount = 0
        var closeCount = 0
        val reportingChanges = mutableListOf<Boolean>()
        val reportingChanged = CountDownLatch(2)

        override fun start() {
            startCount += 1
        }

        override fun setReportingEnabled(enabled: Boolean) {
            synchronized(reportingChanges) {
                reportingChanges += enabled
            }
            reportingChanged.countDown()
        }

        override fun close() {
            closeCount += 1
        }
    }

    private class RecordingThemePublisher : CarLifeThemePublisher {
        var establishedCount = 0
        var closeCount = 0
        val appearanceUpdates = mutableListOf<com.geekplay.configuration.HostAppearance>()

        override fun onEstablished() {
            establishedCount += 1
        }

        override fun updateAppearance(
            appearance: com.geekplay.configuration.HostAppearance,
        ) {
            appearanceUpdates += appearance
        }

        override fun close() {
            closeCount += 1
        }
    }

    private class RecordingMedia(
        private val sender: CarLifeFrameSender,
        private val onClose: () -> Unit = {},
    ) : CarLifeSessionMedia {
        val metricUpdates = mutableListOf<com.geekplay.media.MediaMetricsMonitor?>()
        val audioOutputUpdates = mutableListOf<com.geekplay.vehicle.audio.AudioOutputSettings>()
        override fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean = audioOutputUpdates.add(settings)
        override fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) { metricUpdates += monitor }
        val accepted = mutableListOf<CarLifeFrame>()
        val firstVideoAccepted = CountDownLatch(1)
        val touches = mutableListOf<Touch>()
        var videoInfo: CarLifeVideoEncoderInfo? = null
        var closed = false

        override fun accept(frame: CarLifeFrame) {
            synchronized(accepted) {
                accepted += frame
            }
            if (frame.channel == CarLifeChannel.VIDEO && frame.serviceType == CarLifeService.VIDEO_DATA) {
                firstVideoAccepted.countDown()
            }
        }

        override fun onVideoInitialized(videoInfo: CarLifeVideoEncoderInfo) {
            this.videoInfo = videoInfo
        }

        override fun attachSurface(surface: android.view.Surface) = Unit

        override fun detachSurface(surface: android.view.Surface) = Unit

        override fun sendTouch(
            action: Int,
            viewX: Float,
            viewY: Float,
            viewWidth: Int,
            viewHeight: Int,
        ): Boolean {
            touches += Touch(action, viewX, viewY)
            return true
        }

        override fun sendHardKey(keyCode: Int): Boolean =
            sender.send(
                CarLifeFrame(
                    channel = CarLifeChannel.TOUCH,
                    serviceType = CarLifeService.TOUCH_HARD_KEY,
                    payload = CarLifeProtoCodec.encode(CarLifeHardKey(keyCode)),
                ),
            )

        override fun close() {
            onClose()
            closed = true
        }

        data class Touch(
            val action: Int,
            val x: Float,
            val y: Float,
        )
    }

    private class BlockingScriptedStream(
        vararg chunks: ByteArray,
        authenticate: Boolean = false,
        phonePeer: CarLifeTestPhone? = null,
    ) : BlockingDuplexByteStream {
        private val phone = phonePeer ?: if (authenticate) CarLifeTestPhone() else null
        private val deferred = chunks.toList()
        private var applicationFramesSent = false
        private val incoming = ArrayDeque(if (authenticate) emptyList() else chunks.toList())
        private val releaseRead = CountDownLatch(1)
        val readStarted = CountDownLatch(1)
        val heartbeatSent = CountDownLatch(1)
        val sent = mutableListOf<ByteArray>()

        @Volatile
        var closed = false
            private set

        override fun send(data: ByteArray) {
            synchronized(sent) {
                sent += data.copyOf()
            }
            val frame = CarLifeFrameCodec.decode(data)
            phone?.let { peer ->
                val replies = peer.respond(frame).map(CarLifeFrameCodec::encode)
                synchronized(incoming) {
                    incoming.addAll(replies)
                    if (peer.videoRequested && !applicationFramesSent) {
                        applicationFramesSent = true
                        val raw = deferred.fold(ByteArray(0)) { a, b -> a + b }
                        var offset = 0
                        while (offset < raw.size) {
                            val size = java.nio.ByteBuffer.wrap(raw, offset + 4, 4).int
                            incoming.addLast(
                                raw.copyOfRange(offset, offset + 8 + size),
                            )
                            offset += 8 + size
                        }
                    }
                }
            }
            if (
                frame.serviceType ==
                CarLifeService.VIDEO_HEARTBEAT
            ) {
                heartbeatSent.countDown()
            }
        }

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            val next = synchronized(incoming) { incoming.pollFirst() }
            if (next != null) {
                if (next.size <= maxBytes) return next
                synchronized(incoming) {
                    incoming.addFirst(next.copyOfRange(maxBytes, next.size))
                }
                return next.copyOf(maxBytes)
            }
            readStarted.countDown()
            releaseRead.await(timeoutMillis, TimeUnit.MILLISECONDS)
            return if (closed) ByteArray(0) else null
        }

        override fun close() {
            closed = true
            releaseRead.countDown()
        }

        fun hasSent(serviceType: Int): Boolean = synchronized(sent) {
            sent.any { CarLifeFrameCodec.decode(it).serviceType == serviceType }
        }

        fun awaitSent(serviceType: Int): Boolean {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
            while (!hasSent(serviceType) && System.nanoTime() < deadline) {
                Thread.sleep(5)
            }
            return hasSent(serviceType)
        }
    }

    private class StubbornStream : BlockingDuplexByteStream {
        private val releaseRead = CountDownLatch(1)
        val readStarted = CountDownLatch(1)

        override fun send(data: ByteArray) = Unit

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            readStarted.countDown()
            while (releaseRead.count > 0) {
                try {
                    releaseRead.await()
                } catch (_: InterruptedException) {
                    // Simulate a platform read that does not honor interruption or close promptly.
                }
            }
            return ByteArray(0)
        }

        override fun close() = Unit

        fun release() {
            releaseRead.countDown()
        }
    }

    private class DirectPresentationDispatcher : CarLifePresentationDispatcher {
        override fun dispatch(command: () -> Unit): Boolean {
            command()
            return true
        }

        override fun close() = Unit
    }

    private class QueuedPresentationDispatcher : CarLifePresentationDispatcher {
        private val commands = ArrayDeque<() -> Unit>()
        private var closed = false

        override fun dispatch(command: () -> Unit): Boolean {
            if (closed) return false
            commands += command
            return true
        }

        override fun close() {
            closed = true
            commands.clear()
        }

        fun runNext() {
            commands.removeFirst().invoke()
        }
    }

    private companion object {
        fun hex(value: String): ByteArray =
            value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
