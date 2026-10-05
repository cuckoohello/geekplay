package com.shilapi.xcertplay.androidlink

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal enum class UCarDataFormat(val value: Int) {
    RAW(0),
    PROTOBUF(1),
}

internal enum class UCarMessageType(val value: Int) {
    SEND(0),
    REQUEST(1),
    RESPONSE(2),
    SEND_SYNC(3),
}

internal enum class UCarCategory(val value: Int) {
    CONTROL(1),
    SENSOR(2),
    AUTH(3),
    AUDIO(4),
    VIDEO(5),
    CERTIFICATE(6),
    ACK(7),
}

internal data class UCarMessage(
    val sequenceId: Int,
    val sourceIsPhone: Boolean,
    val dataFormat: UCarDataFormat,
    val messageType: UCarMessageType,
    val category: UCarCategory,
    val method: Int,
    val body: ByteArray = ByteArray(0),
    val timestampSeconds: Int = (System.currentTimeMillis() / 1_000L).toInt(),
    val reserved: Int = 0,
)

internal object UCarProtocolCodec {
    const val HEADER_SIZE = 20
    const val MAXIMUM_MESSAGE_SIZE = 64 * 1024 * 1024
    private val sequence = AtomicInteger(1)

    fun nextSequenceId(): Int {
        while (true) {
            val current = sequence.get()
            val next = if (current == Int.MAX_VALUE) 1 else current + 1
            if (sequence.compareAndSet(current, next)) return current
        }
    }

    fun encode(message: UCarMessage, sessionKey: ByteArray? = null): ByteArray {
        val encodedBody = if (sessionKey != null && message.body.isNotEmpty()) {
            UCarAesGcm.encrypt(sessionKey, message.body)
        } else {
            message.body
        }
        val length = HEADER_SIZE + encodedBody.size
        require(length <= MAXIMUM_MESSAGE_SIZE) { "UCar message exceeds maximum size" }
        require(message.method in 0..0xffff) { "UCar method must fit in two bytes" }
        require(message.reserved in 0..0xffff) { "UCar reserved value must fit in two bytes" }
        val bytes = ByteArray(length)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(length)
        buffer.putInt(message.sequenceId)
        buffer.putInt(message.timestampSeconds)
        val flags =
            (if (message.sourceIsPhone) 1 else 0) or
                (message.dataFormat.value shl 1) or
                (message.messageType.value shl 3)
        buffer.put(flags.toByte())
        buffer.put(message.category.value.toByte())
        buffer.putShort(message.method.toShort())
        buffer.putShort(message.reserved.toShort())
        buffer.putShort(crc16(bytes, 0, 18).toShort())
        buffer.put(encodedBody)
        return bytes
    }

    fun read(
        input: InputStream,
        sessionKey: ByteArray? = null,
        maximumMessageSize: Int = MAXIMUM_MESSAGE_SIZE,
    ): UCarMessage {
        require(maximumMessageSize in HEADER_SIZE..MAXIMUM_MESSAGE_SIZE) {
            "Invalid UCar message size limit"
        }
        val header = ByteArray(HEADER_SIZE)
        input.readFully(header)
        val buffer = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        val length = buffer.int
        if (length !in HEADER_SIZE..maximumMessageSize) {
            throw IOException("Invalid UCar message length $length")
        }
        val sequenceId = buffer.int
        val timestamp = buffer.int
        val flags = buffer.get().toInt() and 0xff
        val categoryValue = buffer.get().toInt() and 0xff
        val method = buffer.short.toInt() and 0xffff
        val reserved = buffer.short.toInt() and 0xffff
        val expectedChecksum = buffer.short.toInt() and 0xffff
        val actualChecksum = crc16(header, 0, 18)
        if (expectedChecksum != actualChecksum) {
            throw IOException(
                "Invalid UCar header checksum expected=0x${expectedChecksum.toString(16)} " +
                    "actual=0x${actualChecksum.toString(16)}",
            )
        }
        val body = ByteArray(length - HEADER_SIZE)
        input.readFully(body)
        val decodedBody = if (sessionKey != null && body.isNotEmpty()) {
            UCarAesGcm.decrypt(sessionKey, body)
        } else {
            body
        }
        return UCarMessage(
            sequenceId = sequenceId,
            sourceIsPhone = flags and 1 != 0,
            dataFormat = enumValue((flags and 0x06) ushr 1, UCarDataFormat.values()),
            messageType = enumValue((flags and 0x18) ushr 3, UCarMessageType.values()),
            category = enumValue(categoryValue, UCarCategory.values()),
            method = method,
            body = decodedBody,
            timestampSeconds = timestamp,
            reserved = reserved,
        )
    }

    fun write(output: OutputStream, message: UCarMessage, sessionKey: ByteArray? = null) {
        output.write(encode(message, sessionKey))
        output.flush()
    }

    fun crc16(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): Int {
        require(offset >= 0 && length >= 0 && offset <= bytes.size - length)
        var crc = 0
        for (index in offset until offset + length) {
            crc = (crc ushr 8) xor CRC16_TABLE[(crc xor bytes[index].toInt()) and 0xff]
        }
        return crc and 0xffff
    }

