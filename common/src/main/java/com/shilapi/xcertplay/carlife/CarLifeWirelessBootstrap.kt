package com.shilapi.xcertplay.carlife

import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.EOFException
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

internal data class CarLifeWirelessFrame(
    val serviceType: Int,
    val payload: ByteArray,
)

internal class CarLifeWirelessFrameReader(
    private val stream: BlockingDuplexByteStream,
) {
    fun read(timeoutMillis: Long): CarLifeWirelessFrame {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val header = readExact(FRAME_HEADER_SIZE, deadline)
        val payloadSize = ((header[0].toInt() and 0xff) shl 8) or
            (header[1].toInt() and 0xff)
        val serviceType =
            ((header[4].toInt() and 0xff) shl 24) or
                ((header[5].toInt() and 0xff) shl 16) or
                ((header[6].toInt() and 0xff) shl 8) or
                (header[7].toInt() and 0xff)
        return CarLifeWirelessFrame(
            serviceType = serviceType,
            payload = readExact(payloadSize, deadline),
        )
    }

    private fun readExact(size: Int, deadlineNanos: Long): ByteArray {
        if (size == 0) return ByteArray(0)
        val output = ByteArray(size)
        var offset = 0
        while (offset < output.size) {
            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0) throw SocketTimeoutException("CarLife SPP frame timed out")
            val remainingMillis = TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceAtLeast(1)
            val chunk = stream.recv(output.size - offset, remainingMillis)
                ?: throw SocketTimeoutException("CarLife SPP frame timed out")
            if (chunk.isEmpty()) throw EOFException("CarLife SPP stream closed")
            chunk.copyInto(output, destinationOffset = offset)
            offset += chunk.size
        }
        return output
    }

    private companion object {
        const val FRAME_HEADER_SIZE = 8
    }
}

internal object CarLifeWirelessBootstrapCodec {
    const val COMMUNICATION_READY = 10
    const val WIRELESS_INFO_REQUEST = 1_048_577
    const val WIRELESS_INFO_RESPONSE = 1_081_346
    const val WIRELESS_TARGET_REQUEST = 1_048_580
    const val WIRELESS_TARGET_RESPONSE = 1_081_349
    const val WIRELESS_IP_REQUEST = 1_081_350
    const val WIRELESS_IP_RESPONSE = 1_048_583
    const val WIRELESS_STATUS_RESPONSE = 1_048_584
    const val WIRELESS_BLUETOOTH_AUDIO_ENABLE = 1_081_361

    fun isKnownService(serviceType: Int): Boolean =
        serviceType == COMMUNICATION_READY ||
            serviceType == WIRELESS_INFO_REQUEST ||
            serviceType == WIRELESS_TARGET_REQUEST ||
            serviceType == WIRELESS_IP_RESPONSE ||
            serviceType == WIRELESS_STATUS_RESPONSE ||
            serviceType == WIRELESS_BLUETOOTH_AUDIO_ENABLE

    fun infoResponse(
        wirelessType: Int = WIRELESS_TYPE_WIFI_DIRECT,
        wifiFrequency: Int = WIFI_FREQUENCY_5_GHZ,
    ): ByteArray = frame(
        WIRELESS_INFO_RESPONSE,
        protobufVarIntField(1, wirelessType) + protobufVarIntField(2, wifiFrequency),
    )

    fun targetResponse(peerDeviceName: String): ByteArray {
        require(peerDeviceName.isNotBlank()) { "peerDeviceName must not be blank" }
        val name = peerDeviceName.toByteArray(Charsets.UTF_8)
        require(name.size <= MAX_PROTOBUF_STRING_SIZE) { "peerDeviceName is too long" }
        return frame(
            WIRELESS_TARGET_RESPONSE,
            protobufStringField(1, name) + protobufStringField(2, ByteArray(0)),
        )
    }

    fun ipRequest(): ByteArray = frame(WIRELESS_IP_REQUEST, ByteArray(0))

    fun phoneIpv4(payload: ByteArray): String {
        return phoneIpv4OrNull(payload)
            ?: throw IOException("CarLife wireless IP response has no IP address")
    }

    fun phoneIpv4OrNull(payload: ByteArray): String? {
        val value = protobufString(payload, fieldNumber = 1)
            ?.takeUnless(String::isEmpty)
            ?: return null
        val address = parseNumericIpv4(value)
            ?: throw IOException("CarLife wireless IP response is not a numeric IPv4 address")
        return address.hostAddress
            ?: throw IOException("CarLife wireless IP response has no textual address")
    }

    fun wirelessStatus(payload: ByteArray): Int {
        var offset = 0
        while (offset < payload.size) {
            val key = readVarInt(payload, offset)
            offset = key.nextOffset
            val number = (key.value ushr 3).toInt()
            when ((key.value and 0x07).toInt()) {
                PROTOBUF_VARINT -> {
                    val value = readVarInt(payload, offset)
                    offset = value.nextOffset
                    if (number == 1) {
                        if (value.value > Int.MAX_VALUE) {
                            throw IOException("CarLife wireless status is out of range")
                        }
                        return value.value.toInt()
                    }
                }
                PROTOBUF_FIXED_64 -> offset = checkedAdvance(payload, offset, 8)
                PROTOBUF_LENGTH_DELIMITED -> {
                    val length = readVarInt(payload, offset)
                    offset = length.nextOffset
                    if (length.value > Int.MAX_VALUE) {
                        throw IOException("CarLife protobuf field is too large")
                    }
                    offset = checkedAdvance(payload, offset, length.value.toInt())
                }
                PROTOBUF_FIXED_32 -> offset = checkedAdvance(payload, offset, 4)
                else -> throw IOException("Unsupported CarLife protobuf wire type")
            }
        }
        return 0
    }

