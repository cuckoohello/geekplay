package com.geekplay.protocol.carlife

import android.os.Build
import android.os.Process
import android.util.Log
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.ArrayDeque
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray
import java.util.concurrent.atomic.AtomicReference

internal interface CarLifeFrameTransport : Closeable {
    val label: String

    fun read(timeoutMillis: Long): CarLifeFrame

    fun pendingWrite(frame: CarLifeFrame): CarLifePendingWrite?

    fun consumeVideoBacklogDrop(): Boolean = false
}

internal class CarLifeUsbFrameTransport(
    private val stream: BlockingDuplexByteStream,
) : CarLifeFrameTransport {
    private val reader = CarLifeFrameReader(stream)

    override val label = "USB"

    override fun read(timeoutMillis: Long): CarLifeFrame =
        reader.read(timeoutMillis)

    override fun pendingWrite(frame: CarLifeFrame): CarLifePendingWrite =
        CarLifePendingWrite(
            stream = stream,
            packet = CarLifeFrameCodec.encode(frame),
            threadPriority = carLifeSendThreadPriority(frame.channel),
        )

    override fun close() {
        stream.close()
    }
}

internal class OwnedCarLifeFrameTransport(
    private val delegate: CarLifeFrameTransport,
    private val owner: Closeable,
) : CarLifeFrameTransport by delegate {
    private val closed = AtomicBoolean(false)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            delegate.close()
        } finally {
            owner.close()
        }
    }
}

internal data class CarLifeWifiChannel(
    val channel: Int,
    val port: Int,
    val name: String,
)

internal fun carLifeReceiveThreadPriority(channel: Int): Int = when (channel) {
    CarLifeChannel.VIDEO -> Process.THREAD_PRIORITY_DISPLAY
    // Command carries handshake/video lifecycle and vehicle-control signals. It remains a
    // blocking reader, but must not wait behind a busy default-priority control thread while
    // media readers are boosted.
    CarLifeChannel.COMMAND -> Process.THREAD_PRIORITY_DISPLAY
    CarLifeChannel.MEDIA,
    CarLifeChannel.TTS,
    CarLifeChannel.VOICE_RECOGNITION,
    -> Process.THREAD_PRIORITY_AUDIO
    else -> Process.THREAD_PRIORITY_DEFAULT
}

internal data class CarLifeTransportMetricsSnapshot(
    val frames: LongArray,
    val payloadBytes: LongArray,
    val currentQueueDepth: Int,
    val maximumQueueDepth: Int,
)

internal class CarLifeTransportMetrics(
    private val nanoTime: () -> Long = System::nanoTime,
    private val intervalNanos: Long = TimeUnit.SECONDS.toNanos(5),
) {
    private val frames = AtomicLongArray(CarLifeChannel.RESERVED + 1)
    private val payloadBytes = AtomicLongArray(CarLifeChannel.RESERVED + 1)
    private val maximumQueueDepth = AtomicInteger()
    private val nextReportNanos = AtomicLong(nanoTime() + intervalNanos)

    init {
        require(intervalNanos > 0)
    }

    fun record(frame: CarLifeFrame, queueDepth: Int) {
        if (frame.channel in CarLifeChannel.COMMAND..CarLifeChannel.RESERVED) {
            frames.incrementAndGet(frame.channel)
            payloadBytes.addAndGet(frame.channel, frame.payload.size.toLong())
        }
        updateMaximum(maximumQueueDepth, queueDepth)
    }

    fun snapshotIfDue(currentQueueDepth: Int): CarLifeTransportMetricsSnapshot? {
        val now = nanoTime()
        val deadline = nextReportNanos.get()
        if (now < deadline ||
            !nextReportNanos.compareAndSet(deadline, now + intervalNanos)
        ) {
            return null
        }
        return CarLifeTransportMetricsSnapshot(
            frames = LongArray(CarLifeChannel.RESERVED + 1) { channel ->
                frames.getAndSet(channel, 0L)
            },
            payloadBytes = LongArray(CarLifeChannel.RESERVED + 1) { channel ->
                payloadBytes.getAndSet(channel, 0L)
            },
            currentQueueDepth = currentQueueDepth,
            maximumQueueDepth = maximumQueueDepth.getAndSet(currentQueueDepth),
        )
    }

    private fun updateMaximum(target: AtomicInteger, value: Int) {
        var current = target.get()
        while (value > current && !target.compareAndSet(current, value)) {
            current = target.get()
        }
    }
}

