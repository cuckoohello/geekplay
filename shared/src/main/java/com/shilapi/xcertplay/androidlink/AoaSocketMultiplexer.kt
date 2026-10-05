package com.shilapi.xcertplay.androidlink

import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal data class AoaMuxFrame(
    val channelId: Int,
    val payload: ByteArray,
)

internal data class AoaCreateSocket(
    val port: Int,
    val channelId: Int,
    val socketType: Int,
    val messageType: Int,
)

internal data class AoaNetworkReadiness(
    val receivedFrameCount: Int,
    val readyPorts: Set<Int>,
) {
    fun diagnosticDetail(): String {
        val expected = linkedMapOf(
            AoaSocketMultiplexer.RTSP_PORT to "RTSP",
            AoaSocketMultiplexer.UIBC_PORT to "UIBC",
        )
        val ready = expected
            .filterKeys(readyPorts::contains)
            .map { (port, name) -> "$name($port)" }
            .ifEmpty { listOf("none") }
            .joinToString(",")
        val missing = expected
            .filterKeys { it !in readyPorts }
            .map { (port, name) -> "$name($port)" }
            .ifEmpty { listOf("none") }
            .joinToString(",")
        return "AOA bootstrap incomplete: frames=$receivedFrameCount ready=$ready missing=$missing"
    }
}

internal object AoaMuxCodec {
    const val HEADER_SIZE = 8
    const val CREATE_SOCKET_CHANNEL_ID = 1
    const val CREATE_SOCKET_BODY_SIZE = 10
    const val MINIMUM_WIRE_BODY_SIZE = 8
    const val MAXIMUM_CHANNEL_ID = 240
    const val MAXIMUM_PAYLOAD_SIZE = 1024 * 1024

    fun encode(frame: AoaMuxFrame): ByteArray {
        require(frame.channelId in 1..MAXIMUM_CHANNEL_ID)
        require(frame.payload.size <= MAXIMUM_PAYLOAD_SIZE)
        val wireBodySize = maxOf(frame.payload.size, MINIMUM_WIRE_BODY_SIZE)
        return ByteBuffer.allocate(HEADER_SIZE + wireBodySize)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(frame.channelId)
            .putInt(frame.payload.size)
            .put(frame.payload)
            .array()
    }

    fun encodeCreateSocket(message: AoaCreateSocket): ByteArray {
        val payload = ByteBuffer.allocate(CREATE_SOCKET_BODY_SIZE)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(message.port)
            .putInt(message.channelId)
            .put(message.socketType.toByte())
            .put(message.messageType.toByte())
            .array()
        return encode(AoaMuxFrame(CREATE_SOCKET_CHANNEL_ID, payload))
    }

    fun decodeHeader(bytes: ByteArray): Pair<Int, Int> {
        require(bytes.size == HEADER_SIZE)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return buffer.int to buffer.int
    }

    fun decodeCreateSocket(payload: ByteArray): AoaCreateSocket {
        require(payload.size == CREATE_SOCKET_BODY_SIZE)
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        return AoaCreateSocket(
            port = buffer.int,
            channelId = buffer.int,
            socketType = buffer.get().toInt() and 0xff,
            messageType = buffer.get().toInt() and 0xff,
        )
    }
}

/**
 * Bridges ICCOA's USB framing to loopback TCP sockets expected by its protocol and WFD channels.
 */
