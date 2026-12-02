package com.geekplay.airplay

import android.os.Process
import android.util.Log
import com.geekplay.media.MediaCodecSupport
import com.geekplay.media.VideoCodec
import com.geekplay.media.VideoPayload
import com.geekplay.media.VideoPayloadPool
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Receives one CarPlay screen stream on a TCP data port.
 *
 * Each message is a 128-byte AirPlayScreenHeader followed by a body: a clear VideoConfig
 * (avcC/hvcC) or a ChaCha20-Poly1305 sealed VideoFrame. The key is the DataStream output key
 * and the per-frame nonce is an 8-byte little-endian counter.
 */
class ScreenStream(
    key: ByteArray,
    private val diagnosticLoggingEnabled: Boolean = false,
) : Closeable {
    interface Listener {
        fun onCodec(codec: VideoCodec) {}
        fun onConfig(codecData: ByteArray) {}
        fun onFrame(payload: VideoPayload) { payload.close() }
        fun onClosed(cause: Throwable?) {}
    }

    private var nalLengthSize = 4
    private val closed = AtomicBoolean(false)
    private val frameCounter = AtomicLong(0)
    private val firstFrameLogged = AtomicBoolean(false)
    private val frameOpener = Chacha20Poly1305Opener(key)
    private val payloadPool = VideoPayloadPool()
    private var statsStartNs = System.nanoTime()
    private var lastFrameStartNs = 0L
    private var statsFrames = 0
    private var statsWireBytes = 0L
    private var maxFrameGapNs = 0L
    private var maxBodyReadNs = 0L
    private var maxDecryptNs = 0L
    private var maxConvertNs = 0L
    private var maxSubmitNs = 0L
    private val frameGapBuckets = IntArray(FRAME_GAP_BUCKET_LIMITS_NS.size + 1)
    private var server: ServerSocket? = null
    private var socket: Socket? = null
    private var thread: Thread? = null
    @Volatile private var listener: Listener = object : Listener {}

    fun listen(listener: Listener): Int {
        this.listener = listener
        Log.i(TAG, "video decrypt backend=${frameOpener.backend}")
        val bound = ServerSocket()
        bound.reuseAddress = true
        bound.bind(InetSocketAddress(InetAddress.getByName("::"), 0))
        server = bound
        thread = Thread({ accept(bound) }, "airplay-screen").apply { isDaemon = true; start() }
        return bound.localPort
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        safeClose(socket)
        safeClose(server)
        thread?.interrupt()
    }

    private fun accept(bound: ServerSocket) {
        try {
            val accepted = bound.accept()
            // Screen frames are latency-sensitive and may arrive as a small header followed by
            // the encrypted picture. Avoid delayed-ACK interactions on older Android kernels.
            accepted.tcpNoDelay = true
            socket = accepted
            run(accepted)
        } catch (error: Exception) {
            if (!closed.get()) listener.onClosed(error)
        }
    }

    private fun run(sock: Socket) {
        var failure: Throwable? = null
        try {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
            val input = sock.getInputStream()
            val header = ByteArray(HEADER_LEN)
            var body = ByteArray(0)
            while (!closed.get()) {
                if (!readFully(input, header)) break
                val bodySize = readU32Le(header, 0)
                if (bodySize < 0 || bodySize > MAX_BODY) break
                if (body.size < bodySize) body = ByteArray(bodySize)
                val bodyReadStartNs = System.nanoTime()
                if (!readFully(input, body, bodySize)) break
                onMessage(
                    header = header,
                    body = body,
                    bodySize = bodySize,
                    bodyReadNs = System.nanoTime() - bodyReadStartNs,
                )
            }
        } catch (error: Exception) {
            failure = error
        } finally {
            if (socket === sock) socket = null
            safeClose(sock)
            if (!closed.get()) listener.onClosed(failure)
        }
    }

    private fun onMessage(
        header: ByteArray,
        body: ByteArray,
        bodySize: Int,
        bodyReadNs: Long,
    ) {
        when (header[OPCODE_OFFSET].toInt() and 0xff) {
            OP_VIDEO_FRAME -> {
                val frameStartNs =
                    if (diagnosticLoggingEnabled) System.nanoTime() else 0L
                val plainSize = if (bodySize >= ScreenCodec.TAG_SIZE) bodySize - ScreenCodec.TAG_SIZE else bodySize
                val payload = payloadPool.acquire(plainSize)
                try {
                    if (bodySize >= ScreenCodec.TAG_SIZE) {
                        val decoded = frameOpener.openCounterInto(
                            frameCounter.get(), body, 0, bodySize, header, 0, header.size,
                            payload.bytes, 0,
                        )
                        check(decoded == payload.length) { "Unexpected decrypted video length" }
                        frameCounter.incrementAndGet()
                    } else {
                        body.copyInto(payload.bytes, endIndex = bodySize)
                    }
                } catch (error: Throwable) {
                    payload.close()
                    throw error
                }
                if (firstFrameLogged.compareAndSet(false, true)) {
                    Log.i(
                        TAG,
                        "video first decrypted frame sealed=$bodySize plain=${payload.length} " +
                        "head=${payload.bytes.hexPrefix(minOf(16, payload.length))}",
                    )
                }
                val decryptedNs =
                    if (diagnosticLoggingEnabled) System.nanoTime() else 0L
                val annexB = try {
                    MediaCodecSupport.toAnnexB(payload, payloadPool, nalLengthSize, allowAnnexB = false)
                } catch (error: Throwable) {
                    payload.close()
                    throw error
                }
                val convertedNs =
                    if (diagnosticLoggingEnabled) System.nanoTime() else 0L
                try {
                    listener.onFrame(annexB)
                } catch (error: Throwable) {
                    annexB.close()
                    throw error
                }
                if (diagnosticLoggingEnabled) {
                    val submittedNs = System.nanoTime()
                    recordFrameStats(
                        frameStartNs = frameStartNs,
                        processEndNs = submittedNs,
                        wireBytes = HEADER_LEN + bodySize,
                        bodyReadNs = bodyReadNs,
                        decryptNs = decryptedNs - frameStartNs,
                        convertNs = convertedNs - decryptedNs,
                        submitNs = submittedNs - convertedNs,
                    )
                }
            }
            OP_VIDEO_CONFIG -> {
                // A header-only placeholder carries no new codec or NAL-length configuration.
                if (bodySize == 0) return
                val (codec, codecData) = ScreenCodec.detectConfig(body.copyOf(bodySize))
                Log.i(TAG, "video codec config codec=$codec body=$bodySize data=${codecData.size}")
                val lengthOffset = if (codec == VideoCodec.H265) 21 else 4
                require(codecData.size > lengthOffset) { "Truncated video configuration" }
                nalLengthSize = (codecData[lengthOffset].toInt() and 3) + 1
                require(nalLengthSize != 3) { "Reserved NAL length size" }
                listener.onCodec(codec)
                listener.onConfig(codecData)
            }
        }
    }

    private fun recordFrameStats(
        frameStartNs: Long,
        processEndNs: Long,
        wireBytes: Int,
        bodyReadNs: Long,
        decryptNs: Long,
        convertNs: Long,
        submitNs: Long,
    ) {
        if (lastFrameStartNs != 0L) {
            val gapNs = frameStartNs - lastFrameStartNs
            maxFrameGapNs = maxOf(maxFrameGapNs, gapNs)
            val bucket = FRAME_GAP_BUCKET_LIMITS_NS.indexOfFirst { gapNs <= it }
            frameGapBuckets[if (bucket >= 0) bucket else frameGapBuckets.lastIndex]++
        }
        lastFrameStartNs = frameStartNs
        statsFrames++
        statsWireBytes += wireBytes
        maxBodyReadNs = maxOf(maxBodyReadNs, bodyReadNs)
        maxDecryptNs = maxOf(maxDecryptNs, decryptNs)
        maxConvertNs = maxOf(maxConvertNs, convertNs)
        maxSubmitNs = maxOf(maxSubmitNs, submitNs)

        val elapsedNs = processEndNs - statsStartNs
        if (elapsedNs < STATS_INTERVAL_NS) return
        val seconds = elapsedNs / 1e9
        Log.i(
            TAG,
            "screen stats wireFps=${statsFrames / seconds} " +
                "wireMbps=${statsWireBytes * 8.0 / elapsedNs * 1_000.0} " +
                "gapBuckets=${frameGapBuckets.joinToString(prefix = "[", postfix = "]")} " +
                "maxGapMs=${maxFrameGapNs / 1_000_000} " +
                "maxBodyReadMs=${maxBodyReadNs / 1_000_000.0} " +
                "maxDecryptMs=${maxDecryptNs / 1_000_000.0} " +
                "maxConvertMs=${maxConvertNs / 1_000_000.0} " +
                "maxSubmitMs=${maxSubmitNs / 1_000_000.0}",
        )
        statsStartNs = processEndNs
        statsFrames = 0
        statsWireBytes = 0L
        maxFrameGapNs = 0L
        maxBodyReadNs = 0L
        maxDecryptNs = 0L
        maxConvertNs = 0L
        maxSubmitNs = 0L
        frameGapBuckets.fill(0)
    }

    private fun readFully(
        input: InputStream,
        output: ByteArray,
        length: Int = output.size,
    ): Boolean {
        if (length < 0 || length > output.size) return false
        var offset = 0
        while (offset < length) {
            val read = input.read(output, offset, length - offset)
            if (read < 0) return false
            offset += read
        }
        return true
    }

    private companion object {
        const val TAG = "geekplay-usb"
        const val HEADER_LEN = 128
        const val OPCODE_OFFSET = 4
        const val OP_VIDEO_FRAME = 0
        const val OP_VIDEO_CONFIG = 1
        const val MAX_BODY = 8 * 1024 * 1024
        const val STATS_INTERVAL_NS = 5_000_000_000L
        val FRAME_GAP_BUCKET_LIMITS_NS =
            longArrayOf(20_000_000L, 25_000_000L, 34_000_000L, 50_000_000L)
    }
}

