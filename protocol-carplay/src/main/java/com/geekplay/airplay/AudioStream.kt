package com.geekplay.airplay

import com.geekplay.media.AudioCodecKind
import com.geekplay.media.AudioFormat
import com.geekplay.media.AudioPayload
import com.geekplay.media.AudioPayloadPool
import com.geekplay.media.MainMediaAudioBuffer
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Binds the RTP data and RTCP control UDP ports for one CarPlay audio stream.
 *
 * Wire layout follows LIVI `livi_audio_stream`: one RTP packet per datagram, a 12-byte header,
 * ciphertext, a 16-byte tag, then an 8-byte little-endian nonce. The header's last eight bytes
 * (timestamp + SSRC) are the AEAD associated data.
 */
class AudioStream(
    key: ByteArray,
    private val streamType: Int = -1,
    private val remoteAddress: InetAddress? = null,
    private val remoteControlPort: Int = 0,
    private val diagnosticLoggingEnabled: Boolean = false,
) : Closeable {
    interface Listener {
        val packetDetailsRequired: Boolean
            get() = true

        fun onStarted(firstSample: Int) {}
        fun onPayload(payload: AudioPayload, sample: Int) {
            payload.close()
        }
        fun onPacket(
            wire: ByteArray,
            rtp: ByteArray?,
            sample: Int?,
            error: Throwable?,
        ) {}
    }

    private class DecodedPacket {
        var payload: AudioPayload? = null
        var sample: Int = 0
        var retransmitted: Boolean = false

        fun fill(payload: AudioPayload, sample: Int, retransmitted: Boolean) {
            check(this.payload == null)
            this.payload = payload
            this.sample = sample
            this.retransmitted = retransmitted
        }

        fun clear() {
            payload = null
            sample = 0
            retransmitted = false
        }
    }

    private val closed = AtomicBoolean(false)
    private val receivedPackets = AtomicInteger()
    private val decryptedPackets = AtomicInteger()
    private val authenticationFailures = AtomicInteger()
    private val retransmitRequests = AtomicInteger()
    private val retransmitResponses = AtomicInteger()
    private val retransmitResponseDrops = AtomicInteger()
    private val recoveredPackets = AtomicInteger()
    private val unrecoveredPackets = AtomicInteger()
    private val retransmitPackets =
        ArrayBlockingQueue<ByteArray>(MAX_PENDING_RETRANSMIT_PACKETS)
    private val opener = Chacha20Poly1305Opener(key)
    private var dataSocket: DatagramSocket? = null
    private var controlSocket: DatagramSocket? = null
    private var dataThread: Thread? = null
    private var controlThread: Thread? = null
    private var started = false

    fun listen(listener: Listener): Pair<Int, Int> {
        val data = bindAnyPort()
        val control = bindAnyPort()
        dataSocket = data
        controlSocket = control
        dataThread = Thread({ runData(data, listener) }, "airplay-audio-rx").apply {
            isDaemon = true
            start()
        }
        controlThread = Thread({ runControl(control) }, "airplay-rtcp-rx").apply {
            isDaemon = true
            start()
        }
        return data.localPort to control.localPort
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        dataSocket?.close()
        controlSocket?.close()
        dataThread?.interrupt()
        controlThread?.interrupt()
    }

    private fun runData(socket: DatagramSocket, listener: Listener) {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
        } catch (error: SecurityException) {
            android.util.Log.w(TAG, "audio receive thread priority unavailable", error)
        }
        val buffer = ByteArray(DATAGRAM_BYTES)
        val packet = DatagramPacket(buffer, buffer.size)
        val reorderBuffer = AudioRtpReorderBuffer<DecodedPacket>(
            maximumPendingPackets = MAX_PENDING_REORDER_PACKETS,
        )
        val payloadPool = AudioPayloadPool(
            capacity = AUDIO_PAYLOAD_POOL_SIZE,
            payloadCapacity = MAX_AUDIO_PAYLOAD_BYTES,
        )
        val decodedPacketPool = java.util.ArrayDeque<DecodedPacket>(
            MAX_PENDING_REORDER_PACKETS + 1,
        ).apply {
            repeat(MAX_PENDING_REORDER_PACKETS + 1) { addLast(DecodedPacket()) }
        }
        var intervalReceived = 0
        var intervalMissing = 0
        var intervalOutOfOrder = 0
        var intervalAuthenticationFailures = 0
        var previousArrivalNs = 0L
        var maximumArrivalGapNs = 0L
        var intervalDecryptNs = 0L
        var maximumDecryptNs = 0L
        var statsStartNs = System.nanoTime()
        var transportExpectedSequence: Int? = null

        fun maybeLogTransportStats(nowNs: Long) {
            if (!diagnosticLoggingEnabled) return
            if (nowNs - statsStartNs < TRANSPORT_STATS_INTERVAL_NS) return
            logTransportStats(
                intervalReceived,
                intervalMissing,
                intervalOutOfOrder,
                intervalAuthenticationFailures,
                maximumArrivalGapNs,
                intervalDecryptNs,
                maximumDecryptNs,
            )
            intervalReceived = 0
            intervalMissing = 0
            intervalOutOfOrder = 0
            intervalAuthenticationFailures = 0
            maximumArrivalGapNs = 0
            intervalDecryptNs = 0
            maximumDecryptNs = 0
            statsStartNs = nowNs
        }

        fun applySequenceUpdate(update: AudioRtpReorderUpdate) {
            update.resend?.let { request ->
                requestRetransmission(
                    socket = checkNotNull(controlSocket),
                    firstSequence = request.firstSequence,
                    count = request.count,
                )
            }
            if (update.skippedPackets > 0) {
                unrecoveredPackets.addAndGet(update.skippedPackets)
            }
            while (true) {
                val decoded = reorderBuffer.pollReady() ?: break
                val payload = requireNotNull(decoded.payload)
                try {
                    if (decoded.retransmitted) recoveredPackets.incrementAndGet()
                    if (!started) {
                        started = true
                        listener.onStarted(decoded.sample)
                    }
                    listener.onPayload(payload, decoded.sample)
                } catch (error: Throwable) {
                    runCatching { payload.close() }
                    throw error
                } finally {
                    decoded.clear()
                    decodedPacketPool.addLast(decoded)
                }
            }
        }

        fun processPacket(
            source: ByteArray,
            sourceOffset: Int,
            wireLength: Int,
            retransmitted: Boolean,
        ) {
            val wireEnd = sourceOffset + wireLength
            val packetNumber =
                if (retransmitted) receivedPackets.get() else receivedPackets.incrementAndGet()
            if (wireLength < RTP_HEADER_LEN + TAIL_LEN) {
                if (packetNumber <= 1) {
                    android.util.Log.w(
                        TAG,
                        "audio stream type=$streamType short packet bytes=$wireLength",
                    )
                }
                if (listener.packetDetailsRequired) {
                    listener.onPacket(
                        source.copyOfRange(sourceOffset, wireEnd),
                        null,
                        null,
                        IOException("audio packet shorter than RTP header plus tail"),
                    )
                }
                return
            }

            val arrivalNs = System.nanoTime()
            val sequence = readU16Be(source, sourceOffset + 2)
            if (!retransmitted) {
                if (diagnosticLoggingEnabled && previousArrivalNs != 0L) {
                    maximumArrivalGapNs = maxOf(maximumArrivalGapNs, arrivalNs - previousArrivalNs)
                }
                previousArrivalNs = arrivalNs
                if (diagnosticLoggingEnabled) intervalReceived++
                val expected = transportExpectedSequence
                if (expected != null) {
                    val delta = (sequence - expected) and RTP_SEQUENCE_MASK
                    when {
                        delta == 0 -> Unit
                        delta < RTP_SEQUENCE_HALF_RANGE ->
                            if (diagnosticLoggingEnabled) intervalMissing += delta
                        else -> if (diagnosticLoggingEnabled) intervalOutOfOrder++
                    }
                    if (delta < RTP_SEQUENCE_HALF_RANGE) {
                        transportExpectedSequence = (sequence + 1) and RTP_SEQUENCE_MASK
                    }
                } else {
                    transportExpectedSequence = (sequence + 1) and RTP_SEQUENCE_MASK
                }
            }

            val packetDetails = if (listener.packetDetailsRequired) {
                source.copyOfRange(sourceOffset, wireEnd)
            } else {
                null
            }
            val sealedOffset = sourceOffset + RTP_HEADER_LEN
            val sealedEnd = wireEnd - NONCE_LEN
            val sample = readU32Be(source, sourceOffset + 4)
            val payload = payloadPool.acquire()
            val decryptStartNs = if (diagnosticLoggingEnabled) System.nanoTime() else 0L
            try {
                val payloadLength = opener.openCounterInto(
                    counter = readU64Le(source, sealedEnd),
                    input = source,
                    inputOffset = sealedOffset,
                    inputLength = sealedEnd - sealedOffset,
                    aad = source,
                    aadOffset = sourceOffset + 4,
                    aadLength = RTP_HEADER_LEN - 4,
                    output = payload.storage,
                    outputOffset = 0,
                )
                payload.complete(payloadLength)
                if (diagnosticLoggingEnabled) {
                    val decryptNs = System.nanoTime() - decryptStartNs
                    intervalDecryptNs += decryptNs
                    maximumDecryptNs = maxOf(maximumDecryptNs, decryptNs)
                }
            } catch (error: Exception) {
                payload.close()
                val failureNumber = authenticationFailures.incrementAndGet()
                if (diagnosticLoggingEnabled) intervalAuthenticationFailures++
                if (failureNumber == 1) {
                    val failureWire =
                        packetDetails ?: source.copyOfRange(sourceOffset, wireEnd)
                    android.util.Log.w(
                        TAG,
                        "audio stream type=$streamType first decrypt failure " +
                            "wire=${failureWire.toHexString()}",
                        error,
                    )
                }
                if (packetDetails != null) {
                    listener.onPacket(packetDetails, null, sample, error)
                }
                maybeLogTransportStats(arrivalNs)
                return
            }
            val decryptedNumber = decryptedPackets.incrementAndGet()
            if (decryptedNumber == 1) {
                android.util.Log.i(
                    TAG,
                    "audio stream type=$streamType packet=$decryptedNumber sample=$sample " +
                        "wireBytes=$wireLength payloadBytes=${payload.length} " +
                        "payloadHead=${payload.bytes.copyOf(minOf(payload.length, 16)).toHexString()}",
                )
            }
            if (packetDetails != null) {
                val rtp = ByteArray(RTP_HEADER_LEN + payload.length)
                source.copyInto(
                    destination = rtp,
                    destinationOffset = 0,
                    startIndex = sourceOffset,
                    endIndex = sourceOffset + RTP_HEADER_LEN,
                )
                payload.bytes.copyInto(rtp, RTP_HEADER_LEN, 0, payload.length)
                listener.onPacket(packetDetails, rtp, sample, null)
            }
            val decoded = checkNotNull(decodedPacketPool.pollFirst()) {
                "Audio reorder packet pool exhausted"
            }
            decoded.fill(payload, sample, retransmitted)
            val update = reorderBuffer.offer(
                sequence = sequence,
                value = decoded,
                nowNs = arrivalNs,
            )
            if (!update.accepted) {
                payload.close()
                decoded.clear()
                decodedPacketPool.addLast(decoded)
            }
            applySequenceUpdate(update)
            maybeLogTransportStats(arrivalNs)
        }

        try {
            while (!closed.get()) {
                while (true) {
                    val retransmitted = retransmitPackets.poll() ?: break
                    processPacket(
                        source = retransmitted,
                        sourceOffset = 0,
                        wireLength = retransmitted.size,
                        retransmitted = true,
                    )
                }
                applySequenceUpdate(reorderBuffer.tick(System.nanoTime()))
                socket.soTimeout =
                    if (reorderBuffer.hasPendingGap) RETRANSMIT_POLL_MILLIS else 0
                packet.length = buffer.size
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    if (closed.get()) return else continue
                }
                processPacket(packet.data, packet.offset, packet.length, retransmitted = false)
            }
        } finally {
            reorderBuffer.clear { decoded ->
                decoded.payload?.close()
                decoded.clear()
            }
            retransmitPackets.clear()
        }
    }

    private fun logTransportStats(
        received: Int,
        missing: Int,
        outOfOrder: Int,
        authenticationFailures: Int,
        maximumArrivalGapNs: Long,
        decryptNs: Long,
        maximumDecryptNs: Long,
    ) {
        android.util.Log.i(
            TAG,
            "audio transport stats type=$streamType received=$received missing=$missing " +
                "outOfOrder=$outOfOrder authFailures=$authenticationFailures " +
                "maxArrivalGapMs=${maximumArrivalGapNs / NANOS_PER_MILLISECOND} " +
                "decryptAvgUs=${if (received == 0) 0 else decryptNs / received / 1_000} " +
                "decryptMaxUs=${maximumDecryptNs / 1_000} " +
                "resendRequests=${retransmitRequests.get()} " +
                "resendResponses=${retransmitResponses.get()} " +
                "recovered=${recoveredPackets.get()} " +
                "unrecovered=${unrecoveredPackets.get()}",
        )
    }

    private fun requestRetransmission(
        socket: DatagramSocket,
        firstSequence: Int,
        count: Int,
    ) {
        val address = remoteAddress ?: return
        if (remoteControlPort !in 1..0xffff || count <= 0) return
        val requestNumber = retransmitRequests.getAndIncrement() and RTP_SEQUENCE_MASK
        val request = audioRetransmitRequest(
            requestSequence = requestNumber,
            firstMissingSequence = firstSequence,
            missingCount = count,
        )
        runCatching {
            socket.send(
                DatagramPacket(
                    request,
                    request.size,
                    address,
                    remoteControlPort,
                ),
            )
        }.onFailure { error ->
            android.util.Log.w(
                TAG,
                "audio retransmit request failed type=$streamType " +
                    "first=$firstSequence count=$count",
                error,
            )
        }
    }

    private fun runControl(socket: DatagramSocket) {
        val buffer = ByteArray(DATAGRAM_BYTES)
        while (!closed.get()) {
            try {
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                if (packet.length >= RETRANSMIT_REPLY_PREFIX_BYTES &&
                    buffer[1].toInt() and RTP_PAYLOAD_TYPE_MASK == RETRANSMIT_REPLY_TYPE
                ) {
                    val innerPacket = buffer.copyOfRange(
                        packet.offset + RETRANSMIT_REPLY_PREFIX_BYTES,
                        packet.offset + packet.length,
                    )
                    val queued = retransmitPackets.offer(innerPacket)
                    val responses = retransmitResponses.incrementAndGet()
                    if (!queued) {
                        val drops = retransmitResponseDrops.incrementAndGet()
                        if (drops == 1) {
                            android.util.Log.w(
                                TAG,
                                "audio retransmit response queue full type=$streamType",
                            )
                        }
                    }
                    if (responses == 1) {
                        android.util.Log.i(
                            TAG,
                            "audio retransmit response received type=$streamType " +
                                "bytes=${packet.length}",
                        )
                    }
                }
            } catch (_: Exception) {
                if (closed.get()) return
            }
        }
    }

    private fun bindAnyPort(): DatagramSocket {
        val socket = DatagramSocket(null)
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(InetAddress.getByName("::"), 0))
        return socket
    }

    private fun readU16Be(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xff) shl 8) or
            (source[offset + 1].toInt() and 0xff)

    private fun readU32Be(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xff) shl 24) or
            ((source[offset + 1].toInt() and 0xff) shl 16) or
            ((source[offset + 2].toInt() and 0xff) shl 8) or
            (source[offset + 3].toInt() and 0xff)

    private fun readU64Le(source: ByteArray, offset: Int): Long {
        var value = 0L
        for (index in 7 downTo 0) {
            value = (value shl 8) or (source[offset + index].toLong() and 0xff)
        }
        return value
    }

    private fun ByteArray.toHexString(): String =
        joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private companion object {
        const val TAG = "geekplay-usb"
        const val DATAGRAM_BYTES = 4_096
        const val RTP_HEADER_LEN = 12
        const val TAG_LEN = 16
        const val NONCE_LEN = 8
        const val TAIL_LEN = TAG_LEN + NONCE_LEN
        const val RTP_SEQUENCE_MASK = 0xffff
        const val RTP_SEQUENCE_HALF_RANGE = 0x8000
        const val RTP_PAYLOAD_TYPE_MASK = 0x7f
        const val RETRANSMIT_REPLY_TYPE = 86
        const val RETRANSMIT_REPLY_PREFIX_BYTES = 4
        const val MAX_RETRANSMIT_PACKETS = 64
        const val MAX_PENDING_RETRANSMIT_PACKETS = 128
        const val MAX_PENDING_REORDER_PACKETS = 64
        const val MAX_AUDIO_PAYLOAD_BYTES = DATAGRAM_BYTES
        const val MAX_QUEUED_RENDER_PACKETS = 64
        const val AUDIO_PAYLOAD_POOL_SIZE =
            MAX_PENDING_REORDER_PACKETS + MAX_QUEUED_RENDER_PACKETS + 2
        const val RETRANSMIT_POLL_MILLIS = 5
        const val NANOS_PER_MILLISECOND = 1_000_000L
        const val TRANSPORT_STATS_INTERVAL_NS = 30_000_000_000L
    }
}

