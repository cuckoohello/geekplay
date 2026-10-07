package com.shilapi.xcertplay.carlife

import android.app.Activity
import android.graphics.Color
import android.util.Log
import android.view.View
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.EOFException
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Head-unit CarLife session over Wi-Fi.
 *
 * In hotspot mode the phone endpoint comes from its `CarlifeHost` UDP :7999
 * broadcast. In Wi-Fi Direct mode the Bluetooth bootstrap supplies the same
 * endpoint through [attachWireless]. The phone then listens on seven TCP
 * channels (7240 COMMAND, 8240 VIDEO, 9240 AUDIO, 9241 AUDIO_TTS,
 * 9242 AUDIO_VR, 9340 TOUCH, 9440 DATA). The head-unit must open all seven
 * sockets outbound; the phone will not report "connected" until the non-DATA
 * sockets reach ConnectManager.TOTAL_SOCKET == 6.
 *
 * The CarLife v4.0 handshake on 7240 reuses the same state machine as the
 * USB bulk path: HU_PROTOCOL_VERSION -> PROTOCOL_VERSION_MATCH_STATUS ->
 * HU_STATISTICS + HU_DEVICE_INFO + VIDEO_ENCODER_INIT -> MOBILE_DEVICE_INFO +
 * MOBILE_AUTHENTICATION_RESULT + VIDEO_ENCODER_INIT_DONE -> VIDEO_ENCODER_START.
 * The wire layout, however, drops the outer 8-byte channel header; each TCP
 * frame carries only the 8-byte inner header handled by
 * [CarLifeHotspotFrameCodec].
 */
