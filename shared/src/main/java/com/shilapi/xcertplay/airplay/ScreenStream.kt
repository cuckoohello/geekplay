package com.shilapi.xcertplay.airplay

import android.os.Process
import android.util.Log
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

enum class VideoCodec { H264, H265 }

/**
 * Receives one CarPlay screen stream on a TCP data port.
 *
 * Each message is a 128-byte AirPlayScreenHeader followed by a body: a clear VideoConfig
 * (avcC/hvcC) or a ChaCha20-Poly1305 sealed VideoFrame. The key is the DataStream output key
 * and the per-frame nonce is an 8-byte little-endian counter.
 */
class ScreenStream(
    key: ByteArray,
    private val report: (String) -> Unit = {},
) : Closeable {
    interface Listener {
        val wantsFrameTimestamps: Boolean
            get() = false
        fun onCodec(codec: VideoCodec) {}
        fun onConfig(codecData: ByteArray) {}
        fun onFrame(naluBytes: ByteArray) {}
        fun onFrame(naluBytes: ByteArray, senderNanos: Long, arrivalNanos: Long) =
            onFrame(naluBytes)
        fun onClosed(cause: Throwable?) {}
    }

    private val closed = AtomicBoolean(false)
    private val frameOpener = Chacha20Poly1305Opener(key)
    private var frameCounter = 0L
    private var firstFrameLogged = false
    private var server: ServerSocket? = null
    private var socket: Socket? = null
    private var thread: Thread? = null
    @Volatile private var listener: Listener = object : Listener {}

    fun listen(listener: Listener): Int {
        this.listener = listener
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
            socket = accepted
            run(accepted)
        } catch (error: Exception) {
            if (!closed.get()) listener.onClosed(error)
        }
    }

    private fun run(sock: Socket) {
        var failure: Throwable? = null
        val stats = StreamReceiveStats("video", report)
        try {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
            val input = sock.getInputStream()
            val header = ByteArray(HEADER_LEN)
            var body = ByteArray(0)
            while (!closed.get()) {
                stats.reading()
                if (!readFully(input, header)) break
                val bodySize = readU32Le(header, 0)
                if (bodySize !in 0..MAX_BODY) break
                if (body.size < bodySize) body = ByteArray(bodySize)
                if (!readFully(input, body, bodySize)) break
                val arrivalNanos =
                    if (listener.wantsFrameTimestamps) System.nanoTime() else 0L
                stats.received(header.size + bodySize)
                onMessage(header, body, bodySize, arrivalNanos)
                stats.processed()
            }
        } catch (error: Exception) {
            failure = error
        } finally {
            stats.flush(ended = true)
            if (socket === sock) socket = null
            safeClose(sock)
            if (!closed.get()) listener.onClosed(failure)
        }
    }

    private fun onMessage(
        header: ByteArray,
        body: ByteArray,
        bodySize: Int,
        arrivalNanos: Long,
    ) {
        when (header[OPCODE_OFFSET].toInt() and 0xff) {
            OP_VIDEO_FRAME -> {
                val sealed = bodySize >= ScreenCodec.TAG_SIZE
                val payload = ScreenCodec.decryptFrame(
                    frameOpener,
                    frameCounter,
                    header,
                    body,
                    bodySize,
                ).also {
                    if (sealed) frameCounter++
                }
                if (!firstFrameLogged) {
                    firstFrameLogged = true
                    Log.i(
                        TAG,
                        "video first decrypted frame sealed=$bodySize plain=${payload.size}",
                    )
                }
                val accessUnit = ScreenCodec.lengthPrefixedToAnnexB(payload)
                if (arrivalNanos > 0L) {
                    listener.onFrame(
                        accessUnit,
                        ScreenCodec.senderNanos(header),
                        arrivalNanos,
                    )
                } else {
                    listener.onFrame(accessUnit)
                }
            }
            OP_VIDEO_CONFIG -> {
                val (codec, codecData) = ScreenCodec.detectConfig(body.copyOf(bodySize))
                Log.i(TAG, "video codec config codec=$codec body=$bodySize data=${codecData.size}")
                listener.onCodec(codec)
                listener.onConfig(codecData)
            }
        }
    }

    private fun readFully(
        input: InputStream,
        output: ByteArray,
        byteCount: Int = output.size,
    ): Boolean {
        var offset = 0
        while (offset < byteCount) {
            val read = input.read(output, offset, byteCount - offset)
            if (read < 0) return false
            offset += read
        }
        return true
    }

    private companion object {
        const val TAG = "xcertplay-usb"
        const val HEADER_LEN = 128
        const val OPCODE_OFFSET = 4
        const val OP_VIDEO_FRAME = 0
        const val OP_VIDEO_CONFIG = 1
        const val MAX_BODY = 8 * 1024 * 1024
    }
}

/** Extracts the avcC/hvcC codec-data record from a VideoConfig payload. */
object ScreenCodec {
    /** Reads the little-endian NTP 32.32 frame timestamp from bytes 8 through 15. */
    fun senderNanos(header: ByteArray): Long {
        if (header.size < SENDER_TIME_OFFSET + Long.SIZE_BYTES) return 0L
        var raw = 0L
        for (index in Long.SIZE_BYTES - 1 downTo 0) {
            raw = (raw shl 8) or
                (header[SENDER_TIME_OFFSET + index].toLong() and 0xff)
        }
        return (raw ushr 32) * NANOS_PER_SECOND +
            ((raw and 0xffff_ffffL) * NANOS_PER_SECOND ushr 32)
    }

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

    /**
     * Replaces each four-byte NAL length with an Annex B start code in place.
     *
     * The payload is left untouched unless every length-prefixed NAL is valid, so malformed
     * input keeps its original bytes for the normal decoder error path.
     */
    fun lengthPrefixedToAnnexB(payload: ByteArray): ByteArray {
        if (payload.size < 4 || payload.startsWithStartCode()) return payload

        var offset = 0
        while (offset + 4 <= payload.size) {
            val length = readU32Be(payload, offset)
            offset += 4
            if (length <= 0 || offset + length > payload.size) return payload
            offset += length
        }
        if (offset != payload.size) return payload

        offset = 0
        while (offset + 4 <= payload.size) {
            val length = readU32Be(payload, offset)
            payload[offset] = 0
            payload[offset + 1] = 0
            payload[offset + 2] = 0
            payload[offset + 3] = 1
            offset += 4 + length
        }
        return payload
    }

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
    private const val SENDER_TIME_OFFSET = 8
    private const val NANOS_PER_SECOND = 1_000_000_000L
}

private fun ByteArray.startsWithStartCode(): Boolean =
    size >= 4 &&
        this[0] == 0.toByte() &&
        this[1] == 0.toByte() &&
        this[2] == 0.toByte() &&
        this[3] == 1.toByte()

private fun readU32Be(source: ByteArray, offset: Int): Int =
    ((source[offset].toInt() and 0xff) shl 24) or
        ((source[offset + 1].toInt() and 0xff) shl 16) or
        ((source[offset + 2].toInt() and 0xff) shl 8) or
        (source[offset + 3].toInt() and 0xff)

private fun readU32Le(source: ByteArray, offset: Int): Int =
    (source[offset].toInt() and 0xff) or
        ((source[offset + 1].toInt() and 0xff) shl 8) or
        ((source[offset + 2].toInt() and 0xff) shl 16) or
        ((source[offset + 3].toInt() and 0xff) shl 24)
