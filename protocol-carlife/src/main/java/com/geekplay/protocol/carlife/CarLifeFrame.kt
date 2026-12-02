package com.geekplay.protocol.carlife

import com.geekplay.transport.BlockingDuplexByteStream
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
        channel == COMMAND || channel == TOUCH || channel == RESERVED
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
        val headerBytes = bodyHeaderBytes(channel)
        require(body.size <= MAX_BODY_BYTES) {
            "CarLife frame body exceeds $MAX_BODY_BYTES bytes"
        }
        require(body.size >= headerBytes) {
            "CarLife channel $channel body is shorter than its header"
        }
        return decodeBodyParts(
            channel = channel,
            header = body.copyOfRange(0, headerBytes),
            payload = body.copyOfRange(headerBytes, body.size),
        )
    }

    internal fun decodeBodyParts(
        channel: Int,
        header: ByteArray,
        payload: ByteArray,
    ): CarLifeFrame {
        val expectedHeaderBytes = bodyHeaderBytes(channel)
        require(header.size == expectedHeaderBytes) {
            "CarLife channel $channel header has ${header.size} bytes"
        }
        require(payload.size <= MAX_BODY_BYTES - expectedHeaderBytes) {
            "CarLife frame body exceeds $MAX_BODY_BYTES bytes"
        }
        return if (CarLifeChannel.usesShortHeader(channel)) {
            require(header.size == SHORT_HEADER_BYTES) {
                "CarLife channel $channel body is shorter than its command header"
            }
            val payloadBytes = header.readUInt16(0)
            require(payload.size == payloadBytes) {
                "CarLife command payload length $payloadBytes does not match body " +
                    "${header.size + payload.size}"
            }
            CarLifeFrame(
                channel = channel,
                serviceType = header.readInt32(4),
                payload = payload,
                reserved = header.readUInt16(2),
            )
        } else {
            require(header.size == LONG_HEADER_BYTES) {
                "CarLife channel $channel body is shorter than its media header"
            }
            val payloadBytes = header.readInt32(0)
            require(payloadBytes >= 0 && payload.size == payloadBytes) {
                "CarLife media payload length $payloadBytes does not match body " +
                    "${header.size + payload.size}"
            }
            CarLifeFrame(
                channel = channel,
                serviceType = header.readInt32(8),
                payload = payload,
                timestamp = header.readInt32(4),
            )
        }
    }

    internal fun bodyHeaderBytes(channel: Int): Int {
        require(channel in CarLifeChannel.COMMAND..CarLifeChannel.RESERVED) {
            "Unsupported CarLife channel $channel"
        }
        return if (CarLifeChannel.usesShortHeader(channel)) {
            SHORT_HEADER_BYTES
        } else {
            LONG_HEADER_BYTES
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
    private val headerBytes = CarLifeFrameCodec.bodyHeaderBytes(channel)
    private val header = ByteArray(headerBytes)
    private var headerOffset = 0
    private var payload: ByteArray? = null
    private var payloadOffset = 0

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
        return try {
            CarLifeFrameCodec.decodeBodyParts(channel, header, framePayload)
        } catch (error: IllegalArgumentException) {
            throw CarLifeProtocolException(error.message ?: "Malformed CarLife frame", error)
        } finally {
            resetFrame()
        }
    }

    private fun readAvailable(
        target: ByteArray,
        targetOffset: Int,
        deadlineNanos: Long,
    ): Int {
        val remainingNanos = deadlineNanos - System.nanoTime()
        if (remainingNanos <= 0) {
            throw SocketTimeoutException("Timed out reading a CarLife channel frame")
        }
        val remainingMillis = maxOf(
            1L,
            TimeUnit.NANOSECONDS.toMillis(remainingNanos),
        )
        val count = stream.recvInto(
            target,
            targetOffset,
            target.size - targetOffset,
            remainingMillis,
        ) ?: throw SocketTimeoutException("Timed out reading a CarLife channel frame")
        if (count == 0) throw EOFException("CarLife channel transport closed")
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
}

internal class CarLifeFrameReader(
    private val stream: BlockingDuplexByteStream,
) {
    private val outerHeader = ByteArray(OUTER_HEADER_BYTES)
    private val shortInnerHeader = ByteArray(CarLifeFrameCodec.SHORT_HEADER_BYTES)
    private val longInnerHeader = ByteArray(CarLifeFrameCodec.LONG_HEADER_BYTES)
    private var outerHeaderOffset = 0
    private var frameChannel = 0
    private var framePayloadBytes = -1
    private var innerHeader: ByteArray? = null
    private var innerHeaderOffset = 0
    private var payload: ByteArray? = null
    private var payloadOffset = 0

    fun read(timeoutMillis: Long): CarLifeFrame {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val deadlineNanos = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (outerHeaderOffset < outerHeader.size) {
            outerHeaderOffset = readAvailable(outerHeader, outerHeaderOffset, deadlineNanos)
        }
        val frameInnerHeader = try {
            innerHeader ?: prepareFrame()
        } catch (error: CarLifeProtocolException) {
            resetFrame()
            throw error
        }
        while (innerHeaderOffset < frameInnerHeader.size) {
            innerHeaderOffset = readAvailable(
                frameInnerHeader,
                innerHeaderOffset,
                deadlineNanos,
            )
        }
        val framePayload = payload ?: ByteArray(framePayloadBytes).also { payload = it }
        while (payloadOffset < framePayload.size) {
            payloadOffset = readAvailable(framePayload, payloadOffset, deadlineNanos)
        }
        return try {
            CarLifeFrameCodec.decodeBodyParts(frameChannel, frameInnerHeader, framePayload)
        } catch (error: IllegalArgumentException) {
            throw CarLifeProtocolException(error.message ?: "Malformed CarLife frame", error)
        } finally {
            resetFrame()
        }
    }

    private fun prepareFrame(): ByteArray {
        val channel = outerHeader.readInt32(0)
        val bodyBytes = outerHeader.readInt32(4)
        if (bodyBytes < 0 || bodyBytes > CarLifeFrameCodec.MAX_BODY_BYTES) {
            throw CarLifeProtocolException("Invalid CarLife body length $bodyBytes")
        }
        val innerHeaderBytes = try {
            CarLifeFrameCodec.bodyHeaderBytes(channel)
        } catch (error: IllegalArgumentException) {
            throw CarLifeProtocolException(error.message ?: "Malformed CarLife frame", error)
        }
        if (bodyBytes < innerHeaderBytes) {
            throw CarLifeProtocolException(
                "CarLife channel $channel body is shorter than its header",
            )
        }
        frameChannel = channel
        framePayloadBytes = bodyBytes - innerHeaderBytes
        return if (innerHeaderBytes == CarLifeFrameCodec.SHORT_HEADER_BYTES) {
            shortInnerHeader
        } else {
            longInnerHeader
        }.also { innerHeader = it }
    }

    private fun readAvailable(
        target: ByteArray,
        targetOffset: Int,
        deadlineNanos: Long,
    ): Int {
        val remainingNanos = deadlineNanos - System.nanoTime()
        if (remainingNanos <= 0) {
            throw SocketTimeoutException("Timed out reading a CarLife frame")
        }
        val remainingMillis = maxOf(
            1L,
            TimeUnit.NANOSECONDS.toMillis(remainingNanos),
        )
        val count = stream.recvInto(
            target,
            targetOffset,
            target.size - targetOffset,
            remainingMillis,
        ) ?: throw SocketTimeoutException("Timed out reading a CarLife frame")
        if (count == 0) throw EOFException("CarLife transport closed")
        return targetOffset + count
    }

    private fun resetFrame() {
        outerHeaderOffset = 0
        frameChannel = 0
        framePayloadBytes = -1
        innerHeader = null
        innerHeaderOffset = 0
        payload = null
        payloadOffset = 0
    }

    private fun ByteArray.readInt32(offset: Int): Int =
        ((this[offset].toInt() and 0xff) shl 24) or
            ((this[offset + 1].toInt() and 0xff) shl 16) or
            ((this[offset + 2].toInt() and 0xff) shl 8) or
            (this[offset + 3].toInt() and 0xff)

    companion object {
        private const val OUTER_HEADER_BYTES = 8
    }
}

internal class CarLifeProtocolException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