    fun frame(serviceType: Int, payload: ByteArray): ByteArray {
        require(serviceType >= 0) { "serviceType must not be negative" }
        require(payload.size <= MAX_FRAME_PAYLOAD_SIZE) { "payload exceeds CarLife frame limit" }
        return ByteArray(FRAME_HEADER_SIZE + payload.size).also { output ->
            output[0] = (payload.size ushr 8).toByte()
            output[1] = payload.size.toByte()
            output[4] = (serviceType ushr 24).toByte()
            output[5] = (serviceType ushr 16).toByte()
            output[6] = (serviceType ushr 8).toByte()
            output[7] = serviceType.toByte()
            payload.copyInto(output, destinationOffset = FRAME_HEADER_SIZE)
        }
    }

    private fun protobufString(payload: ByteArray, fieldNumber: Int): String? {
        var offset = 0
        while (offset < payload.size) {
            val key = readVarInt(payload, offset)
            offset = key.nextOffset
            val number = (key.value ushr 3).toInt()
            when ((key.value and 0x07).toInt()) {
                PROTOBUF_VARINT -> offset = readVarInt(payload, offset).nextOffset
                PROTOBUF_FIXED_64 -> offset = checkedAdvance(payload, offset, 8)
                PROTOBUF_LENGTH_DELIMITED -> {
                    val length = readVarInt(payload, offset)
                    offset = length.nextOffset
                    if (length.value > Int.MAX_VALUE) {
                        throw IOException("CarLife protobuf field is too large")
                    }
                    val end = checkedAdvance(payload, offset, length.value.toInt())
                    if (number == fieldNumber) {
                        return payload.copyOfRange(offset, end).toString(Charsets.UTF_8)
                    }
                    offset = end
                }
                PROTOBUF_FIXED_32 -> offset = checkedAdvance(payload, offset, 4)
                else -> throw IOException("Unsupported CarLife protobuf wire type")
            }
        }
        return null
    }

    private fun parseNumericIpv4(value: String): Inet4Address? {
        val parts = value.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        parts.forEachIndexed { index, part ->
            if (part.isEmpty() || part.length > 3 || part.any { !it.isDigit() }) return null
            val octet = part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            bytes[index] = octet.toByte()
        }
        return InetAddress.getByAddress(bytes) as? Inet4Address
    }

    private fun protobufVarIntField(fieldNumber: Int, value: Int): ByteArray {
        require(value >= 0) { "protobuf value must not be negative" }
        return encodeVarInt((fieldNumber shl 3) or PROTOBUF_VARINT) +
            encodeVarInt(value)
    }

    private fun protobufStringField(fieldNumber: Int, value: ByteArray): ByteArray =
        encodeVarInt((fieldNumber shl 3) or PROTOBUF_LENGTH_DELIMITED) +
            encodeVarInt(value.size) +
            value

    private fun encodeVarInt(value: Int): ByteArray {
        var remaining = value.toLong()
        val output = ArrayList<Byte>(5)
        do {
            var next = (remaining and 0x7f).toInt()
            remaining = remaining ushr 7
            if (remaining != 0L) next = next or 0x80
            output.add(next.toByte())
        } while (remaining != 0L)
        return output.toByteArray()
    }

    private fun readVarInt(data: ByteArray, startOffset: Int): VarInt {
        var value = 0L
        var shift = 0
        var offset = startOffset
        while (offset < data.size && shift <= 63) {
            val current = data[offset].toInt() and 0xff
            offset += 1
            value = value or ((current and 0x7f).toLong() shl shift)
            if (current and 0x80 == 0) return VarInt(value, offset)
            shift += 7
        }
        throw IOException("Malformed CarLife protobuf varint")
    }

    private fun checkedAdvance(data: ByteArray, offset: Int, size: Int): Int {
        if (size < 0 || offset < 0 || offset > data.size - size) {
            throw IOException("Truncated CarLife protobuf field")
        }
        return offset + size
    }

    private data class VarInt(val value: Long, val nextOffset: Int)

    private const val FRAME_HEADER_SIZE = 8
    private const val MAX_FRAME_PAYLOAD_SIZE = 65_535
    private const val MAX_PROTOBUF_STRING_SIZE = 65_530
    private const val PROTOBUF_VARINT = 0
    private const val PROTOBUF_FIXED_64 = 1
    private const val PROTOBUF_LENGTH_DELIMITED = 2
    private const val PROTOBUF_FIXED_32 = 5
    private const val WIRELESS_TYPE_WIFI_DIRECT = 3
    private const val WIFI_FREQUENCY_5_GHZ = 1
}
