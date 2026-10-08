package com.shilapi.xcertplay.carlife

import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.EOFException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

internal data class CarLifeFrame(
    val channel: Int,
    val serviceType: Int,
    val payload: ByteArray = ByteArray(0),
    val timestamp: Int = 0,
    val reserved: Int = 0,
)

internal object CarLifeChannel {
    const val COMMAND = 1
    const val VIDEO = 2
    const val MEDIA = 3
    const val TTS = 4
    const val VOICE_RECOGNITION = 5
    const val TOUCH = 6
    const val RESERVED = 7

    fun usesShortHeader(channel: Int): Boolean =
        channel == COMMAND || channel == TOUCH
}

internal object CarLifeFrameCodec {
    const val MAX_BODY_BYTES = 64 * 1024 * 1024
    private const val OUTER_HEADER_BYTES = 8
    internal const val SHORT_HEADER_BYTES = 8
    internal const val LONG_HEADER_BYTES = 12

    fun encode(frame: CarLifeFrame): ByteArray {
        val body = encodeBody(frame)
        return ByteArray(OUTER_HEADER_BYTES + body.size).also { output ->
            output.writeInt32(0, frame.channel)
            output.writeInt32(4, body.size)
            body.copyInto(output, OUTER_HEADER_BYTES)
        }
    }

    fun encodeBody(frame: CarLifeFrame): ByteArray {
        require(frame.channel in CarLifeChannel.COMMAND..CarLifeChannel.RESERVED) {
            "Unsupported CarLife channel ${frame.channel}"
        }
        val innerHeaderBytes = if (CarLifeChannel.usesShortHeader(frame.channel)) {
            require(frame.payload.size <= 0xffff) {
                "CarLife command payload exceeds 65535 bytes"
            }
            require(frame.reserved in 0..0xffff) {
                "CarLife reserved field must fit in 16 bits"
            }
            SHORT_HEADER_BYTES
        } else {
            LONG_HEADER_BYTES
        }
        val bodyBytes = innerHeaderBytes + frame.payload.size
        require(bodyBytes <= MAX_BODY_BYTES) {
            "CarLife frame body exceeds $MAX_BODY_BYTES bytes"
        }

        return ByteArray(bodyBytes).also { output ->
            if (innerHeaderBytes == SHORT_HEADER_BYTES) {
                output.writeUInt16(0, frame.payload.size)
                output.writeUInt16(2, frame.reserved)
                output.writeInt32(4, frame.serviceType)
            } else {
                output.writeInt32(0, frame.payload.size)
                output.writeInt32(4, frame.timestamp)
                output.writeInt32(8, frame.serviceType)
            }
            frame.payload.copyInto(output, innerHeaderBytes)
        }
    }

    fun decode(packet: ByteArray): CarLifeFrame {
        require(packet.size >= OUTER_HEADER_BYTES) {
            "CarLife packet is shorter than its outer header"
        }
        val channel = packet.readInt32(0)
        val bodyBytes = packet.readInt32(4)
        require(bodyBytes >= 0 && bodyBytes <= MAX_BODY_BYTES) {
            "Invalid CarLife body length $bodyBytes"
        }
        require(packet.size == OUTER_HEADER_BYTES + bodyBytes) {
            "CarLife packet length ${packet.size} does not match body length $bodyBytes"
        }
        return decodeBody(channel, packet.copyOfRange(OUTER_HEADER_BYTES, packet.size))
    }