internal fun carLifeTransportMetricsLine(snapshot: CarLifeTransportMetricsSnapshot): String {
    fun count(channel: Int): Long = snapshot.frames[channel]
    fun bytes(channel: Int): Long = snapshot.payloadBytes[channel]
    return "wifi q=${snapshot.currentQueueDepth} " +
        "max=${snapshot.maximumQueueDepth} " +
        "video=${count(CarLifeChannel.VIDEO)}/${bytes(CarLifeChannel.VIDEO)}B " +
        "media=${count(CarLifeChannel.MEDIA)}/${bytes(CarLifeChannel.MEDIA)}B " +
        "tts=${count(CarLifeChannel.TTS)}/${bytes(CarLifeChannel.TTS)}B"
}

/**
 * Fairly merges independent wireless channels without allowing a short video burst to delay
 * control or PCM admission. Each channel remains FIFO. After every priority frame, an available
 * video frame is selected before another priority frame, so the screen cannot be starved by
 * continuous media traffic.
 */
internal class CarLifeInboundFrameQueue(
    private val capacity: Int,
) {
    private val framesByChannel = Array(CarLifeChannel.RESERVED + 1) {
        ArrayDeque<CarLifeFrame>()
    }
    private var size = 0
    private var priorityDispatched = false
    private var droppedVideoFrames = 0

    init {
        require(capacity > 0)
    }

    @Synchronized
    fun offer(frame: CarLifeFrame): Boolean {
        val target = framesByChannel.getOrNull(frame.channel) ?: return false
        if (size >= capacity && !dropOldestForSpace()) {
            if (frame.channel == CarLifeChannel.VIDEO) droppedVideoFrames++
            return false
        }
        target.addLast(frame)
        size++
        (this as java.lang.Object).notifyAll()
        return true
    }

    @Synchronized
    fun consumeVideoBacklogDrop(): Boolean {
        val dropped = droppedVideoFrames > 0
        droppedVideoFrames = 0
        return dropped
    }

    @Synchronized
    fun poll(timeoutMillis: Long): CarLifeFrame? {
        require(timeoutMillis >= 0)
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            if (size == 0) {
                if (timeoutMillis == 0L) return null
                val remainingNanos = deadlineNanos - System.nanoTime()
                if (remainingNanos <= 0L) return null
                try {
                    (this as java.lang.Object).wait(
                        TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceAtLeast(1L),
                    )
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return null
                }
                continue
            }
            val frame = selectNext()
            if (frame.channel == CarLifeChannel.VIDEO && isVideoFrameStale(frame)) {
                droppedVideoFrames++
                continue
            }
            return frame
        }
    }

    @Synchronized
    fun clear() {
        framesByChannel.forEach(ArrayDeque<CarLifeFrame>::clear)
        size = 0
        priorityDispatched = false
        droppedVideoFrames = 0
        (this as java.lang.Object).notifyAll()
    }

    val currentSize: Int
        @Synchronized
        get() = size

    private fun dropOldestForSpace(): Boolean {
        val channel = DROP_PRIORITY.firstOrNull {
            framesByChannel[it].isNotEmpty()
        } ?: return false
        framesByChannel[channel].removeFirst()
        size--
        if (channel == CarLifeChannel.VIDEO) droppedVideoFrames++
        priorityDispatched = false
        return true
    }

    private fun isVideoFrameStale(frame: CarLifeFrame): Boolean =
        frame.receivedAtNanos > 0L &&
            System.nanoTime() - frame.receivedAtNanos > MAX_VIDEO_FRAME_AGE_NANOS

    private fun selectNext(): CarLifeFrame {
        val video = framesByChannel[CarLifeChannel.VIDEO]
        val priorityChannel = PRIORITY_CHANNELS.firstOrNull {
            framesByChannel[it].isNotEmpty()
        }
        val channel = when {
            priorityDispatched && video.isNotEmpty() -> CarLifeChannel.VIDEO
            priorityChannel != null -> priorityChannel
            video.isNotEmpty() -> CarLifeChannel.VIDEO
            else -> (CarLifeChannel.COMMAND..CarLifeChannel.RESERVED).first {
                framesByChannel[it].isNotEmpty()
            }
        }
        priorityDispatched = channel != CarLifeChannel.VIDEO && priorityChannel != null
        size--
        return checkNotNull(framesByChannel[channel].removeFirst())
    }

    private companion object {
        val PRIORITY_CHANNELS = intArrayOf(
            CarLifeChannel.COMMAND,
            CarLifeChannel.MEDIA,
            CarLifeChannel.TTS,
            CarLifeChannel.VOICE_RECOGNITION,
            CarLifeChannel.TOUCH,
            CarLifeChannel.RESERVED,
        )
        val DROP_PRIORITY = intArrayOf(
            CarLifeChannel.VIDEO,
            CarLifeChannel.RESERVED,
            CarLifeChannel.TOUCH,
            CarLifeChannel.TTS,
            CarLifeChannel.VOICE_RECOGNITION,
            CarLifeChannel.MEDIA,
            CarLifeChannel.COMMAND,
        )
        val MAX_VIDEO_FRAME_AGE_NANOS =
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.O_MR1) {
                1_000_000_000L
            } else {
                250_000_000L
            }
    }
}