    private fun <T> enumValue(value: Int, values: Array<T>): T where T : Enum<T> =
        values.firstOrNull {
            when (it) {
                is UCarDataFormat -> it.value == value
                is UCarMessageType -> it.value == value
                is UCarCategory -> it.value == value
                else -> false
            }
        } ?: throw IOException("Unknown UCar enum value $value")

    private fun InputStream.readFully(destination: ByteArray) {
        var offset = 0
        while (offset < destination.size) {
            val count = read(destination, offset, destination.size - offset)
            if (count < 0) throw EOFException("UCar socket ended")
            offset += count
        }
    }

    private val CRC16_TABLE = intArrayOf(
        0x0000, 0xc0c1, 0xc181, 0x0140, 0xc301, 0x03c0, 0x0280, 0xc241,
        0xc601, 0x06c0, 0x0780, 0xc741, 0x0500, 0xc5c1, 0xc481, 0x0440,
        0xcc01, 0x0cc0, 0x0d80, 0xcd41, 0x0f00, 0xcfc1, 0xce81, 0x0e40,
        0x0a00, 0xcac1, 0xcb81, 0x0b40, 0xc901, 0x09c0, 0x0880, 0xc841,
        0xd801, 0x18c0, 0x1980, 0xd941, 0x1b00, 0xdbc1, 0xda81, 0x1a40,
        0x1e00, 0xdec1, 0xdf81, 0x1f40, 0xdd01, 0x1dc0, 0x1c80, 0xdc41,
        0x1400, 0xd4c1, 0xd581, 0x1540, 0xd701, 0x17c0, 0x1680, 0xd641,
        0xd201, 0x12c0, 0x1380, 0xd341, 0x1100, 0xd1c1, 0xd081, 0x1040,
        0xf001, 0x30c0, 0x3180, 0xf141, 0x3300, 0xf3c1, 0xf281, 0x3240,
        0x3600, 0xf6c1, 0xf781, 0x3740, 0xf501, 0x35c0, 0x3480, 0xf441,
        0x3c00, 0xfcc1, 0xfd81, 0x3d40, 0xff01, 0x3fc0, 0x3e80, 0xfe41,
        0xfa01, 0x3ac0, 0x3b80, 0xfb41, 0x3900, 0xf9c1, 0xf881, 0x3840,
        0x2800, 0xe8c1, 0xe981, 0x2940, 0xeb01, 0x2bc0, 0x2a80, 0xea41,
        0xee01, 0x2ec0, 0x2f80, 0xef41, 0x2d00, 0xedc1, 0xec81, 0x2c40,
        0xe401, 0x24c0, 0x2580, 0xe541, 0x2700, 0xe7c1, 0xe681, 0x2640,
        0x2200, 0xe2c1, 0xe381, 0x2340, 0xe101, 0x21c0, 0x2080, 0xe041,
        0xa001, 0x60c0, 0x6180, 0xa141, 0x6300, 0xa3c1, 0xa281, 0x6240,
        0x6600, 0xa6c1, 0xa781, 0x6740, 0xa501, 0x65c0, 0x6480, 0xa441,
        0x6c00, 0xacc1, 0xad81, 0x6d40, 0xaf01, 0x6fc0, 0x6e80, 0xae41,
        0xaa01, 0x6ac0, 0x6b80, 0xab41, 0x6900, 0xa9c1, 0xa881, 0x6840,
        0x7800, 0xb8c1, 0xb981, 0x7940, 0xbb01, 0x7bc0, 0x7a80, 0xba41,
        0xbe01, 0x7ec0, 0x7f80, 0xbf41, 0x7d00, 0xbdc1, 0xbc81, 0x7c40,
        0xb401, 0x74c0, 0x7580, 0xb541, 0x7700, 0xb7c1, 0xb681, 0x7640,
        0x7200, 0xb2c1, 0xb381, 0x7340, 0xb101, 0x71c0, 0x7080, 0xb041,
        0x5000, 0x90c1, 0x9181, 0x5140, 0x9301, 0x53c0, 0x5280, 0x9241,
        0x9601, 0x56c0, 0x5780, 0x9741, 0x5500, 0x95c1, 0x9481, 0x5440,
        0x9c01, 0x5cc0, 0x5d80, 0x9d41, 0x5f00, 0x9fc1, 0x9e81, 0x5e40,
        0x5a00, 0x9ac1, 0x9b81, 0x5b40, 0x9901, 0x59c0, 0x5880, 0x9841,
        0x8801, 0x48c0, 0x4980, 0x8941, 0x4b00, 0x8bc1, 0x8a81, 0x4a40,
        0x4e00, 0x8ec1, 0x8f81, 0x4f40, 0x8d01, 0x4dc0, 0x4c80, 0x8c41,
        0x4400, 0x84c1, 0x8581, 0x4540, 0x8701, 0x47c0, 0x4680, 0x8641,
        0x8201, 0x42c0, 0x4380, 0x8341, 0x4100, 0x81c1, 0x8081, 0x4040,
    )
}