private fun ByteArray.hexPrefix(length: Int): String =
    take(length).joinToString("") { "%02x".format(it.toInt() and 0xff) }

/** Extracts the avcC/hvcC codec-data record from a VideoConfig payload. */
object ScreenCodec {
    fun decryptFrame(key: ByteArray, counter: Long, header: ByteArray, body: ByteArray): ByteArray =
        decryptFrame(
            Chacha20Poly1305Opener(key),
            counter,
            header,
            body,
            body.size,
        )

    internal fun decryptFrame(
        opener: Chacha20Poly1305Opener,
        counter: Long,
        header: ByteArray,
        body: ByteArray,
        bodyLength: Int,
    ): ByteArray {
        require(bodyLength in 0..body.size) {
            "Invalid screen body length $bodyLength for buffer size ${body.size}"
        }
        return if (bodyLength < TAG_SIZE) {
            body.copyOf(bodyLength)
        } else {
            opener.openCounter(
                counter = counter,
                input = body,
                inputOffset = 0,
                inputLength = bodyLength,
                aad = header,
                aadOffset = 0,
                aadLength = header.size,
            )
        }
    }

    /** The wire format is length-prefixed, even when its first length happens to be one. */
    fun lengthPrefixedToAnnexB(payload: ByteArray, lengthSize: Int = 4): ByteArray =
        MediaCodecSupport.toAnnexB(payload, lengthSize, allowAnnexB = false)

