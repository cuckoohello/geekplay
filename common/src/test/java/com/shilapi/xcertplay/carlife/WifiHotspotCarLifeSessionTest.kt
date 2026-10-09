package com.shilapi.xcertplay.carlife

import android.app.Activity
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.CarPlayThemeMode
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class WifiHotspotCarLifeSessionTest {
    private val activity: Activity =
        Robolectric.buildActivity(Activity::class.java).setup().get()
    private val listener = RecordingListener()
    private val commandStream = ScriptedStream()
    private val videoStream = ScriptedStream()
    private val audioStream = ScriptedStream()
    private val audioTtsStream = ScriptedStream()
    private val audioVrStream = ScriptedStream()
    private val touchStream = ScriptedStream()
    private val dataStream = ScriptedStream()
    private val socketFactory = FakeHotspotSocketFactory(
        udp = FakeUdpSocket(payload = "CarlifeHost", from = "192.168.50.196"),
        connections = mapOf(
            7240 to commandStream,
            8240 to videoStream,
            9240 to audioStream,
            9241 to audioTtsStream,
            9242 to audioVrStream,
            9340 to touchStream,
            9440 to dataStream,
        ),
    )

    @Before
    fun setUp() {
        AirPlayPersistence.saveCarPlayThemeMode(activity, CarPlayThemeMode.LIGHT)
    }

    @After
    fun tearDown() {
        commandStream.close()
    }

    @Test
    fun completesHandshakeAndReportsFirstVideoPacket() {
        val handshake = CarLifeHandshake(SAMPLE_HANDSHAKE_CONFIG)
        val gpsPublisherFactory = TestCarLifeGpsPublisherFactory()
        val session = WifiHotspotCarLifeSession(
            activity = activity,
            listener = listener,
            handshake = handshake,
            socketFactory = socketFactory,
            projectionFactory = TestCarLifeProjectionFactory,
            gpsPublisherFactory = gpsPublisherFactory,
        )

        session.start()
        listener.awaitAttached()

        awaitRequest(commandStream, CarLifeService.HU_PROTOCOL_VERSION)
        commandStream.enqueue(
            CarLifeHotspotFrameCodec.encode(
                CarLifeService.PROTOCOL_VERSION_MATCH_STATUS,
                protoVarInt(1, 1),
            ),
        )
        awaitRequest(commandStream, CarLifeService.HU_STATISTICS)

        commandStream.enqueue(
            CarLifeHotspotFrameCodec.encode(
                CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST,
                protoVarInt(1, 0),
            ),
        )
        awaitRequest(commandStream, CarLifeService.HU_FEATURE_CONFIG_RESPONSE)
        commandStream.enqueue(
            CarLifeHotspotFrameCodec.encode(CarLifeService.MOBILE_DEVICE_INFO, ByteArray(0)),
        )
        awaitRequest(commandStream, CarLifeService.HU_DEVICE_INFO)
        commandStream.enqueue(
            CarLifeHotspotFrameCodec.encode(
                CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_REQUEST,
                ByteArray(0),
            ),
        )
        awaitRequest(commandStream, CarLifeService.HU_CAR_DATA_SUBSCRIBE_RESPONSE)
        commandStream.enqueue(
            CarLifeHotspotFrameCodec.encode(
                CarLifeService.MOBILE_AUTHENTICATION_RESULT,
                protoVarInt(1, 1),
            ),
        )
        awaitRequest(commandStream, CarLifeService.HU_AUTHENTICATION_RESULT_ACK)
        awaitRequest(commandStream, CarLifeService.VIDEO_ENCODER_INIT)
        val themeFrame = CarLifeHotspotFrameCodec.decode(commandStream.awaitSent())
        assertEquals(CarLifeService.HU_THEME_CHANGE, themeFrame.serviceType)
        assertArrayEquals(byteArrayOf(0x08, 0x00), themeFrame.payload)
        listener.awaitEstablished()
        awaitRequest(commandStream, CarLifeService.CARLIFE_DATA_SUBSCRIBE)
        commandStream.enqueue(
            CarLifeHotspotFrameCodec.encode(
                CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START,
                hex("080010011800"),
            ),
        )
        awaitRequest(commandStream, CarLifeService.CAR_GPS)
        assertEquals(1, gpsPublisherFactory.publisher.startCount)
        assertEquals(listOf(true), gpsPublisherFactory.publisher.reportingChanges)
        commandStream.enqueue(
            CarLifeHotspotFrameCodec.encode(
                CarLifeService.VIDEO_ENCODER_INIT_DONE,
                encodeVideoInit(1280, 720, 30),
            ),
        )

        awaitRequest(commandStream, CarLifeService.VIDEO_ENCODER_START)
        commandStream.enqueue(
            CarLifeHotspotFrameCodec.encode(
                CarLifeService.CARLIFE_DATA_SUBSCRIBE_DONE,
                hex("0801120408001001"),
            ),
        )
        awaitRequest(commandStream, CarLifeService.CARLIFE_DATA_SUBSCRIBE_START)

        videoStream.enqueue(
            CarLifeFrameCodec.encodeBody(
                CarLifeFrame(
                    channel = CarLifeChannel.VIDEO,
                    serviceType = CarLifeService.VIDEO_DATA,
                    payload = byteArrayOf(0, 0, 0, 1, 0x41),
                ),
            ),
        )
        listener.awaitFirstVideoPacket()
        session.close()
        assertEquals(1, gpsPublisherFactory.publisher.closeCount)
        awaitRequest(commandStream, CarLifeService.CARLIFE_DATA_SUBSCRIBE_STOP)
    }

    @Test
    fun exposesProjectionView() {
        val handshake = CarLifeHandshake(SAMPLE_HANDSHAKE_CONFIG)
        val socketFactory = FakeHotspotSocketFactory(
            udp = FakeUdpSocket(payload = "CarlifeHost", from = "192.168.50.196"),
            connections = emptyMap(),
        )
        val session = WifiHotspotCarLifeSession(
            activity = activity,
            listener = listener,
            handshake = handshake,
            socketFactory = socketFactory,
            projectionFactory = TestCarLifeProjectionFactory,
        )
        assertEquals(android.graphics.Color.BLACK, (session.projectionView.background as? android.graphics.drawable.ColorDrawable)?.color)
        session.close()
    }

    @Test
    fun hardKeyIsWrittenAsFramedTouchChannelMessage() {
        val session = WifiHotspotCarLifeSession(
            activity = activity,
            listener = listener,
            handshake = CarLifeHandshake(SAMPLE_HANDSHAKE_CONFIG),
            socketFactory = socketFactory,
            projectionFactory = TestCarLifeProjectionFactory,
        )

        session.start()
        listener.awaitAttached()
        assertTrue(socketFactory.awaitAttempts(9340, 1))
        assertTrue(session.sendHardKey(CarLifeHardKeyCode.NEXT_TRACK))

        val frame = CarLifeFrameCodec.decodeBody(
            CarLifeChannel.TOUCH,
            touchStream.awaitSent(),
        )
        assertEquals(CarLifeService.TOUCH_HARD_KEY, frame.serviceType)
        assertArrayEquals(byteArrayOf(0x08, 0x10), frame.payload)
        session.close()
    }

    @Test
    fun explicitIpModeSkipsUdpDiscoveryAndUsesAttachedPhoneAddress() {
        val session = WifiHotspotCarLifeSession(
            activity = activity,
            listener = listener,
            handshake = CarLifeHandshake(SAMPLE_HANDSHAKE_CONFIG),
            discoveryMode = CarLifeWifiDiscoveryMode.EXPLICIT_IP,
            socketFactory = socketFactory,
            projectionFactory = TestCarLifeProjectionFactory,
        )

        session.start()
        session.attachWireless("192.168.49.2")
        listener.awaitAttached()

        awaitRequest(commandStream, CarLifeService.HU_PROTOCOL_VERSION)
        assertEquals(0, socketFactory.udpOpenCount)
        assertTrue(socketFactory.connectedHosts.all { it == "192.168.49.2" })
        session.close()
    }

    @Test
    fun udpDiscoveryUsesSourceAddressWithoutRequiringFixedPayload() {
        val vendorPayloadFactory = FakeHotspotSocketFactory(
            udp = FakeUdpSocket(payload = "vendor-specific-probe", from = "192.168.50.77"),
            connections = socketFactory.connections,
        )
        val session = WifiHotspotCarLifeSession(
            activity = activity,
            listener = listener,
            handshake = CarLifeHandshake(SAMPLE_HANDSHAKE_CONFIG),
            socketFactory = vendorPayloadFactory,
            projectionFactory = TestCarLifeProjectionFactory,
        )

        session.start()
        listener.awaitAttached()
        awaitRequest(commandStream, CarLifeService.HU_PROTOCOL_VERSION)

        assertTrue(vendorPayloadFactory.connectedHosts.all { it == "192.168.50.77" })
        session.close()
    }

    @Test
    fun waitsForAllSevenTcpChannelsBeforeAttachingAndStartingHandshake() {
        val dataChannelGate = CountDownLatch(1)
        val gatedFactory = FakeHotspotSocketFactory(
            udp = FakeUdpSocket(payload = "CarlifeHost", from = "192.168.50.196"),
            connections = socketFactory.connections,
            connectionGates = mapOf(9440 to dataChannelGate),
        )
        val session = WifiHotspotCarLifeSession(
            activity = activity,
            listener = listener,
            handshake = CarLifeHandshake(SAMPLE_HANDSHAKE_CONFIG),
            discoveryMode = CarLifeWifiDiscoveryMode.EXPLICIT_IP,
            socketFactory = gatedFactory,
            projectionFactory = TestCarLifeProjectionFactory,
        )

        session.attachWireless("192.168.49.2")
        session.start()
        assertTrue(gatedFactory.awaitAttempts(9440, 1))
        assertFalse(listener.isAttached())
        assertEquals(null, commandStream.pollSent(100))

        dataChannelGate.countDown()
        listener.awaitAttached()
        awaitRequest(commandStream, CarLifeService.HU_PROTOCOL_VERSION)
        session.close()
    }

    @Test
    fun heartbeatContinuesWhileCommandReadIsBlocked() {
        val session = WifiHotspotCarLifeSession(
            activity = activity,
            listener = listener,
            handshake = CarLifeHandshake(SAMPLE_HANDSHAKE_CONFIG),
            discoveryMode = CarLifeWifiDiscoveryMode.EXPLICIT_IP,
            socketFactory = socketFactory,
            projectionFactory = TestCarLifeProjectionFactory,
            protocolTiming = WifiCarLifeProtocolTiming(
                heartbeatInitialDelayMillis = 10,
                heartbeatIntervalMillis = 50,
                watchdogTimeoutMillis = 2_000,
                watchdogCheckIntervalMillis = 100,
            ),
        )

        session.attachWireless("192.168.49.2")
        session.start()
        listener.awaitAttached()
        awaitRequest(commandStream, CarLifeService.HU_PROTOCOL_VERSION)
        commandStream.enqueue(
            CarLifeHotspotFrameCodec.encode(
                CarLifeService.PROTOCOL_VERSION_MATCH_STATUS,
                protoVarInt(1, 1),
            ),
        )
        awaitRequest(commandStream, CarLifeService.HU_STATISTICS)

        val heartbeat = CarLifeFrameCodec.decodeBody(
            CarLifeChannel.VIDEO,
            videoStream.awaitSent(),
        )
        assertEquals(CarLifeService.VIDEO_HEARTBEAT, heartbeat.serviceType)
        session.close()
    }

    @Test
    fun fiveSecondProtocolWatchdogStopsSessionWithoutInboundFrames() {
        val failureListener = FailureRecordingListener()
        val session = WifiHotspotCarLifeSession(
            activity = activity,
            listener = failureListener,
            handshake = CarLifeHandshake(SAMPLE_HANDSHAKE_CONFIG),
            discoveryMode = CarLifeWifiDiscoveryMode.EXPLICIT_IP,
            socketFactory = socketFactory,
            projectionFactory = TestCarLifeProjectionFactory,
            protocolTiming = WifiCarLifeProtocolTiming(
                heartbeatInitialDelayMillis = 10,
                heartbeatIntervalMillis = 50,
                watchdogTimeoutMillis = 150,
                watchdogCheckIntervalMillis = 20,
            ),
        )

        session.attachWireless("192.168.49.2")
        session.start()
        awaitRequest(commandStream, CarLifeService.HU_PROTOCOL_VERSION)
        commandStream.enqueue(
            CarLifeHotspotFrameCodec.encode(
                CarLifeService.PROTOCOL_VERSION_MATCH_STATUS,
                protoVarInt(1, 1),
            ),
        )
        awaitRequest(commandStream, CarLifeService.HU_STATISTICS)

        assertTrue(failureListener.awaitFailure())
        assertTrue(failureListener.error is java.net.SocketTimeoutException)
        session.close()
    }

    @Test
    fun requiredSecondaryChannelRetriesUntilPhoneListenerIsReady() {
        val retryingFactory = FakeHotspotSocketFactory(
            udp = FakeUdpSocket(payload = "CarlifeHost", from = "192.168.50.196"),
            connections = socketFactory.connections,
            failuresBeforeSuccess = mutableMapOf(8240 to 2),
        )
        val session = WifiHotspotCarLifeSession(
            activity = activity,
            listener = listener,
            handshake = CarLifeHandshake(SAMPLE_HANDSHAKE_CONFIG),
            discoveryMode = CarLifeWifiDiscoveryMode.EXPLICIT_IP,
            socketFactory = retryingFactory,
            projectionFactory = TestCarLifeProjectionFactory,
        )

        session.attachWireless("192.168.49.2")
        session.start()
        awaitRequest(commandStream, CarLifeService.HU_PROTOCOL_VERSION)
        assertTrue(retryingFactory.awaitAttempts(8240, 3))
        session.close()
    }

    @Test
    fun missingRequiredSecondaryChannelReportsRuntimeFailure() {
        val failureListener = FailureRecordingListener()
        val missingVideo = FakeHotspotSocketFactory(
            udp = FakeUdpSocket(payload = "CarlifeHost", from = "192.168.50.196"),
            connections = socketFactory.connections - 8240,
        )
        val session = WifiHotspotCarLifeSession(
            activity = activity,
            listener = failureListener,
            handshake = CarLifeHandshake(SAMPLE_HANDSHAKE_CONFIG),
            discoveryMode = CarLifeWifiDiscoveryMode.EXPLICIT_IP,
            socketFactory = missingVideo,
            projectionFactory = TestCarLifeProjectionFactory,
        )

        session.attachWireless("192.168.49.2")
        session.start()

        assertTrue(failureListener.awaitFailure())
        assertTrue(missingVideo.connectionAttempts(8240) >= 6)
        assertEquals(null, commandStream.pollSent(100))
        session.close()
    }

    private fun awaitRequest(stream: ScriptedStream, expectedService: Int) {
        val packet = stream.awaitSent()
        val frame = CarLifeHotspotFrameCodec.decode(packet)
        assertEquals("service $expectedService", expectedService, frame.serviceType)
    }

    private companion object {
        val SAMPLE_HANDSHAKE_CONFIG = CarLifeHandshakeConfig(
            statistics = CarLifeStatisticsInfo(
                cuid = "12345678",
                versionName = "0.0.0",
                versionCode = 1,
                channel = "20352101",
                connectCount = 0,
                connectSuccessCount = 0,
                connectTimeMillis = 0,
            ),
            deviceInfo = CarLifeDeviceInfo(os = "linux", model = "test"),
            videoEncoderInfo = CarLifeVideoEncoderInfo(1280, 720, 30),
            featureConfig = CarLifeFeatureConfigList(
                listOf(CarLifeFeatureConfig("CONNECT_TYPE", 5)),
            ),
            vehicleInfo = CarLifeVehicleInfoList(
                listOf(CarLifeVehicleInfo(CarLifeVehicleModule.GPS, supportFlag = 1)),
            ),
        )

        fun protoVarInt(fieldNumber: Int, value: Int): ByteArray {
            require(value >= 0)
            val tag = ((fieldNumber shl 3) or 0).toByte()
            val encoded = encodeVarint(value.toLong())
            return byteArrayOf(tag) + encoded
        }

        fun encodeVarint(value: Long): ByteArray {
            require(value >= 0)
            val out = java.io.ByteArrayOutputStream()
            var remaining = value
            while (remaining and (-0x80L) != 0L) {
                out.write(((remaining and 0x7f) or 0x80).toInt())
                remaining = remaining ushr 7
            }
            out.write(remaining.toInt())
            return out.toByteArray()
        }

        fun encodeVideoInit(width: Int, height: Int, frameRate: Int): ByteArray =
            protoVarInt(1, width) + protoVarInt(2, height) + protoVarInt(3, frameRate)

        fun hex(value: String): ByteArray =
            value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}

private class FakeHotspotSocketFactory(
    private val udp: FakeUdpSocket,
    val connections: Map<Int, BlockingDuplexByteStream>,
    private val failuresBeforeSuccess: MutableMap<Int, Int> = mutableMapOf(),
    private val connectionGates: Map<Int, CountDownLatch> = emptyMap(),
) : HotspotSocketFactory {
    @Volatile var udpOpenCount = 0
    val connectedHosts = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val attempts = mutableMapOf<Int, Int>()

    override fun openUdpBroadcastListener(port: Int): DatagramSocket {
        udpOpenCount++
        return udp.datagramSocket()
    }

    override fun connect(
        host: String,
        port: Int,
        connectTimeoutMillis: Long,
    ): BlockingDuplexByteStream {
        connectedHosts += host
        synchronized(this) {
            attempts[port] = attempts.getOrDefault(port, 0) + 1
            val remainingFailures = failuresBeforeSuccess.getOrDefault(port, 0)
            if (remainingFailures > 0) {
                failuresBeforeSuccess[port] = remainingFailures - 1
                throw java.io.IOException("Listener not ready on $port")
            }
        }
        connectionGates[port]?.let { gate ->
            if (!gate.await(5, TimeUnit.SECONDS)) {
                throw java.io.IOException("Timed out waiting to connect port $port")
            }
        }
        return connections[port]
            ?: throw java.io.IOException("Unmocked hotspot port $port")
    }

    fun connectionAttempts(port: Int): Int = synchronized(this) {
        attempts.getOrDefault(port, 0)
    }

    fun awaitAttempts(port: Int, expected: Int): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (connectionAttempts(port) < expected && System.nanoTime() < deadline) {
            Thread.sleep(10)
        }
        return connectionAttempts(port) >= expected
    }
}

