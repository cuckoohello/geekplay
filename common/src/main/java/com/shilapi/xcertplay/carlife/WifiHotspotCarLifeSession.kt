package com.shilapi.xcertplay.carlife

import android.content.Context
import android.os.Process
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Head-unit CarLife session over Wi-Fi.
 *
 * In hotspot mode the phone endpoint comes from the source of its UDP :7999
 * discovery datagram. In Wi-Fi Direct mode the Bluetooth bootstrap supplies the same
 * endpoint through [attachWireless]. The phone then listens on seven TCP
 * channels (7240 COMMAND, 8240 VIDEO, 9240 AUDIO, 9241 AUDIO_TTS,
 * 9242 AUDIO_VR, 9340 TOUCH, 9440 DATA). The head-unit must open all seven
 * sockets outbound before starting the command-channel handshake.
 *
 * The CarLife v4.0 handshake on 7240 reuses the same state machine as the
 * USB bulk path: HU_PROTOCOL_VERSION -> PROTOCOL_VERSION_MATCH_STATUS ->
 * HU_STATISTICS + HU_DEVICE_INFO + VIDEO_ENCODER_INIT -> MOBILE_DEVICE_INFO +
 * MOBILE_AUTHENTICATION_RESULT + VIDEO_ENCODER_INIT_DONE -> VIDEO_ENCODER_START.
 * The wire layout drops the outer 8-byte USB channel header. Command and touch
 * use an 8-byte inner header; video/audio/data use a 12-byte inner header.
 */