    fun decodeBody(channel: Int, body: ByteArray): CarLifeFrame {
        require(channel in CarLifeChannel.COMMAND..CarLifeChannel.RESERVED) {
            "Unsupported CarLife channel $channel"
        }
        require(body.size <= MAX_BODY_BYTES) {
            "CarLife frame body exceeds $MAX_BODY_BYTES bytes"
        }
        return if (CarLifeChannel.usesShortHeader(channel)) {
            require(body.size >= SHORT_HEADER_BYTES) {
                "CarLife channel $channel body is shorter than its command header"
            }
            val payloadBytes = body.readUInt16(0)
            require(body.size == SHORT_HEADER_BYTES + payloadBytes) {
                "CarLife command payload length $payloadBytes does not match body ${body.size}"
            }
            CarLifeFrame(
                channel = channel,
                serviceType = body.readInt32(4),
                payload = body.copyOfRange(SHORT_HEADER_BYTES, body.size),
                reserved = body.readUInt16(2),
            )
        } else {
            require(body.size >= LONG_HEADER_BYTES) {
                "CarLife channel $channel body is shorter than its media header"
            }
            val payloadBytes = body.readInt32(0)
            require(payloadBytes >= 0 && body.size == LONG_HEADER_BYTES + payloadBytes) {
                "CarLife media payload length $payloadBytes does not match body ${body.size}"
            }
            CarLifeFrame(
                channel = channel,
                serviceType = body.readInt32(8),
                payload = body.copyOfRange(LONG_HEADER_BYTES, body.size),
                timestamp = body.readInt32(4),
            )
        }
    }

    private fun ByteArray.writeUInt16(offset: Int, value: Int) {
        this[offset] = (value ushr 8).toByte()
        this[offset + 1] = value.toByte()
    }

    private fun ByteArray.writeInt32(offset: Int, value: Int) {
        this[offset] = (value ushr 24).toByte()
        this[offset + 1] = (value ushr 16).toByte()
        this[offset + 2] = (value ushr 8).toByte()
        this[offset + 3] = value.toByte()
    }

    private fun ByteArray.readUInt16(offset: Int): Int =
        ((this[offset].toInt() and 0xff) shl 8) or
            (this[offset + 1].toInt() and 0xff)

    private fun ByteArray.readInt32(offset: Int): Int =
        ((this[offset].toInt() and 0xff) shl 24) or
            ((this[offset + 1].toInt() and 0xff) shl 16) or
            ((this[offset + 2].toInt() and 0xff) shl 8) or
            (this[offset + 3].toInt() and 0xff)
}

internal class CarLifeChannelStreamReader(
    private val stream: BlockingDuplexByteStream,
    private val channel: Int,
) {
    private val headerBytes = if (CarLifeChannel.usesShortHeader(channel)) {
        CarLifeFrameCodec.SHORT_HEADER_BYTES
    } else {
        CarLifeFrameCodec.LONG_HEADER_BYTES
    }
    private val header = ByteArray(headerBytes)
    private var headerOffset = 0
    private var payload: ByteArray? = null
    private var payloadOffset = 0
    private var pending = ByteArray(0)
    private var pendingOffset = 0

    init {
        require(channel in CarLifeChannel.COMMAND..CarLifeChannel.RESERVED) {
            "Unsupported CarLife channel $channel"
        }
    }

    fun read(timeoutMillis: Long): CarLifeFrame {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val deadlineNanos = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (headerOffset < header.size) {
            headerOffset = readAvailable(header, headerOffset, deadlineNanos)
        }
        val framePayload = payload ?: run {
            val payloadBytes = if (CarLifeChannel.usesShortHeader(channel)) {
                header.readUInt16(0)
            } else {
                header.readInt32(0)
            }
            if (
                payloadBytes < 0 ||
                payloadBytes > CarLifeFrameCodec.MAX_BODY_BYTES - headerBytes
            ) {
                throw CarLifeProtocolException("Invalid CarLife payload length $payloadBytes")
            }
            ByteArray(payloadBytes).also { payload = it }
        }
        while (payloadOffset < framePayload.size) {
            payloadOffset = readAvailable(framePayload, payloadOffset, deadlineNanos)
        }
        val body = header + framePayload
        resetFrame()
        return try {
            CarLifeFrameCodec.decodeBody(channel, body)
        } catch (error: IllegalArgumentException) {
            throw CarLifeProtocolException(error.message ?: "Malformed CarLife frame", error)
        }
    }

    private fun readAvailable(
        target: ByteArray,
        targetOffset: Int,
        deadlineNanos: Long,
    ): Int {
        if (pendingOffset == pending.size) {
            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0) {
                throw SocketTimeoutException("Timed out reading a CarLife channel frame")
            }
            val remainingMillis = maxOf(
                1L,
                TimeUnit.NANOSECONDS.toMillis(remainingNanos),
            )
            val next = stream.recv(READ_CHUNK_BYTES, remainingMillis)
                ?: throw SocketTimeoutException("Timed out reading a CarLife channel frame")
            if (next.isEmpty()) throw EOFException("CarLife channel transport closed")
            pending = next
            pendingOffset = 0
        }
        val count = minOf(pending.size - pendingOffset, target.size - targetOffset)
        pending.copyInto(target, targetOffset, pendingOffset, pendingOffset + count)
        pendingOffset += count
        if (pendingOffset == pending.size) {
            pending = ByteArray(0)
            pendingOffset = 0
        }
        return targetOffset + count
    }

    private fun resetFrame() {
        headerOffset = 0
        payload = null
        payloadOffset = 0
    }

    private fun ByteArray.readUInt16(offset: Int): Int =
        ((this[offset].toInt() and 0xff) shl 8) or
            (this[offset + 1].toInt() and 0xff)

    private fun ByteArray.readInt32(offset: Int): Int =
        ((this[offset].toInt() and 0xff) shl 24) or
            ((this[offset + 1].toInt() and 0xff) shl 16) or
            ((this[offset + 2].toInt() and 0xff) shl 8) or
            (this[offset + 3].toInt() and 0xff)

    private companion object {
        const val READ_CHUNK_BYTES = 64 * 1024
    }
}