internal data class AudioRtpResendRequest(
    val firstSequence: Int,
    val count: Int,
)

internal data class AudioRtpReorderUpdate(
    val resend: AudioRtpResendRequest? = null,
    val skippedPackets: Int = 0,
    val latePacket: Boolean = false,
    val accepted: Boolean = true,
) {
    companion object {
        val NONE = AudioRtpReorderUpdate()
        val LATE = AudioRtpReorderUpdate(latePacket = true, accepted = false)
        val DUPLICATE = AudioRtpReorderUpdate(accepted = false)
    }
}

internal class AudioRtpReorderBuffer<T : Any>(
    private val maximumPendingPackets: Int = 64,
    private val maximumWaitNanos: Long = DEFAULT_MAXIMUM_WAIT_NANOS,
    private val resendIntervalNanos: Long = 15_000_000L,
    private val maximumResendAttempts: Int = 3,
) {
    private val pending = HashMap<Int, T>()
    private val ready = java.util.ArrayDeque<T>(maximumPendingPackets + 1)
    private var expected: Int? = null
    private var gapStartedNs = 0L
    private var lastResendNs = 0L
    private var resendAttempts = 0
    private var requestedUntilSequence: Int? = null

    val expectedSequence: Int?
        get() = expected

    val hasPendingGap: Boolean
        get() = pending.isNotEmpty()

    internal val maximumWaitDurationNanos: Long
        get() = maximumWaitNanos

    fun pollReady(): T? = ready.pollFirst()

    fun clear(release: (T) -> Unit) {
        while (true) release(ready.pollFirst() ?: break)
        pending.values.forEach(release)
        pending.clear()
        expected = null
        gapStartedNs = 0L
        lastResendNs = 0L
        resendAttempts = 0
        requestedUntilSequence = null
    }

    fun offer(sequence: Int, value: T, nowNs: Long): AudioRtpReorderUpdate {
        require(sequence in 0..RTP_SEQUENCE_MASK)
        val expectedSequence = expected
        if (expectedSequence == null) {
            expected = increment(sequence)
            ready.addLast(value)
            return AudioRtpReorderUpdate.NONE
        }

        val distance = forwardDistance(expectedSequence, sequence)
        if (distance >= RTP_SEQUENCE_HALF_RANGE) {
            return AudioRtpReorderUpdate.LATE
        }
        if (distance == 0) {
            ready.addLast(value)
            expected = increment(expectedSequence)
            drainReady()
            return finishUpdate(nowNs)
        }

        if (pending.containsKey(sequence)) return AudioRtpReorderUpdate.DUPLICATE
        pending[sequence] = value
        if (gapStartedNs == 0L) gapStartedNs = nowNs
        return if (
            pending.size >= maximumPendingPackets ||
            nowNs - gapStartedNs >= maximumWaitNanos
        ) {
            skipGap(nowNs)
        } else {
            update(resend = resendIfDue(nowNs))
        }
    }

    fun tick(nowNs: Long): AudioRtpReorderUpdate {
        if (pending.isEmpty()) return AudioRtpReorderUpdate.NONE
        return if (nowNs - gapStartedNs >= maximumWaitNanos) {
            skipGap(nowNs)
        } else {
            update(resend = resendIfDue(nowNs))
        }
    }

    private fun skipGap(nowNs: Long): AudioRtpReorderUpdate {
        val expectedSequence = checkNotNull(expected)
        val nearest = pending.keys.minByOrNull {
            forwardDistance(expectedSequence, it)
        } ?: return AudioRtpReorderUpdate.NONE
        val skipped = forwardDistance(expectedSequence, nearest)
        expected = nearest
        drainReady()
        return finishUpdate(nowNs, skipped)
    }

    private fun drainReady() {
        while (true) {
            val sequence = checkNotNull(expected)
            val value = pending.remove(sequence) ?: return
            ready.addLast(value)
            expected = increment(sequence)
        }
    }

    private fun finishUpdate(
        nowNs: Long,
        skippedPackets: Int = 0,
    ): AudioRtpReorderUpdate {
        if (pending.isEmpty()) {
            gapStartedNs = 0L
            lastResendNs = 0L
            resendAttempts = 0
            requestedUntilSequence = null
            return update(skippedPackets = skippedPackets)
        }
        val requestedUntil = requestedUntilSequence
        if (requestedUntil != null) {
            val remaining = forwardDistance(checkNotNull(expected), requestedUntil)
            if (remaining == 0 || remaining >= RTP_SEQUENCE_HALF_RANGE) {
                gapStartedNs = nowNs
                lastResendNs = 0L
                resendAttempts = 0
                requestedUntilSequence = null
            }
        }
        return update(
            resend = resendIfDue(nowNs),
            skippedPackets = skippedPackets,
        )
    }

    private fun update(
        resend: AudioRtpResendRequest? = null,
        skippedPackets: Int = 0,
    ): AudioRtpReorderUpdate =
        if (resend == null && skippedPackets == 0) {
            AudioRtpReorderUpdate.NONE
        } else {
            AudioRtpReorderUpdate(
                resend = resend,
                skippedPackets = skippedPackets,
            )
        }

    private fun resendIfDue(nowNs: Long): AudioRtpResendRequest? {
        val expectedSequence = expected ?: return null
        if (resendAttempts >= maximumResendAttempts) return null
        if (resendAttempts > 0 && nowNs - lastResendNs < resendIntervalNanos) return null
        val requestedUntil = requestedUntilSequence
            ?: pending.keys.minByOrNull {
                forwardDistance(expectedSequence, it)
            }?.also { requestedUntilSequence = it }
            ?: return null
        val missing = forwardDistance(expectedSequence, requestedUntil)
        if (missing <= 0 || missing >= RTP_SEQUENCE_HALF_RANGE) return null
        resendAttempts++
        lastResendNs = nowNs
        return AudioRtpResendRequest(
            firstSequence = expectedSequence,
            count = minOf(missing, MAX_RETRANSMIT_PACKETS),
        )
    }

    private fun increment(sequence: Int): Int = (sequence + 1) and RTP_SEQUENCE_MASK

    private fun forwardDistance(from: Int, to: Int): Int =
        (to - from) and RTP_SEQUENCE_MASK

    private companion object {
        const val RTP_SEQUENCE_MASK = 0xffff
        const val RTP_SEQUENCE_HALF_RANGE = 0x8000
        const val MAX_RETRANSMIT_PACKETS = 64
        val DEFAULT_MAXIMUM_WAIT_NANOS =
            TimeUnit.MILLISECONDS.toNanos(
                MainMediaAudioBuffer.MIN_DURATION_MS.toLong(),
            ) / 3L
    }
}