internal object UCarAesGcm {
    private val random = SecureRandom()

    fun encrypt(key: ByteArray, plaintext: ByteArray): ByteArray {
        require(key.size == 16) { "ICCOA session key must be 16 bytes" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val iv = ByteArray(12).also(random::nextBytes)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(8 + iv.size + ciphertext.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(iv.size)
            .put(iv)
            .putInt(ciphertext.size)
            .put(ciphertext)
            .array()
    }

    fun decrypt(key: ByteArray, encoded: ByteArray): ByteArray {
        require(key.size == 16) { "ICCOA session key must be 16 bytes" }
        val output = ByteArrayOutputStream()
        val buffer = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN)
        while (buffer.hasRemaining()) {
            if (buffer.remaining() < 8) throw IOException("Truncated ICCOA encrypted body")
            val ivLength = buffer.int
            if (ivLength !in 1..buffer.remaining() - 4) {
                throw IOException("Invalid ICCOA AES-GCM IV length $ivLength")
            }
            val iv = ByteArray(ivLength)
            buffer.get(iv)
            val ciphertextLength = buffer.int
            if (ciphertextLength !in 16..buffer.remaining()) {
                throw IOException("Invalid ICCOA AES-GCM ciphertext length $ciphertextLength")
            }
            val ciphertext = ByteArray(ciphertextLength)
            buffer.get(ciphertext)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(128, iv),
            )
            output.write(cipher.doFinal(ciphertext))
        }
        return output.toByteArray()
    }
}

internal object ProtoWire {
    data class Fields(
        private val varints: Map<Int, Long>,
        private val bytes: Map<Int, ByteArray>,
    ) {
        fun varint(number: Int): Long = varints[number] ?: 0L
        fun bytes(number: Int): ByteArray = bytes[number]?.copyOf() ?: ByteArray(0)
        fun string(number: Int): String = bytes(number).toString(Charsets.UTF_8)
    }

    fun encode(build: Writer.() -> Unit): ByteArray =
        Writer().apply(build).toByteArray()

    fun parse(encoded: ByteArray): Fields {
        val varints = mutableMapOf<Int, Long>()
        val bytes = mutableMapOf<Int, ByteArray>()
        var offset = 0
        while (offset < encoded.size) {
            val (tag, afterTag) = readVarint(encoded, offset)
            offset = afterTag
            val field = (tag ushr 3).toInt()
            require(field > 0) { "Invalid protobuf field number" }
            when ((tag and 7).toInt()) {
                0 -> {
                    val (value, next) = readVarint(encoded, offset)
                    varints[field] = value
                    offset = next
                }
                2 -> {
                    val (lengthValue, afterLength) = readVarint(encoded, offset)
                    val length = lengthValue.toInt()
                    require(length >= 0 && afterLength <= encoded.size - length) {
                        "Invalid protobuf field length"
                    }
                    bytes[field] = encoded.copyOfRange(afterLength, afterLength + length)
                    offset = afterLength + length
                }
                else -> throw IllegalArgumentException("Unsupported protobuf wire type ${tag and 7}")
            }
        }
        return Fields(varints, bytes)
    }

    class Writer {
        private val output = ByteArrayOutputStream()

        fun int32(number: Int, value: Int) {
            if (value == 0) return
            tag(number, 0)
            varint(value.toLong() and 0xffffffffL)
        }

        fun int64(number: Int, value: Long) {
            if (value == 0L) return
            tag(number, 0)
            varint(value)
        }

        fun bool(number: Int, value: Boolean) {
            if (!value) return
            tag(number, 0)
            varint(1)
        }

        fun bytes(number: Int, value: ByteArray) {
            if (value.isEmpty()) return
            tag(number, 2)
            varint(value.size.toLong())
            output.write(value)
        }

        fun string(number: Int, value: String) {
            if (value.isNotEmpty()) bytes(number, value.toByteArray(Charsets.UTF_8))
        }

        fun toByteArray(): ByteArray = output.toByteArray()

        private fun tag(number: Int, wireType: Int) {
            require(number > 0)
            varint((number.toLong() shl 3) or wireType.toLong())
        }

        private fun varint(value: Long) {
            var remaining = value
            while (true) {
                if (remaining and -0x80L == 0L) {
                    output.write(remaining.toInt())
                    return
                }
                output.write((remaining.toInt() and 0x7f) or 0x80)
                remaining = remaining ushr 7
            }
        }
    }

    private fun readVarint(bytes: ByteArray, initialOffset: Int): Pair<Long, Int> {
        var value = 0L
        var shift = 0
        var offset = initialOffset
        while (offset < bytes.size && shift < 64) {
            val current = bytes[offset++].toInt() and 0xff
            value = value or ((current and 0x7f).toLong() shl shift)
            if (current and 0x80 == 0) return value to offset
            shift += 7
        }
        throw IllegalArgumentException("Truncated protobuf varint")
    }
}
