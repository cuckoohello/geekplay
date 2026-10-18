package com.geekplay.protocol.carlife

import android.util.Log
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.EOFException
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

private const val WIRELESS_FRAME_HEADER_BYTES = 8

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

data class CarLifeWirelessBootstrapResult(
    val phoneAddress: String,
    val wirelessStatus: Int?,
)

enum class CarLifeWifiFrequency(internal val wireValue: Int) {
    GHZ_2_4(0),
    GHZ_5(1),
}

class CarLifeWirelessBootstrap(
    private val stream: BlockingDuplexByteStream,
    private val peerDeviceName: String,
    private val wifiFrequency: CarLifeWifiFrequency? = null,
    private val isPeerReady: () -> Boolean = { true },
    private val isCancelled: () -> Boolean = { false },
) {
    init {
        require(peerDeviceName.isNotBlank()) { "peerDeviceName must not be blank" }
    }

    fun awaitPhoneAddress(timeoutMillis: Long): CarLifeWirelessBootstrapResult {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val deadlineNanos = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val reader = CarLifeWirelessFrameReader(stream)
        var wirelessStatus: Int? = null
        while (!isCancelled()) {
            val remainingMillis = remainingMillis(deadlineNanos)
            if (remainingMillis <= 0) {
                throw SocketTimeoutException("CarLife wireless bootstrap timed out")
            }
            val frame = try {
                reader.read(minOf(remainingMillis, READ_SLICE_MILLIS))
            } catch (_: SocketTimeoutException) {
                continue
            }
            logBootstrap("wireless bootstrap service=${frame.serviceType}")
            when (frame.serviceType) {
                CarLifeWirelessBootstrapCodec.COMMUNICATION_READY -> Unit
                CarLifeWirelessBootstrapCodec.WIRELESS_INFO_REQUEST ->
                    stream.send(CarLifeWirelessBootstrapCodec.infoResponse(wifiFrequency))
                CarLifeWirelessBootstrapCodec.WIRELESS_TARGET_REQUEST -> {
                    stream.send(
                        CarLifeWirelessBootstrapCodec.targetResponse(peerDeviceName),
                    )
                    logBootstrap("wireless target sent; waiting for Wi-Fi Direct peer")
                    awaitPeer(deadlineNanos)
                    logBootstrap("Wi-Fi Direct peer joined; requesting phone IP")
                    stream.send(CarLifeWirelessBootstrapCodec.ipRequest())
                }
                CarLifeWirelessBootstrapCodec.WIRELESS_IP_RESPONSE -> {
                    val phoneAddress =
                        CarLifeWirelessBootstrapCodec.phoneIpv4OrNull(frame.payload)
                    if (phoneAddress != null) {
                        return CarLifeWirelessBootstrapResult(
                            phoneAddress = phoneAddress,
                            wirelessStatus = wirelessStatus,
                        )
                    }
                    stream.send(CarLifeWirelessBootstrapCodec.ipRequest())
                }
                CarLifeWirelessBootstrapCodec.WIRELESS_STATUS_RESPONSE ->
                    wirelessStatus =
                        CarLifeWirelessBootstrapCodec.wirelessStatus(frame.payload)
            }
        }
        throw IOException("CarLife wireless bootstrap was cancelled")
    }

    private fun awaitPeer(deadlineNanos: Long) {
        while (!isCancelled() && !isPeerReady()) {
            if (remainingMillis(deadlineNanos) <= 0) {
                throw SocketTimeoutException(
                    "CarLife Wi-Fi peer did not join before the bootstrap deadline",
                )
            }
            try {
                Thread.sleep(PEER_POLL_MILLIS)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("CarLife wireless bootstrap was interrupted", error)
            }
        }
        if (isCancelled()) throw IOException("CarLife wireless bootstrap was cancelled")
    }

    private fun remainingMillis(deadlineNanos: Long): Long =
        TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
            .coerceAtLeast(0)

    private companion object {
        const val TAG = "CarLifeBootstrap"
        const val READ_SLICE_MILLIS = 1_000L
        const val PEER_POLL_MILLIS = 250L
    }
}

private fun logBootstrap(message: String) {
    runCatching { Log.i("CarLifeBootstrap", message) }
}