internal fun audioRetransmitRequest(
    requestSequence: Int,
    firstMissingSequence: Int,
    missingCount: Int,
): ByteArray {
    require(requestSequence in 0..0xffff)
    require(firstMissingSequence in 0..0xffff)
    require(missingCount in 1..0xffff)
    return ByteArray(8).apply {
        this[0] = 0x80.toByte()
        this[1] = 0xd5.toByte()
        writeU16Be(2, requestSequence)
        writeU16Be(4, firstMissingSequence)
        writeU16Be(6, missingCount)
    }
}

private fun ByteArray.writeU16Be(offset: Int, value: Int) {
    this[offset] = (value ushr 8).toByte()
    this[offset + 1] = value.toByte()
}

/** Maps the phone's negotiated audioFormat bits to a decode/render format. */
object AudioStreamCodec {
    /**
     * The RTP clock the iPhone uses for an Opus stream. Siri (0x20000000) counts at 24 kHz and
     * advances 480 ticks per 20 ms; the microphone uplink must count on the same clock.
     */
    fun opusClockRate(bits: Long): Int = when {
        bits and 0x40000000L != 0L -> 48_000
        bits and 0x20000000L != 0L -> 24_000
        bits and 0x10000000L != 0L -> 16_000
        else -> 48_000
    }