internal class WifiHotspotCarLifeSession(
    activity: Activity,
    private val listener: CarLifeSessionListener,
    private val handshake: CarLifeHandshake,
    private val discoveryMode: CarLifeWifiDiscoveryMode =
        CarLifeWifiDiscoveryMode.UDP_BROADCAST,
    private val socketFactory: HotspotSocketFactory = DefaultHotspotSocketFactory,
) : CarLifeSession {
    override val projectionView: View = View(activity).apply {
        setBackgroundColor(Color.BLACK)
    }

    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "carlife-wifi").apply { isDaemon = true }
    }
    private val secondaryExecutor = Executors.newFixedThreadPool(SECONDARY_PORTS.size) { task ->
        Thread(task, "carlife-wifi-sec").apply { isDaemon = true }
    }
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val terminalFailureReported = AtomicBoolean(false)
    private val openStreams = CopyOnWriteArrayList<BlockingDuplexByteStream>()
    private val attachedPhoneIp = AtomicReference<String?>()
    private val attachedPhone = CountDownLatch(1)
    private val handshakeLock = Any()

    @Volatile
    private var udpSocket: DatagramSocket? = null

    override fun start() {
        if (closed.get() || !started.compareAndSet(false, true)) return
        worker.execute(::runSession)
    }

    override fun attachWireless(phoneIp: String) {
        require(phoneIp.isNotBlank()) { "phoneIp must not be blank" }
        if (closed.get()) return
        if (attachedPhoneIp.compareAndSet(null, phoneIp)) {
            attachedPhone.countDown()
        }
    }

    override fun onResume() = Unit

    override fun onPause() = Unit

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { udpSocket?.close() }
        udpSocket = null
        attachedPhone.countDown()
        openStreams.forEach { stream -> runCatching { stream.close() } }
        openStreams.clear()
        worker.shutdownNow()
        secondaryExecutor.shutdownNow()
    }

    private fun runSession() {
        var terminalEventReported = false
        try {
            val phoneIp = when (discoveryMode) {
                CarLifeWifiDiscoveryMode.UDP_BROADCAST -> waitForPhoneBroadcast()
                CarLifeWifiDiscoveryMode.EXPLICIT_IP -> waitForAttachedPhone()
            } ?: return
            if (closed.get()) return
            Log.i(TAG, "phone endpoint resolved as $phoneIp via ${discoveryMode.name}")
            listener.onAttached()
            val commandStream = socketFactory.connect(
                phoneIp,
                COMMAND_PORT,
                COMMAND_CONNECT_TIMEOUT_MILLIS,
            )
            openStreams.add(commandStream)
            SECONDARY_PORTS.forEach { (name, port) ->
                secondaryExecutor.execute { runSecondary(phoneIp, name, port) }
            }
            val initialOutput = synchronized(handshakeLock) { handshake.start() }
            if (!applyOutput(commandStream, initialOutput)) {
                terminalEventReported = true
                return
            }
            val reader = CarLifeHotspotStreamReader(commandStream)
            while (!closed.get()) {
                val output = try {
                    val wireless = reader.read(FRAME_READ_TIMEOUT_MILLIS)
                    val frame = CarLifeFrame(
                        channel = CarLifeChannel.COMMAND,
                        serviceType = wireless.serviceType,
                        payload = wireless.payload,
                    )
                    Log.i(
                        TAG,
                        "rx 7240 service=${frame.serviceType} payload=${frame.payload.size}",
                    )
                    synchronized(handshakeLock) { handshake.accept(frame) }
                } catch (_: SocketTimeoutException) {
                    CarLifeHandshakeOutput()
                }
                if (!applyOutput(commandStream, output)) {
                    terminalEventReported = true
                    return
                }
            }
        } catch (_: EOFException) {
            if (!closed.get() && !terminalEventReported) listener.onDetached()
        } catch (error: Throwable) {
            if (!closed.get() && !terminalEventReported) {
                Log.w(TAG, "Wi-Fi hotspot CarLife session stopped", error)
                listener.onRuntimeFailure(error)
            }
        } finally {
            runCatching { udpSocket?.close() }
            udpSocket = null
        }
    }

    private fun waitForAttachedPhone(): String? {
        if (attachedPhone.await(DISCOVERY_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)) {
            return attachedPhoneIp.get()
        }
        if (closed.get()) return null
        throw SocketTimeoutException(
            "No CarLife Wi-Fi Direct phone IP within ${DISCOVERY_TIMEOUT_MILLIS}ms",
        )
    }

    private fun waitForPhoneBroadcast(): String? {
        val socket = socketFactory.openUdpBroadcastListener(DISCOVERY_PORT)
        udpSocket = socket
        try {
            val deadlineNanos = System.nanoTime() +
                DISCOVERY_TIMEOUT_MILLIS * 1_000_000L
            val buffer = ByteArray(1024)
            while (!closed.get()) {
                val remainingMillis = (deadlineNanos - System.nanoTime()) / 1_000_000L
                if (remainingMillis <= 0) {
                    throw SocketTimeoutException(
                        "No CarlifeHost broadcast within ${DISCOVERY_TIMEOUT_MILLIS}ms",
                    )
                }
                socket.soTimeout = remainingMillis.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val payload = String(packet.data, 0, packet.length, Charsets.US_ASCII)
                if (payload == DISCOVERY_PAYLOAD) {
                    return packet.address.hostAddress
                }
                Log.d(TAG, "ignoring UDP ${packet.length}B from ${packet.address.hostAddress}")
            }
        } finally {
            runCatching { socket.close() }
            if (udpSocket === socket) udpSocket = null
        }
        return null
    }

    private fun runSecondary(phoneIp: String, name: String, port: Int) {
        val required = port != DATA_PORT
        val stream = connectSecondary(phoneIp, name, port)
        if (stream == null) return
        openStreams.add(stream)
        try {
            while (!closed.get()) {
                val chunk = try {
                    stream.recv(SECONDARY_READ_CHUNK, SECONDARY_READ_TIMEOUT_MILLIS)
                } catch (_: SocketTimeoutException) {
                    null
                } ?: continue
                if (chunk.isEmpty()) {
                    if (required) {
                        throw EOFException("Required CarLife $name channel closed")
                    }
                    break
                }
                if (port == VIDEO_PORT) {
                    val output = synchronized(handshakeLock) {
                        handshake.accept(
                            CarLifeFrame(
                                channel = CarLifeChannel.VIDEO,
                                serviceType = CarLifeService.VIDEO_DATA,
                                payload = chunk,
                            ),
                        )
                    }
                    applyEvents(output.events)
                }
            }
        } catch (error: Throwable) {
            if (!closed.get()) {
                Log.w(TAG, "secondary $name :$port error", error)
                if (required) reportRuntimeFailure(error)
            }
        } finally {
            openStreams.remove(stream)
            runCatching { stream.close() }
        }
    }

    private fun connectSecondary(
        phoneIp: String,
        name: String,
        port: Int,
    ): BlockingDuplexByteStream? {
        var lastError: Throwable? = null
        for (attempt in 1..SECONDARY_CONNECT_ATTEMPTS) {
            if (closed.get()) return null
            try {
                return socketFactory.connect(
                    phoneIp,
                    port,
                    SECONDARY_READ_TIMEOUT_MILLIS,
                )
            } catch (error: Throwable) {
                lastError = error
                if (attempt < SECONDARY_CONNECT_ATTEMPTS) {
                    try {
                        Thread.sleep(SECONDARY_CONNECT_RETRY_MILLIS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return null
                    }
                }
            }
        }
        val error = IOException(
            "CarLife $name channel :$port unavailable after " +
                "$SECONDARY_CONNECT_ATTEMPTS attempts",
            lastError,
        )
        Log.w(TAG, error.message, lastError)
        if (port != DATA_PORT) reportRuntimeFailure(error)
        return null
    }

    private fun reportRuntimeFailure(error: Throwable) {
        if (closed.get() || !terminalFailureReported.compareAndSet(false, true)) return
        listener.onRuntimeFailure(error)
        close()
    }

    private fun applyOutput(
        stream: BlockingDuplexByteStream,
        output: CarLifeHandshakeOutput,
    ): Boolean {
        output.frames.forEach { frame ->
            Log.i(
                TAG,
                "tx 7240 service=${frame.serviceType} payload=${frame.payload.size}",
            )
            stream.send(CarLifeHotspotFrameCodec.encode(frame.serviceType, frame.payload))
        }
        return applyEvents(output.events)
    }

    private fun applyEvents(events: List<CarLifeHandshakeEvent>): Boolean {
        events.forEach { event ->
            when (event) {
                is CarLifeHandshakeEvent.Progress -> listener.onProgress(event.percent)
                CarLifeHandshakeEvent.Established -> listener.onEstablished()
                CarLifeHandshakeEvent.FirstVideoPacket -> {
                    Log.i(TAG, "first video packet received")
                    listener.onFirstVideoPacket()
                }
                CarLifeHandshakeEvent.VersionUnsupported -> {
                    listener.onVersionUnsupported()
                    return false
                }
                CarLifeHandshakeEvent.AuthenticationFailed -> {
                    listener.onAuthenticationFailed()
                    return false
                }
            }
        }
        return true
    }

    companion object {
        private const val TAG = "WifiHotspotCarLife"
        private const val DISCOVERY_PORT = 7999
        private const val DISCOVERY_PAYLOAD = "CarlifeHost"
        private const val DISCOVERY_TIMEOUT_MILLIS = 120_000L
        private const val COMMAND_PORT = 7240
        private const val VIDEO_PORT = 8240
        private const val DATA_PORT = 9440
        private const val COMMAND_CONNECT_TIMEOUT_MILLIS = 5_000L
        private const val FRAME_READ_TIMEOUT_MILLIS = 1_000L
        private const val SECONDARY_READ_TIMEOUT_MILLIS = 1_000L
        private const val SECONDARY_CONNECT_ATTEMPTS = 6
        private const val SECONDARY_CONNECT_RETRY_MILLIS = 500L
        private const val SECONDARY_READ_CHUNK = 64 * 1024

        private val SECONDARY_PORTS = listOf(
            "VIDEO" to VIDEO_PORT,
            "AUDIO" to 9240,
            "AUDIO_TTS" to 9241,
            "AUDIO_VR" to 9242,
            "TOUCH" to 9340,
            "DATA" to DATA_PORT,
        )
    }
}