class AoaSocketMultiplexer(
    private val stream: BlockingDuplexByteStream,
    private val onNetworkReady: () -> Unit,
    private val onFailure: (Throwable) -> Unit,
) : Closeable {
    private val running = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val lifecycleLock = Any()
    private val failureReported = AtomicBoolean(false)
    private val networkReadyReported = AtomicBoolean(false)
    private val receivedFrameCount = AtomicInteger(0)
    private val nextDynamicChannelId = AtomicInteger(FIRST_DYNAMIC_CHANNEL_ID)
    private val writeLock = Any()
    private val proxiesByPort = ConcurrentHashMap<Int, LocalSocketProxy>()
    private val proxiesByChannel = ConcurrentHashMap<Int, LocalSocketProxy>()
    private val boundDefaultPorts = Collections.synchronizedSet(mutableSetOf<Int>())
    private val workers: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "android-link-aoa").apply { isDaemon = true }
    }

    fun start() {
        synchronized(lifecycleLock) {
            if (closed.get() || !running.compareAndSet(false, true)) return
            try {
                workers.execute(::readLoop)
            } catch (error: Throwable) {
                running.set(false)
                closed.set(true)
                runCatching { stream.close() }
                workers.shutdownNow()
                throw error
            }
        }
    }

    fun requestPeerServer(port: Int, usesUCarMessages: Boolean) {
        sendCreateSocket(
            AoaCreateSocket(
                port = port,
                channelId = -1,
                socketType = SOCKET_TYPE_SERVER,
                messageType = if (usesUCarMessages) MESSAGE_TYPE_UCAR else MESSAGE_TYPE_RAW,
            ),
        )
    }

    internal fun networkReadiness(): AoaNetworkReadiness = AoaNetworkReadiness(
        receivedFrameCount = receivedFrameCount.get(),
        readyPorts = synchronized(boundDefaultPorts) { boundDefaultPorts.toSet() },
    )

    override fun close() {
        synchronized(lifecycleLock) {
            if (!closed.compareAndSet(false, true)) return
            running.set(false)
            proxiesByPort.values.toSet().forEach { runCatching { it.close() } }
            proxiesByPort.clear()
            proxiesByChannel.clear()
            runCatching { stream.close() }
            workers.shutdownNow()
        }
    }

    private fun readLoop() {
        try {
            while (running.get()) {
                val header = readExact(AoaMuxCodec.HEADER_SIZE) ?: continue
                val (channelId, payloadSize) = AoaMuxCodec.decodeHeader(header)
                if (channelId !in 1..AoaMuxCodec.MAXIMUM_CHANNEL_ID) {
                    throw IOException("Invalid AOA channel id $channelId")
                }
                if (payloadSize !in 0..AoaMuxCodec.MAXIMUM_PAYLOAD_SIZE) {
                    throw IOException("Invalid AOA payload length $payloadSize")
                }
                val wireSize = maxOf(payloadSize, AoaMuxCodec.MINIMUM_WIRE_BODY_SIZE)
                val wirePayload = readExact(wireSize) ?: throw EOFException("AOA payload ended")
                val payload = wirePayload.copyOf(payloadSize)
                receivedFrameCount.incrementAndGet()
                if (channelId == AoaMuxCodec.CREATE_SOCKET_CHANNEL_ID) {
                    handleCreateSocket(AoaMuxCodec.decodeCreateSocket(payload))
                } else {
                    proxiesByChannel[channelId]?.writeFromUsb(payload)
                }
            }
        } catch (error: Throwable) {
            if (running.get()) reportFailure(error)
        }
    }

    private fun readExact(size: Int): ByteArray? {
        if (size == 0) return ByteArray(0)
        val output = ByteArray(size)
        var offset = 0
        while (running.get() && offset < size) {
            val chunk = stream.recv(size - offset, USB_READ_POLL_MILLIS) ?: continue
            if (chunk.isEmpty()) throw EOFException("Android accessory USB stream ended")
            System.arraycopy(chunk, 0, output, offset, chunk.size)
            offset += chunk.size
        }
        return output.takeIf { offset == size }
    }

    private fun handleCreateSocket(message: AoaCreateSocket) {
        when (message.socketType) {
            SOCKET_TYPE_SERVER -> startLocalServer(message.port, message.messageType)
            SOCKET_TYPE_CLIENT -> startLocalClient(
                message.port,
                message.channelId,
                message.messageType,
            )
            else -> throw IOException("Unsupported AOA socket type ${message.socketType}")
        }
    }

    private fun startLocalServer(port: Int, messageType: Int) {
        proxiesByPort.remove(port)?.close()
        val server = LocalServerProxy(port, messageType)
        proxiesByPort[port] = server
        workers.execute { server.run() }
        if (port == RTSP_PORT || port == UIBC_PORT) {
            val defaultsReady = synchronized(boundDefaultPorts) {
                boundDefaultPorts += port
                boundDefaultPorts.containsAll(setOf(RTSP_PORT, UIBC_PORT))
            }
            if (defaultsReady && networkReadyReported.compareAndSet(false, true)) {
                requestPeerServer(RTP_PORT, usesUCarMessages = false)
                onNetworkReady()
            }
        }
    }

    private fun startLocalClient(port: Int, channelId: Int, messageType: Int) {
        require(channelId in 2..AoaMuxCodec.MAXIMUM_CHANNEL_ID) {
            "Invalid AOA data channel id $channelId"
        }
        proxiesByPort.remove(port)?.close()
        val client = LocalClientProxy(port, channelId, messageType)
        proxiesByPort[port] = client
        proxiesByChannel[channelId] = client
        workers.execute { client.run() }
    }

    private fun sendCreateSocket(message: AoaCreateSocket) {
        sendWireFrame(AoaMuxCodec.encodeCreateSocket(message))
    }

    private fun sendData(channelId: Int, payload: ByteArray) {
        sendWireFrame(AoaMuxCodec.encode(AoaMuxFrame(channelId, payload)))
    }

    private fun sendWireFrame(bytes: ByteArray) {
        require(bytes.size >= AoaMuxCodec.HEADER_SIZE + AoaMuxCodec.MINIMUM_WIRE_BODY_SIZE) {
            "AOA wire frame is too short"
        }
        synchronized(writeLock) {
            if (!running.get()) throw IOException("AOA multiplexer is closed")
            // ICCOA's AOA peer reads the 8-byte mux header and body in separate USB
            // transactions. Combining them can discard the body when its header read is short.
            stream.send(bytes.copyOfRange(0, AoaMuxCodec.HEADER_SIZE))
            stream.send(bytes.copyOfRange(AoaMuxCodec.HEADER_SIZE, bytes.size))
        }
    }

    private fun reportFailure(error: Throwable) {
        if (failureReported.compareAndSet(false, true)) onFailure(error)
    }

    private abstract inner class LocalSocketProxy(
        val port: Int,
        val messageType: Int,
    ) : Closeable {
        protected val open = AtomicBoolean(true)
        protected val socketLifecycleLock = Any()
        @Volatile protected var socket: Socket? = null
        @Volatile var channelId: Int = -1

        abstract fun run()

        fun writeFromUsb(payload: ByteArray) {
            val local = socket ?: return
            try {
                local.getOutputStream().write(payload)
                local.getOutputStream().flush()
            } catch (error: IOException) {
                if (open.get() && running.get()) reportFailure(error)
            }
        }

        protected fun pumpLocalToUsb(local: Socket, publishChannel: Boolean = false) {
            val published = synchronized(socketLifecycleLock) {
                if (!open.get() || !running.get() || closed.get()) {
                    false
                } else {
                    socket = local
                    if (publishChannel) proxiesByChannel[channelId] = this
                    true
                }
            }
            if (!published) {
                runCatching { local.close() }
                return
            }
            local.tcpNoDelay = true
            local.sendBufferSize = SOCKET_BUFFER_SIZE
            local.receiveBufferSize = SOCKET_BUFFER_SIZE
            val input = local.getInputStream()
            while (open.get() && running.get()) {
                val payload = if (messageType == MESSAGE_TYPE_UCAR) {
                    readUCarMessage(input)
                } else {
                    val buffer = ByteArray(RAW_READ_SIZE)
                    val count = input.read(buffer)
                    if (count < 0) throw EOFException("Local socket $port ended")
                    buffer.copyOf(count)
                }
                sendData(channelId, payload)
            }
        }

        private fun readUCarMessage(input: InputStream): ByteArray {
            val header = ByteArray(UCAR_HEADER_SIZE)
            input.readFully(header)
            val length = ByteBuffer.wrap(header, 0, 4).order(ByteOrder.BIG_ENDIAN).int
            if (length !in UCAR_HEADER_SIZE..AoaMuxCodec.MAXIMUM_PAYLOAD_SIZE) {
                throw IOException("Invalid UCar message length $length on port $port")
            }
            val message = ByteArray(length)
            System.arraycopy(header, 0, message, 0, header.size)
            input.readFully(message, header.size, length - header.size)
            return message
        }

        override fun close() {
            open.set(false)
            val local = synchronized(socketLifecycleLock) {
                socket.also { socket = null }
            }
            channelId.takeIf { it > 1 }?.let { proxiesByChannel.remove(it, this) }
            runCatching { local?.close() }
        }
    }

    private inner class LocalServerProxy(
        port: Int,
        messageType: Int,
    ) : LocalSocketProxy(port, messageType) {
        private val serverSocket = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(loopbackAddress(), port))
        }

        override fun run() {
            try {
                serverSocket.accept().use { accepted ->
                    channelId = channelIdForPort(port)
                    if (!open.get() || !running.get() || closed.get()) return
                    sendCreateSocket(
                        AoaCreateSocket(
                            port = port,
                            channelId = channelId,
                            socketType = SOCKET_TYPE_CLIENT,
                            messageType = messageType,
                        ),
                    )
                    pumpLocalToUsb(accepted, publishChannel = true)
                }
            } catch (error: Throwable) {
                if (error !is EOFException && open.get() && running.get()) reportFailure(error)
            } finally {
                close()
            }
        }

        override fun close() {
            runCatching { serverSocket.close() }
            super.close()
        }
    }

    private inner class LocalClientProxy(
        port: Int,
        assignedChannelId: Int,
        messageType: Int,
    ) : LocalSocketProxy(port, messageType) {
        init {
            channelId = assignedChannelId
        }

        override fun run() {
            try {
                var lastFailure: IOException? = null
                repeat(LOCAL_CONNECT_ATTEMPTS) {
                    if (!open.get() || !running.get()) return
                    val local = Socket()
                    try {
                        local.connect(
                            InetSocketAddress(loopbackAddress(), port),
                            LOCAL_CONNECT_TIMEOUT_MILLIS,
                        )
                        pumpLocalToUsb(local)
                        return
                    } catch (error: IOException) {
                        runCatching { local.close() }
                        lastFailure = error
                        Thread.sleep(LOCAL_CONNECT_RETRY_MILLIS)
                    }
                }
                throw IOException("Could not connect local ICCOA channel on port $port", lastFailure)
            } catch (error: Throwable) {
                if (error !is EOFException && open.get() && running.get()) reportFailure(error)
            } finally {
                close()
            }
        }
    }

    private fun channelIdForPort(port: Int): Int = when (port) {
        CONTROL_PORT -> 2
        RTSP_PORT -> 3
        RTP_PORT -> 4
        UIBC_PORT -> 5
        MEDIA_PORT -> 6
        AUTH_PORT -> 7
        SENSOR_PORT -> 8
        CERT_PORT -> 9
        else -> nextDynamicChannelId.getAndIncrement()
    }

    private fun loopbackAddress(): InetAddress =
        InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    private fun InputStream.readFully(
        destination: ByteArray,
        initialOffset: Int = 0,
        length: Int = destination.size - initialOffset,
    ) {
        var offset = initialOffset
        val end = initialOffset + length
        while (offset < end) {
            val count = read(destination, offset, end - offset)
            if (count < 0) throw EOFException("Local ICCOA socket ended")
            offset += count
        }
    }

    companion object {
        const val UIBC_PORT = 4321
        const val RTSP_PORT = 7236
        const val RTP_PORT = 15550
        const val AUTH_PORT = 57209
        const val CONTROL_PORT = 57219
        const val MEDIA_PORT = 57229
        const val SENSOR_PORT = 57239
        const val CERT_PORT = 57249

        private const val SOCKET_TYPE_SERVER = 1
        private const val SOCKET_TYPE_CLIENT = 2
        private const val MESSAGE_TYPE_UCAR = 1
        private const val MESSAGE_TYPE_RAW = 2
        private const val FIRST_DYNAMIC_CHANNEL_ID = 16
        private const val USB_READ_POLL_MILLIS = 1_000L
        private const val LOCAL_CONNECT_ATTEMPTS = 20
        private const val LOCAL_CONNECT_TIMEOUT_MILLIS = 100
        private const val LOCAL_CONNECT_RETRY_MILLIS = 100L
        private const val SOCKET_BUFFER_SIZE = 327_680
        private const val RAW_READ_SIZE = 65_536
        private const val UCAR_HEADER_SIZE = 20
    }
}