internal fun interface CarLifeWifiSocketFactory {
    fun connect(host: String, port: Int, timeoutMillis: Long): BlockingDuplexByteStream
}

internal object AndroidCarLifeWifiSocketFactory : CarLifeWifiSocketFactory {
    override fun connect(
        host: String,
        port: Int,
        timeoutMillis: Long,
    ): BlockingDuplexByteStream {
        val socket = Socket()
        socket.tcpNoDelay = true
        socket.connect(
            InetSocketAddress(host, port),
            timeoutMillis.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt(),
        )
        return CarLifeTcpDuplexStream(socket)
    }
}

internal class CarLifeWifiFrameTransport private constructor(
    private val streams: Map<Int, BlockingDuplexByteStream>,
    private val readTimeoutMillis: Long,
    private val diagnostics: (String) -> Unit,
) : CarLifeFrameTransport {
    private val closed = AtomicBoolean(false)
    private val readers = Executors.newFixedThreadPool(streams.size) { task ->
        Thread(task, "carlife-wifi-read").apply { isDaemon = true }
    }
    private val incoming = CarLifeInboundFrameQueue(MAX_PENDING_FRAMES)
    private val ownedStreams = CopyOnWriteArrayList(streams.values)
    private val metrics = CarLifeTransportMetrics()
    private val terminalFailure = AtomicReference<Throwable?>()
    private val failedChannels =
        Collections.newSetFromMap(ConcurrentHashMap<Int, Boolean>())

    override val label = "Wi-Fi"

    init {
        streams.forEach { (channel, stream) ->
            readers.execute {
                Thread.currentThread().name =
                    "carlife-wifi-${CHANNELS.firstOrNull { it.channel == channel }?.name ?: channel}"
                runCatching {
                    Process.setThreadPriority(carLifeReceiveThreadPriority(channel))
                }
                val reader = CarLifeChannelStreamReader(stream, channel)
                try {
                    while (!closed.get()) {
                        val frame = try {
                            reader.read(readTimeoutMillis)
                        } catch (_: SocketTimeoutException) {
                            continue
                        }
                        if (!incoming.offer(frame)) {
                            Log.w(
                                TAG,
                                "Dropped CarLife ${channelName(channel)} frame: " +
                                    "receive queue could not evict",
                            )
                            continue
                        }
                        metrics.record(frame, incoming.currentSize)
                    }
                } catch (error: Throwable) {
                    if (closed.get()) return@execute
                    if (isCriticalChannel(channel)) {
                        terminalFailure.compareAndSet(null, error)
                        incoming.clear()
                        incoming.offer(FAILURE_SIGNAL)
                    } else {
                        markChannelFailed(channel, stream, error)
                    }
                }
            }
        }
    }

    override fun read(timeoutMillis: Long): CarLifeFrame {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val frame = incoming.poll(timeoutMillis)
                ?: throw SocketTimeoutException("Timed out reading CarLife Wi-Fi channels")
        if (frame === FAILURE_SIGNAL) {
            throw terminalFailure.get()
                ?: IOException("CarLife Wi-Fi channel failed without a cause")
        }
        metrics.snapshotIfDue(incoming.currentSize)?.let(::logMetrics)
        return frame
    }

    private fun logMetrics(snapshot: CarLifeTransportMetricsSnapshot) {
        val line = carLifeTransportMetricsLine(snapshot)
        Log.i(TAG, line)
        runCatching { diagnostics("[CL] [LINK] $line") }
    }

    override fun pendingWrite(frame: CarLifeFrame): CarLifePendingWrite? {
        if (failedChannels.contains(frame.channel)) return null
        val stream = streams[frame.channel] ?: return null
        val critical = isCriticalChannel(frame.channel)
        return CarLifePendingWrite(
            stream = stream,
            packet = CarLifeFrameCodec.encodeBody(frame),
            threadPriority = carLifeSendThreadPriority(frame.channel),
            terminalOnFailure = critical,
            onNonCriticalFailure = if (critical) {
                null
            } else {
                { error -> markChannelFailed(frame.channel, stream, error) }
            },
        )
    }

    override fun consumeVideoBacklogDrop(): Boolean = incoming.consumeVideoBacklogDrop()

    private fun markChannelFailed(
        channel: Int,
        stream: BlockingDuplexByteStream,
        error: Throwable,
    ) {
        if (closed.get()) return
        if (!failedChannels.add(channel)) return
        runCatching { stream.close() }
        ownedStreams.remove(stream)
        val line =
            "[CL] [LINK] optional ${channelName(channel)} channel failed; " +
                "projection continues: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
        Log.w(TAG, line)
        runCatching { diagnostics(line) }
    }

    private fun isCriticalChannel(channel: Int): Boolean =
        channel == CarLifeChannel.COMMAND || channel == CarLifeChannel.VIDEO

    private fun channelName(channel: Int): String =
        CHANNELS.firstOrNull { it.channel == channel }?.name ?: channel.toString()

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        ownedStreams.forEach { stream -> runCatching { stream.close() } }
        ownedStreams.clear()
        readers.shutdownNow()
        incoming.clear()
    }

    companion object {
        private const val TAG = "CarLifeTransport"
        private val FAILURE_SIGNAL = CarLifeFrame(
            channel = CarLifeChannel.COMMAND,
            serviceType = 0,
        )
        val CHANNELS = listOf(
            CarLifeWifiChannel(CarLifeChannel.COMMAND, 7240, "command"),
            CarLifeWifiChannel(CarLifeChannel.VIDEO, 8240, "video"),
            CarLifeWifiChannel(CarLifeChannel.MEDIA, 9240, "media"),
            CarLifeWifiChannel(CarLifeChannel.TTS, 9241, "tts"),
            CarLifeWifiChannel(CarLifeChannel.VOICE_RECOGNITION, 9242, "voice"),
            CarLifeWifiChannel(CarLifeChannel.TOUCH, 9340, "touch"),
            CarLifeWifiChannel(CarLifeChannel.RESERVED, 9440, "data"),
        )

        fun connect(
            host: String,
            socketFactory: CarLifeWifiSocketFactory = AndroidCarLifeWifiSocketFactory,
            connectTimeoutMillis: Long = CONNECT_TIMEOUT_MILLIS,
            readTimeoutMillis: Long = READ_TIMEOUT_MILLIS,
            attempts: Int = CONNECT_ATTEMPTS,
            retryDelayMillis: Long = CONNECT_RETRY_MILLIS,
            deadlineMillis: Long = CONNECT_DEADLINE_MILLIS,
            diagnostics: (String) -> Unit = {},
        ): CarLifeWifiFrameTransport {
            require(host.isNotBlank()) { "host must not be blank" }
            require(attempts > 0) { "attempts must be positive" }
            require(connectTimeoutMillis > 0) { "connectTimeoutMillis must be positive" }
            require(deadlineMillis > 0) { "deadlineMillis must be positive" }
            val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(deadlineMillis)
            var lastFailure: Throwable? = null
            for (attempt in 0 until attempts) {
                if (remainingMillis(deadlineNanos) <= 0) break
                val opened = linkedMapOf<Int, BlockingDuplexByteStream>()
                try {
                    CHANNELS.forEach { endpoint ->
                        val remaining = remainingMillis(deadlineNanos)
                        if (remaining <= 0) {
                            throw SocketTimeoutException(
                                "CarLife Wi-Fi channel deadline expired",
                            )
                        }
                        opened[endpoint.channel] = socketFactory.connect(
                            host = host,
                            port = endpoint.port,
                            timeoutMillis = minOf(connectTimeoutMillis, remaining),
                        )
                    }
                    return CarLifeWifiFrameTransport(
                        opened.toMap(),
                        readTimeoutMillis,
                        diagnostics,
                    )
                } catch (error: Throwable) {
                    opened.values.forEach { stream -> runCatching { stream.close() } }
                    lastFailure = error
                    runCatching {
                        diagnostics(
                            "[CL] [LINK] connect attempt=${attempt + 1}/$attempts failed: " +
                                "${error.javaClass.simpleName}: ${error.message.orEmpty()}",
                        )
                    }
                    if (attempt + 1 < attempts) {
                        val remaining = remainingMillis(deadlineNanos)
                        if (remaining > 0) {
                            sleepBeforeRetry(minOf(retryDelayMillis, remaining))
                        }
                    }
                }
            }
            throw IOException(
                "CarLife Wi-Fi channels unavailable within ${deadlineMillis}ms",
                lastFailure,
            )
        }

        private fun remainingMillis(deadlineNanos: Long): Long =
            TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
                .coerceAtLeast(0L)

        private fun sleepBeforeRetry(delayMillis: Long) {
            if (delayMillis <= 0) return
            try {
                Thread.sleep(delayMillis)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException(
                    "Interrupted while connecting CarLife Wi-Fi channels",
                    interrupted,
                )
            }
        }

        private const val CONNECT_TIMEOUT_MILLIS = 5_000L
        private const val CONNECT_DEADLINE_MILLIS = 20_000L
        private const val READ_TIMEOUT_MILLIS = 1_000L
        private const val CONNECT_ATTEMPTS = 6
        private const val CONNECT_RETRY_MILLIS = 500L
        private const val MAX_PENDING_FRAMES = 256
    }
}

private class CarLifeTcpDuplexStream(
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
        val output = ByteArray(maxBytes)
        val count = recvInto(output, 0, output.size, timeoutMillis) ?: return null
        return when {
            count == 0 -> ByteArray(0)
            count == output.size -> output
            else -> output.copyOf(count)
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
        val requestedTimeout = timeoutMillis.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        if (requestedTimeout != receiveTimeoutMillis) {
            socket.soTimeout = requestedTimeout
            receiveTimeoutMillis = requestedTimeout
        }
        return try {
            input.read(target, offset, maxBytes).coerceAtLeast(0)
        } catch (_: SocketTimeoutException) {
            null
        }
    }

    override fun close() {
        socket.close()
    }
}