internal class WifiHotspotCarLifeSession(
    activity: Context,
    private val listener: CarLifeSessionListener,
    private val handshake: CarLifeHandshake,
    private val discoveryMode: CarLifeWifiDiscoveryMode =
        CarLifeWifiDiscoveryMode.UDP_BROADCAST,
    private val socketFactory: HotspotSocketFactory = DefaultHotspotSocketFactory,
    projectionFactory: CarLifeProjectionFactory = AndroidCarLifeProjectionFactory,
    hudFactory: CarLifeHudFactory = AndroidCarLifeHudFactory,
    gpsPublisherFactory: CarLifeGpsPublisherFactory = AndroidCarLifeGpsPublisherFactory,
    themePublisherFactory: CarLifeThemePublisherFactory =
        AndroidCarLifeThemePublisherFactory,
    private val protocolTiming: WifiCarLifeProtocolTiming = WifiCarLifeProtocolTiming(),
) : CarLifeSession {
    private val appContext = activity.applicationContext
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "carlife-wifi").apply { isDaemon = true }
    }
    private val secondaryExecutor = Executors.newFixedThreadPool(SECONDARY_CHANNELS.size) { task ->
        Thread(task, "carlife-wifi-sec").apply { isDaemon = true }
    }
    private val protocolScheduler = Executors.newScheduledThreadPool(2) { task ->
        Thread(task, "carlife-wifi-protocol").apply { isDaemon = true }
    }
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val terminalFailureReported = AtomicBoolean(false)
    private val protocolTimersStarted = AtomicBoolean(false)
    private val lastInboundNanos = AtomicLong(0L)
    private val openStreams = CopyOnWriteArrayList<BlockingDuplexByteStream>()
    private val secondaryStreams = ConcurrentHashMap<Int, BlockingDuplexByteStream>()
    private val secondaryChannelsConnected = CountDownLatch(SECONDARY_CHANNELS.size)
    private val attachedPhoneIp = AtomicReference<String?>()
    private val attachedPhone = CountDownLatch(1)
    private val handshakeLock = Any()
    private val frameSender = CarLifeFrameSender(::sendProjectionFrame)
    private val themePublisher = themePublisherFactory.create(appContext, frameSender)
    private val projection = projectionFactory.create(
        appContext,
        handshake.videoEncoderInfo,
        frameSender,
    )
    private val hud = hudFactory.create(appContext, frameSender)
    private val gpsPublisher = gpsPublisherFactory.create(appContext, frameSender)

    override val projectionView: View = projection.view

    @Volatile
    private var udpSocket: DatagramSocket? = null
    @Volatile
    private var commandStream: BlockingDuplexByteStream? = null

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
        protocolScheduler.shutdownNow()
        runCatching { themePublisher.close() }
            .onFailure { error -> Log.w(TAG, "Could not close CarLife theme publisher", error) }
        runCatching { gpsPublisher.close() }
            .onFailure { error -> Log.w(TAG, "Could not close CarLife GPS publisher", error) }
        runCatching { hud.close() }
            .onFailure { error -> Log.w(TAG, "Could not close CarLife HUD", error) }
        runCatching { udpSocket?.close() }
        udpSocket = null
        commandStream = null
        attachedPhone.countDown()
        projection.close()
        openStreams.forEach { stream -> runCatching { stream.close() } }
        openStreams.clear()
        secondaryStreams.clear()
        repeat(SECONDARY_CHANNELS.size) { secondaryChannelsConnected.countDown() }
        worker.shutdownNow()
        secondaryExecutor.shutdownNow()
    }

    private fun runSession() {
        var terminalEventReported = false
        try {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
            val phoneIp = when (discoveryMode) {
                CarLifeWifiDiscoveryMode.UDP_BROADCAST -> waitForPhoneBroadcast()
                CarLifeWifiDiscoveryMode.EXPLICIT_IP -> waitForAttachedPhone()
            } ?: return
            if (closed.get()) return
            Log.i(TAG, "phone endpoint resolved as $phoneIp via ${discoveryMode.name}")
            val commandStream = socketFactory.connect(
                phoneIp,
                COMMAND_PORT,
                COMMAND_CONNECT_TIMEOUT_MILLIS,
            )
            openStreams.add(commandStream)
            this.commandStream = commandStream
            SECONDARY_CHANNELS.forEach { endpoint ->
                secondaryExecutor.execute { runSecondary(phoneIp, endpoint) }
            }
            if (
                !secondaryChannelsConnected.await(
                    SECONDARY_CONNECT_BARRIER_TIMEOUT_MILLIS,
                    TimeUnit.MILLISECONDS,
                )
            ) {
                reportRuntimeFailure(
                    SocketTimeoutException(
                        "CarLife TCP channels did not all connect within " +
                            "${SECONDARY_CONNECT_BARRIER_TIMEOUT_MILLIS}ms",
                    ),
                )
                terminalEventReported = true
                return
            }
            if (closed.get()) return
            listener.onAttached()
            val initialOutput = synchronized(handshakeLock) { handshake.start() }
            if (!applyOutput(commandStream, initialOutput)) {
                terminalEventReported = true
                return
            }
            val reader = CarLifeHotspotStreamReader(commandStream)
            while (!closed.get()) {
                val output = try {
                    val wireless = reader.read(FRAME_READ_TIMEOUT_MILLIS)
                    markInbound()
                    val frame = CarLifeFrame(
                        channel = CarLifeChannel.COMMAND,
                        serviceType = wireless.serviceType,
                        payload = wireless.payload,
                    )
                    Log.i(
                        TAG,
                        "rx 7240 service=${frame.serviceType} payload=${frame.payload.size}",
                    )
                    hud.accept(frame)
                    projection.accept(frame)
                    synchronized(handshakeLock) { handshake.accept(frame) }
                } catch (_: SocketTimeoutException) {
                    CarLifeHandshakeOutput.EMPTY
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
            runCatching { hud.close() }
                .onFailure { error -> Log.w(TAG, "Could not close CarLife HUD", error) }
            commandStream = null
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
                        "No CarLife UDP discovery within ${DISCOVERY_TIMEOUT_MILLIS}ms",
                    )
                }
                socket.soTimeout = remainingMillis.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                packet.address.hostAddress?.let { sourceAddress ->
                    Log.i(
                        TAG,
                        "received UDP discovery ${packet.length}B from $sourceAddress",
                    )
                    return sourceAddress
                }
            }
        } finally {
            runCatching { socket.close() }
            if (udpSocket === socket) udpSocket = null
        }
        return null
    }

    private fun runSecondary(phoneIp: String, endpoint: SecondaryChannel) {
        val priority = when (endpoint.channel) {
            CarLifeChannel.VIDEO -> Process.THREAD_PRIORITY_DISPLAY
            CarLifeChannel.MEDIA,
            CarLifeChannel.TTS,
            CarLifeChannel.VOICE_RECOGNITION -> Process.THREAD_PRIORITY_AUDIO
            else -> Process.THREAD_PRIORITY_DEFAULT
        }
        runCatching { Process.setThreadPriority(priority) }
        val stream = connectSecondary(phoneIp, endpoint.name, endpoint.port)
        if (stream == null) return
        openStreams.add(stream)
        secondaryStreams[endpoint.port] = stream
        secondaryChannelsConnected.countDown()
        val reader = CarLifeChannelStreamReader(stream, endpoint.channel)
        try {
            while (!closed.get()) {
                val frame = try {
                    reader.read(SECONDARY_READ_TIMEOUT_MILLIS)
                } catch (_: SocketTimeoutException) {
                    null
                } ?: continue
                markInbound()
                projection.accept(frame)
                if (
                    endpoint.channel == CarLifeChannel.VIDEO &&
                    handshake.state != CarLifeHandshakeState.STREAMING
                ) {
                    val output = synchronized(handshakeLock) {
                        if (handshake.state == CarLifeHandshakeState.STREAMING) {
                            CarLifeHandshakeOutput.EMPTY
                        } else {
                            handshake.accept(frame)
                        }
                    }
                    applyEvents(output.events)
                }
            }
        } catch (error: Throwable) {
            if (!closed.get()) {
                Log.w(TAG, "secondary ${endpoint.name} :${endpoint.port} error", error)
                reportRuntimeFailure(error)
            }
        } finally {
            secondaryStreams.remove(endpoint.port, stream)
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
        reportRuntimeFailure(error)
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
            synchronized(stream) {
                stream.send(CarLifeFrameCodec.encodeBody(frame))
            }
        }
        return applyEvents(output.events)
    }

    private fun sendProjectionFrame(frame: CarLifeFrame): Boolean {
        val activeStream = if (frame.channel == CarLifeChannel.COMMAND) {
            commandStream
        } else {
            val port = SECONDARY_CHANNELS.firstOrNull { it.channel == frame.channel }?.port
                ?: return false
            secondaryStreams[port]
        } ?: return false
        return runCatching {
            synchronized(activeStream) {
                activeStream.send(CarLifeFrameCodec.encodeBody(frame))
            }
            true
        }.onFailure { error ->
            Log.w(TAG, "Could not send channel=${frame.channel} service=${frame.serviceType}", error)
        }.getOrDefault(false)
    }

    private fun markInbound() {
        lastInboundNanos.set(System.nanoTime())
    }

    private fun startProtocolTimers() {
        if (closed.get() || !protocolTimersStarted.compareAndSet(false, true)) return
        protocolScheduler.scheduleWithFixedDelay(
            heartbeat@{
                if (closed.get()) return@heartbeat
                val nowMillis = System.currentTimeMillis()
                val sent = sendProjectionFrame(
                    handshake.heartbeat((nowMillis and 0x7fffffff).toInt()),
                )
                if (!sent && !closed.get()) {
                    reportRuntimeFailure(IOException("Could not send CarLife Wi-Fi heartbeat"))
                }
            },
            protocolTiming.heartbeatInitialDelayMillis,
            protocolTiming.heartbeatIntervalMillis,
            TimeUnit.MILLISECONDS,
        )
        protocolScheduler.scheduleWithFixedDelay(
            watchdog@{
                if (closed.get()) return@watchdog
                val lastInbound = lastInboundNanos.get()
                if (
                    lastInbound != 0L &&
                    System.nanoTime() - lastInbound >=
                    TimeUnit.MILLISECONDS.toNanos(protocolTiming.watchdogTimeoutMillis)
                ) {
                    reportRuntimeFailure(
                        SocketTimeoutException(
                            "No inbound CarLife Wi-Fi frame for " +
                                "${protocolTiming.watchdogTimeoutMillis}ms",
                        ),
                    )
                }
            },
            protocolTiming.watchdogCheckIntervalMillis,
            protocolTiming.watchdogCheckIntervalMillis,
            TimeUnit.MILLISECONDS,
        )
    }

    override fun sendHardKey(keyCode: Int): Boolean = projection.sendHardKey(keyCode)

    private fun applyEvents(events: List<CarLifeHandshakeEvent>): Boolean {
        events.forEach { event ->
            when (event) {
                is CarLifeHandshakeEvent.Progress -> {
                    listener.onProgress(event.percent)
                    if (event.percent >= HEARTBEAT_START_PROGRESS) {
                        startProtocolTimers()
                    }
                }
                is CarLifeHandshakeEvent.VideoInitialized ->
                    projection.onVideoInitialized(event.videoInfo)
                is CarLifeHandshakeEvent.GpsReportingChanged -> {
                    gpsPublisher.setReportingEnabled(event.enabled)
                    Log.i(
                        TAG,
                        "GPS reporting ${if (event.enabled) "started" else "stopped"} by phone",
                    )
                }
                CarLifeHandshakeEvent.Established -> {
                    themePublisher.onEstablished()
                    listener.onEstablished()
                    hud.onEstablished()
                    runCatching { gpsPublisher.start() }
                        .onFailure { error ->
                            Log.w(TAG, "Could not start CarLife GPS publisher", error)
                        }
                }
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
        private const val DISCOVERY_TIMEOUT_MILLIS = 120_000L
        private const val COMMAND_PORT = 7240
        private const val VIDEO_PORT = 8240
        private const val MEDIA_PORT = 9240
        private const val TTS_PORT = 9241
        private const val VR_PORT = 9242
        private const val TOUCH_PORT = 9340
        private const val DATA_PORT = 9440
        private const val COMMAND_CONNECT_TIMEOUT_MILLIS = 5_000L
        private const val SECONDARY_CONNECT_BARRIER_TIMEOUT_MILLIS = 15_000L
        private const val FRAME_READ_TIMEOUT_MILLIS = 1_000L
        private const val SECONDARY_READ_TIMEOUT_MILLIS = 1_000L
        private const val SECONDARY_CONNECT_ATTEMPTS = 6
        private const val SECONDARY_CONNECT_RETRY_MILLIS = 500L
        private const val HEARTBEAT_START_PROGRESS = 30
        private val SECONDARY_CHANNELS = listOf(
            SecondaryChannel("VIDEO", VIDEO_PORT, CarLifeChannel.VIDEO),
            SecondaryChannel("AUDIO", MEDIA_PORT, CarLifeChannel.MEDIA),
            SecondaryChannel("AUDIO_TTS", TTS_PORT, CarLifeChannel.TTS),
            SecondaryChannel("AUDIO_VR", VR_PORT, CarLifeChannel.VOICE_RECOGNITION),
            SecondaryChannel("TOUCH", TOUCH_PORT, CarLifeChannel.TOUCH),
            SecondaryChannel("DATA", DATA_PORT, CarLifeChannel.RESERVED),
        )
    }
}

private data class SecondaryChannel(
    val name: String,
    val port: Int,
    val channel: Int,
)

internal enum class CarLifeWifiDiscoveryMode {
    UDP_BROADCAST,
    EXPLICIT_IP,
}

internal data class WifiCarLifeProtocolTiming(
    val heartbeatInitialDelayMillis: Long = 10L,
    val heartbeatIntervalMillis: Long = 1_000L,
    val watchdogTimeoutMillis: Long = 5_000L,
    val watchdogCheckIntervalMillis: Long = 1_000L,
) {
    init {
        require(heartbeatInitialDelayMillis >= 0)
        require(heartbeatIntervalMillis > 0)
        require(watchdogTimeoutMillis > 0)
        require(watchdogCheckIntervalMillis > 0)
    }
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
    private var receiveTimeoutMillis = -1

    override fun send(data: ByteArray) {
        output.write(data)
        output.flush()
    }

    override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
        require(maxBytes > 0) { "maxBytes must be positive" }
        val buffer = ByteArray(maxBytes)
        val read = recvInto(buffer, 0, buffer.size, timeoutMillis) ?: return null
        return when {
            read == 0 -> ByteArray(0)
            read == buffer.size -> buffer
            else -> buffer.copyOf(read)
        }
    }

    override fun recvInto(
        target: ByteArray,
        offset: Int,
        maxBytes: Int,
        timeoutMillis: Long,
    ): Int? {
        require(offset >= 0 && maxBytes > 0 && offset <= target.size - maxBytes) {
            "Invalid receive range offset=$offset maxBytes=$maxBytes size=${target.size}"
        }
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val requestedTimeoutMillis =
            timeoutMillis.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        if (receiveTimeoutMillis != requestedTimeoutMillis) {
            socket.soTimeout = requestedTimeoutMillis
            receiveTimeoutMillis = requestedTimeoutMillis
        }
        return try {
            input.read(target, offset, maxBytes).coerceAtLeast(0)
        } catch (_: SocketTimeoutException) {
            null
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }
}