internal data class CarLifeWirelessFrame(
    val serviceType: Int,
    val payload: ByteArray,
)

internal class CarLifeWirelessFrameReader(
    private val stream: BlockingDuplexByteStream,
) {
    fun read(timeoutMillis: Long): CarLifeWirelessFrame {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val deadlineNanos = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val header = readExact(WIRELESS_FRAME_HEADER_BYTES, deadlineNanos)
        val payloadBytes = header.readUInt16(0)
        return CarLifeWirelessFrame(
            serviceType = header.readInt32(4),
            payload = readExact(payloadBytes, deadlineNanos),
        )
    }

    private fun readExact(size: Int, deadlineNanos: Long): ByteArray {
        if (size == 0) return ByteArray(0)
        val output = ByteArray(size)
        var offset = 0
        while (offset < output.size) {
            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0) {
                throw SocketTimeoutException("CarLife SPP frame timed out")
            }
            val count = stream.recvInto(
                output,
                offset,
                output.size - offset,
                TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceAtLeast(1),
            ) ?: throw SocketTimeoutException("CarLife SPP frame timed out")
            if (count == 0) throw EOFException("CarLife SPP stream closed")
            offset += count
        }
        return output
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

    fun infoResponse(wifiFrequency: CarLifeWifiFrequency? = null): ByteArray {
        var payload = protobufVarIntField(1, WIRELESS_TYPE_ALL)
        if (wifiFrequency != null) {
            payload += protobufVarIntField(2, wifiFrequency.wireValue)
        }
        return frame(WIRELESS_INFO_RESPONSE, payload)
    }

    fun targetResponse(peerDeviceName: String): ByteArray {
        require(peerDeviceName.isNotBlank()) { "peerDeviceName must not be blank" }
        val name = peerDeviceName.toByteArray(Charsets.UTF_8)
        require(name.size <= MAX_PROTOBUF_STRING_BYTES) {
            "peerDeviceName is too long"
        }
        return frame(
            WIRELESS_TARGET_RESPONSE,
            protobufStringField(1, name) + protobufStringField(2, ByteArray(0)),
        )
    }

    fun ipRequest(): ByteArray = frame(WIRELESS_IP_REQUEST, ByteArray(0))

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
            val fieldNumber = (key.value ushr 3).toInt()
            when ((key.value and 0x07).toInt()) {
                PROTOBUF_VARINT -> {
                    val value = readVarInt(payload, offset)
                    offset = value.nextOffset
                    if (fieldNumber == 1) {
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
        require(payload.size <= MAX_FRAME_PAYLOAD_BYTES) {
            "payload exceeds CarLife frame limit"
        }
        return ByteArray(WIRELESS_FRAME_HEADER_BYTES + payload.size).also { output ->
            output.writeUInt16(0, payload.size)
            output.writeInt32(4, serviceType)
            payload.copyInto(output, WIRELESS_FRAME_HEADER_BYTES)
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

    private fun protobufVarIntField(fieldNumber: Int, value: Int): ByteArray =
        encodeVarInt((fieldNumber shl 3) or PROTOBUF_VARINT) + encodeVarInt(value)

    private fun protobufStringField(fieldNumber: Int, value: ByteArray): ByteArray =
        encodeVarInt((fieldNumber shl 3) or PROTOBUF_LENGTH_DELIMITED) +
            encodeVarInt(value.size) +
            value

    private fun encodeVarInt(value: Int): ByteArray {
        require(value >= 0) { "protobuf value must not be negative" }
        var remaining = value.toLong()
        val output = ArrayList<Byte>(5)
        do {
            var next = (remaining and 0x7f).toInt()
            remaining = remaining ushr 7
            if (remaining != 0L) next = next or 0x80
            output += next.toByte()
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

    private data class VarInt(
        val value: Long,
        val nextOffset: Int,
    )

    private const val MAX_FRAME_PAYLOAD_BYTES = 65_535
    private const val MAX_PROTOBUF_STRING_BYTES = 65_530
    private const val PROTOBUF_VARINT = 0
    private const val PROTOBUF_FIXED_64 = 1
    private const val PROTOBUF_LENGTH_DELIMITED = 2
    private const val PROTOBUF_FIXED_32 = 5
    private const val WIRELESS_TYPE_ALL = 3
}
