package com.shilapi.xcertplay.carlife

import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.EOFException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * CarLife v4.0 Wi-Fi hotspot frame layout.
 *
 * Each TCP channel carries frames with a single 8-byte header:
 *   bytes[0..1] = payload length (u16 big-endian)
 *   bytes[2..3] = reserved (u16 big-endian)
 *   bytes[4..7] = service type (u32 big-endian)
 *   bytes[8..]  = protobuf payload
 *
 * Unlike the USB bulk layout there is no outer channel/length header; the
 * TCP port number implicitly selects the channel (7240 = COMMAND, 8240 =
 * VIDEO, etc.). Verified against Honor NTH-AN00 + com.hihonor.auto 8.0.0.335
 * on 2026-10-07.
 */
internal object CarLifeHotspotFrameCodec {
    const val HEADER_BYTES = 8
    const val MAX_PAYLOAD_BYTES = 0xFFFF

    fun encode(serviceType: Int, payload: ByteArray): ByteArray {
        require(payload.size <= MAX_PAYLOAD_BYTES) {
            "CarLife hotspot payload exceeds $MAX_PAYLOAD_BYTES bytes"
        }
        require(serviceType in 0..Int.MAX_VALUE) {
            "CarLife hotspot service type must be non-negative"
        }
        return ByteArray(HEADER_BYTES + payload.size).also { output ->
            output.writeUInt16(0, payload.size)
            output.writeUInt16(2, 0)
            output.writeInt32(4, serviceType)
            payload.copyInto(output, HEADER_BYTES)
        }
    }

    fun decode(packet: ByteArray): CarLifeHotspotFrame {
        require(packet.size >= HEADER_BYTES) {
            "CarLife hotspot packet is shorter than its header"
        }
        val payloadBytes = packet.readUInt16(0)
        val serviceType = packet.readInt32(4)
        require(packet.size == HEADER_BYTES + payloadBytes) {
            "CarLife hotspot payload length $payloadBytes does not match packet ${packet.size}"
        }
        return CarLifeHotspotFrame(
            serviceType = serviceType,
            payload = packet.copyOfRange(HEADER_BYTES, packet.size),
        )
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

internal data class CarLifeHotspotFrame(
    val serviceType: Int,
    val payload: ByteArray = ByteArray(0),
)

internal class CarLifeHotspotStreamReader(
    private val stream: BlockingDuplexByteStream,
) {
    private var pending = ByteArray(0)
    private var pendingOffset = 0

    fun read(timeoutMillis: Long): CarLifeHotspotFrame {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val deadlineNanos = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val header = readFully(CarLifeHotspotFrameCodec.HEADER_BYTES, deadlineNanos)
        val payloadLen = ((header[0].toInt() and 0xff) shl 8) or
            (header[1].toInt() and 0xff)
        val serviceType = ((header[4].toInt() and 0xff) shl 24) or
            ((header[5].toInt() and 0xff) shl 16) or
            ((header[6].toInt() and 0xff) shl 8) or
            (header[7].toInt() and 0xff)
        if (payloadLen < 0 || payloadLen > CarLifeHotspotFrameCodec.MAX_PAYLOAD_BYTES) {
            throw CarLifeProtocolException(
                "Invalid CarLife hotspot payload length $payloadLen",
            )
        }
        val payload = if (payloadLen == 0) {
            ByteArray(0)
        } else {
            readFully(payloadLen, deadlineNanos)
        }
        return CarLifeHotspotFrame(serviceType = serviceType, payload = payload)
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
                throw SocketTimeoutException("Timed out reading a CarLife hotspot frame")
            }
            val remainingMillis = maxOf(
                1L,
                TimeUnit.NANOSECONDS.toMillis(remainingNanos),
            )
            val next = stream.recv(READ_CHUNK_BYTES, remainingMillis)
                ?: throw SocketTimeoutException("Timed out reading a CarLife hotspot frame")
            if (next.isEmpty()) throw EOFException("CarLife hotspot transport closed")
            pending = next
            pendingOffset = 0
        }
        return result
    }

    companion object {
        private const val READ_CHUNK_BYTES = 16 * 1024
    }
}