internal class CarLifeFrameReader(
    private val stream: BlockingDuplexByteStream,
) {
    private var pending = ByteArray(0)
    private var pendingOffset = 0

    fun read(timeoutMillis: Long): CarLifeFrame {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val deadlineNanos = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val outerHeader = readFully(OUTER_HEADER_BYTES, deadlineNanos)
        val channel = outerHeader.readInt32(0)
        val bodyBytes = outerHeader.readInt32(4)
        if (bodyBytes < 0 || bodyBytes > CarLifeFrameCodec.MAX_BODY_BYTES) {
            throw CarLifeProtocolException("Invalid CarLife body length $bodyBytes")
        }
        val body = readFully(bodyBytes, deadlineNanos)
        return try {
            CarLifeFrameCodec.decodeBody(channel, body)
        } catch (error: IllegalArgumentException) {
            throw CarLifeProtocolException(error.message ?: "Malformed CarLife frame", error)
        }
    }

    private fun readFully(byteCount: Int, deadlineNanos: Long): ByteArray {
        val result = ByteArray(byteCount)
        var copied = 0
        while (copied < byteCount) {
            val available = pending.size - pendingOffset
            if (available > 0) {
                val count = minOf(available, byteCount - copied)
                pending.copyInto(result, copied, pendingOffset, pendingOffset + count)
                copied += count
                pendingOffset += count
                if (pendingOffset == pending.size) {
                    pending = ByteArray(0)
                    pendingOffset = 0
                }
                continue
            }

            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0) {
                throw SocketTimeoutException("Timed out reading a CarLife frame")
            }
            val remainingMillis = maxOf(
                1L,
                TimeUnit.NANOSECONDS.toMillis(remainingNanos),
            )
            val next = stream.recv(
                READ_CHUNK_BYTES,
                remainingMillis,
            ) ?: throw SocketTimeoutException("Timed out reading a CarLife frame")
            if (next.isEmpty()) throw EOFException("CarLife transport closed")
            pending = next
            pendingOffset = 0
        }
        return result
    }

    private fun ByteArray.readInt32(offset: Int): Int =
        ((this[offset].toInt() and 0xff) shl 24) or
            ((this[offset + 1].toInt() and 0xff) shl 16) or
            ((this[offset + 2].toInt() and 0xff) shl 8) or
            (this[offset + 3].toInt() and 0xff)

    companion object {
        private const val OUTER_HEADER_BYTES = 8
        private const val READ_CHUNK_BYTES = 16 * 1024
    }
}

internal class CarLifeProtocolException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