private class FakeUdpSocket(payload: String, from: String) {
    private val packetBytes = payload.toByteArray(Charsets.US_ASCII)
    private val fromAddress = InetAddress.getByName(from)
    private val delivered = java.util.concurrent.atomic.AtomicBoolean(false)

    fun datagramSocket(): DatagramSocket {
        val socket = object : DatagramSocket(null as java.net.SocketAddress?) {
            override fun receive(p: DatagramPacket) {
                if (delivered.compareAndSet(false, true)) {
                    System.arraycopy(packetBytes, 0, p.data, 0, packetBytes.size)
                    p.length = packetBytes.size
                    p.address = fromAddress
                    p.port = 42123
                    return
                }
                try {
                    Thread.sleep(soTimeout.toLong().coerceAtLeast(10L))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                throw java.net.SocketTimeoutException("no more packets")
            }
        }
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(0))
        return socket
    }
}

private class ScriptedStream : BlockingDuplexByteStream {
    private val outgoing = java.util.concurrent.LinkedBlockingDeque<ByteArray>()
    private val incoming = ArrayDeque<ByteArray>()
    private val recvGate = Object()
    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun send(data: ByteArray) {
        outgoing.put(data)
    }

    override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
        synchronized(recvGate) {
            val deadlineNanos = System.nanoTime() +
                TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            while (incoming.isEmpty()) {
                if (closed.get()) return ByteArray(0)
                val remaining = deadlineNanos - System.nanoTime()
                if (remaining <= 0) return null
                val millis = TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1L)
                recvGate.wait(millis)
            }
            val next = incoming.removeFirst()
            if (next.size <= maxBytes) return next
            incoming.addFirst(next.copyOfRange(maxBytes, next.size))
            return next.copyOf(maxBytes)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(recvGate) { recvGate.notifyAll() }
    }

    fun enqueue(data: ByteArray) {
        synchronized(recvGate) {
            incoming.add(data)
            recvGate.notifyAll()
        }
    }

    fun awaitSent(): ByteArray =
        outgoing.pollFirst(10, TimeUnit.SECONDS)
            ?: error("Timed out waiting for a frame to be sent")

    fun pollSent(timeoutMillis: Long): ByteArray? =
        outgoing.pollFirst(timeoutMillis, TimeUnit.MILLISECONDS)
}