internal enum class CarLifeWifiDiscoveryMode {
    UDP_BROADCAST,
    EXPLICIT_IP,
}

internal interface HotspotSocketFactory {
    fun openUdpBroadcastListener(port: Int): DatagramSocket
    fun connect(host: String, port: Int, connectTimeoutMillis: Long): BlockingDuplexByteStream
}

internal object DefaultHotspotSocketFactory : HotspotSocketFactory {
    override fun openUdpBroadcastListener(port: Int): DatagramSocket {
        val socket = DatagramSocket(null as java.net.SocketAddress?)
        socket.reuseAddress = true
        socket.broadcast = true
        socket.bind(InetSocketAddress(port))
        return socket
    }

    override fun connect(
        host: String,
        port: Int,
        connectTimeoutMillis: Long,
    ): BlockingDuplexByteStream {
        val socket = Socket()
        socket.tcpNoDelay = true
        socket.connect(
            InetSocketAddress(host, port),
            connectTimeoutMillis.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt(),
        )
        return TcpBlockingDuplexByteStream(socket)
    }
}

internal class TcpBlockingDuplexByteStream(
    private val socket: Socket,
) : BlockingDuplexByteStream {
    private val input = socket.getInputStream()
    private val output = socket.getOutputStream()

    override fun send(data: ByteArray) {
        output.write(data)
        output.flush()
    }

    override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
        require(maxBytes > 0) { "maxBytes must be positive" }
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        socket.soTimeout = timeoutMillis.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        val buffer = ByteArray(maxBytes)
        val read = try {
            input.read(buffer)
        } catch (_: SocketTimeoutException) {
            return null
        }
        return when {
            read < 0 -> ByteArray(0)
            read == buffer.size -> buffer
            else -> buffer.copyOfRange(0, read)
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }
}
