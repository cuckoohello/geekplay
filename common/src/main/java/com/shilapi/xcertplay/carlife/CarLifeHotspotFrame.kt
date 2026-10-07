package com.shilapi.xcertplay.carlife

import com.shilapi.xcertplay.transport.BlockingDuplexByteStream

/**
 * CarLife v4.0 Wi-Fi command/control frame layout.
 *
 * Command and touch TCP channels carry an 8-byte header:
 *   bytes[0..1] = payload length (u16 big-endian)
 *   bytes[2..3] = reserved (u16 big-endian)
 *   bytes[4..7] = service type (u32 big-endian)
 *   bytes[8..]  = protobuf payload
 *
 * Video, media, TTS, VR, and data channels use the 12-byte long header from
 * [CarLifeFrameCodec]. TCP omits only the USB outer channel/length header;
 * the port number selects the channel.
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
    stream: BlockingDuplexByteStream,
) {
    private val delegate = CarLifeChannelStreamReader(stream, CarLifeChannel.COMMAND)

    fun read(timeoutMillis: Long): CarLifeHotspotFrame {
        val frame = delegate.read(timeoutMillis)
        return CarLifeHotspotFrame(
            serviceType = frame.serviceType,
            payload = frame.payload,
        )
    }
}