private class RecordingListener : CarLifeSessionListener {
    private val attached = CountDownLatch(1)
    private val established = CountDownLatch(1)
    private val firstVideo = CountDownLatch(1)

    override fun onAttached() { attached.countDown() }
    override fun onProgress(progressPercent: Int) = Unit
    override fun onEstablished() { established.countDown() }
    override fun onFirstVideoPacket() { firstVideo.countDown() }
    override fun onDetached() = Unit
    override fun onAuthenticationFailed() = Unit
    override fun onVersionUnsupported() = Unit
    override fun onRuntimeFailure(error: Throwable) {
        throw AssertionError("unexpected runtime failure", error)
    }

    fun awaitAttached() {
        assertTrue("onAttached", attached.await(10, TimeUnit.SECONDS))
    }
    fun awaitEstablished() {
        assertTrue("onEstablished", established.await(10, TimeUnit.SECONDS))
    }
    fun awaitFirstVideoPacket() {
        assertTrue("onFirstVideoPacket", firstVideo.await(10, TimeUnit.SECONDS))
    }

    fun isAttached(): Boolean = attached.count == 0L
}

private class FailureRecordingListener : CarLifeSessionListener {
    private val failure = CountDownLatch(1)
    @Volatile var error: Throwable? = null

    override fun onAttached() = Unit
    override fun onProgress(progressPercent: Int) = Unit
    override fun onEstablished() = Unit
    override fun onFirstVideoPacket() = Unit
    override fun onDetached() = Unit
    override fun onAuthenticationFailed() = Unit
    override fun onVersionUnsupported() = Unit
    override fun onRuntimeFailure(error: Throwable) {
        this.error = error
        failure.countDown()
    }

    fun awaitFailure(): Boolean = failure.await(10, TimeUnit.SECONDS)
}