    fun fromFormatBits(bits: Long, payloadType: Int, audioType: String = "media"): AudioFormat {
        val isAacLc = (bits and (AAC_LC_44K_STEREO or AAC_LC_48K_STEREO)) != 0L
        val isOpus = (bits and OPUS_MONO) != 0L
        val pcm = PCM_FORMAT[bits]
        return when {
            isOpus -> AudioFormat(AudioCodecKind.OPUS, 48_000, 1, payloadType, audioType)
            isAacLc -> AudioFormat(
                AudioCodecKind.AAC_LC,
                if ((bits and AAC_LC_48K_STEREO) != 0L) 48_000 else 44_100,
                2,
                payloadType,
                audioType,
            )
            pcm != null -> AudioFormat(AudioCodecKind.LPCM, pcm.first, pcm.second, payloadType, audioType)
            else -> AudioFormat(AudioCodecKind.LPCM, 44_100, 2, payloadType, audioType)
        }
    }

    private const val AAC_LC_44K_STEREO = 0x400000L
    private const val AAC_LC_48K_STEREO = 0x800000L
    private const val OPUS_MONO = 0x10000000L or 0x20000000L or 0x40000000L

    private val PCM_FORMAT = mapOf(
        0x4L to (8_000 to 1),
        0x8L to (8_000 to 2),
        0x10L to (16_000 to 1),
        0x20L to (16_000 to 2),
        0x40L to (24_000 to 1),
        0x80L to (24_000 to 2),
        0x100L to (32_000 to 1),
        0x200L to (32_000 to 2),
        0x400L to (44_100 to 1),
        0x800L to (44_100 to 2),
        0x4000L to (48_000 to 1),
        0x8000L to (48_000 to 2),
    )
}