    fun detectConfig(payload: ByteArray): Pair<VideoCodec, ByteArray> {
        for (index in 4..payload.size - 4) {
            val fourcc = String(payload, index, 4, Charsets.US_ASCII)
            when (fourcc) {
                "hvcC" -> return VideoCodec.H265 to payload.copyOfRange(index + 4, payload.size)
                "avcC" -> return VideoCodec.H264 to payload.copyOfRange(index + 4, payload.size)
            }
        }
        return if (looksLikeAvcC(payload)) VideoCodec.H264 to payload else VideoCodec.H265 to payload
    }

    private fun looksLikeAvcC(payload: ByteArray): Boolean {
        if (payload.size < 9) return false
        if ((payload[5].toInt() and 0x1f) < 1) return false
        val spsLength = readU16Be(payload, 6)
        if (8 + spsLength > payload.size) return false
        return (payload[8].toInt() and 0x1f) == 7
    }

    private fun readU16Be(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xff) shl 8) or (source[offset + 1].toInt() and 0xff)

    const val TAG_SIZE = 16
}

private fun readU32Le(source: ByteArray, offset: Int): Int =
    (source[offset].toInt() and 0xff) or
        ((source[offset + 1].toInt() and 0xff) shl 8) or
        ((source[offset + 2].toInt() and 0xff) shl 16) or
        ((source[offset + 3].toInt() and 0xff) shl 24)
