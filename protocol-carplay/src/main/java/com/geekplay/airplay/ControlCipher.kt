package com.geekplay.airplay

/**
 * ChaCha20-Poly1305 framing for the CarPlay control channel.
 *
 * Each frame is [2-byte little-endian ciphertext length][ciphertext][16-byte tag]; the length
 * header is the AEAD associated data and each direction uses an 8-byte little-endian nonce
 * counter plus its own key.
 */
class ControlCipher(private val readKey: ByteArray, private val writeKey: ByteArray) {
    data class Decrypted(val data: ByteArray, val rest: ByteArray)

    private val readOpener = Chacha20Poly1305Opener(readKey)
    private val writeSealer = Chacha20Poly1305Sealer(writeKey)
    private val incrementalInput = ByteAccumulator(
        initialCapacity = MAX_PAYLOAD + HEADER_SIZE + TAG_SIZE,
        maximumCapacity = MAX_PENDING_CIPHERTEXT,
    )
    private var readCounter = 0L
    private var writeCounter = 0L

    fun decrypt(buffer: ByteArray): Decrypted {
        val output = ArrayList<ByteArray>()
        var offset = 0
        while (buffer.size - offset >= HEADER_SIZE) {
            val length = readU16Le(buffer, offset)
            val frameEnd = offset + HEADER_SIZE + length + TAG_SIZE
            if (buffer.size < frameEnd) break
            output.add(openRecord(buffer, offset, length))
            readCounter++
            offset = frameEnd
        }
        return Decrypted(combine(output), buffer.copyOfRange(offset, buffer.size))
    }

    /**
     * Appends one TCP read and opens every complete encrypted record without copying partial input.
     *
     * Incomplete records remain owned by this cipher until a later call. The returned plaintext
     * contains only complete authenticated records.
     */
    fun decryptChunk(
        source: ByteArray,
        offset: Int,
        length: Int,
    ): ByteArray {
        incrementalInput.append(source, offset, length)
        val output = ArrayList<ByteArray>()
        var consumed = 0
        while (incrementalInput.size - consumed >= HEADER_SIZE) {
            val recordOffset = incrementalInput.offset + consumed
            val payloadLength = readU16Le(incrementalInput.bytes, recordOffset)
            val recordLength = HEADER_SIZE + payloadLength + TAG_SIZE
            if (incrementalInput.size - consumed < recordLength) break
            output += openRecord(incrementalInput.bytes, recordOffset, payloadLength)
            readCounter++
            consumed += recordLength
        }
        incrementalInput.consume(consumed)
        return combine(output)
    }

    internal val pendingEncryptedBytes: Int
        get() = incrementalInput.size

    fun encrypt(plaintext: ByteArray): ByteArray {
        val recordCount = maxOf(
            1L,
            (plaintext.size.toLong() + MAX_PAYLOAD - 1L) / MAX_PAYLOAD,
        )
        val framingBytes = recordCount * (HEADER_SIZE + TAG_SIZE)
        require(plaintext.size.toLong() + framingBytes <= Int.MAX_VALUE) {
            "Control plaintext is too large"
        }
        val output = ByteArray((plaintext.size + framingBytes).toInt())
        var inputOffset = 0
        var outputOffset = 0
        do {
            val chunkLength = minOf(MAX_PAYLOAD, plaintext.size - inputOffset)
            output[outputOffset] = chunkLength.toByte()
            output[outputOffset + 1] = (chunkLength ushr 8).toByte()
            val sealedLength = writeSealer.sealCounter(
                counter = writeCounter,
                input = plaintext,
                inputOffset = inputOffset,
                inputLength = chunkLength,
                aad = output,
                aadOffset = outputOffset,
                aadLength = HEADER_SIZE,
                output = output,
                outputOffset = outputOffset + HEADER_SIZE,
            )
            check(sealedLength == chunkLength + TAG_SIZE)
            writeCounter++
            inputOffset += chunkLength
            outputOffset += HEADER_SIZE + sealedLength
        } while (inputOffset < plaintext.size)
        check(outputOffset == output.size)
        return output
    }

    private fun readU16Le(source: ByteArray, offset: Int): Int =
        (source[offset].toInt() and 0xff) or ((source[offset + 1].toInt() and 0xff) shl 8)

    private fun openRecord(source: ByteArray, offset: Int, payloadLength: Int): ByteArray =
        readOpener.openCounter(
            counter = readCounter,
            input = source,
            inputOffset = offset + HEADER_SIZE,
            inputLength = payloadLength + TAG_SIZE,
            aad = source,
            aadOffset = offset,
            aadLength = HEADER_SIZE,
        )

    private fun combine(parts: List<ByteArray>): ByteArray = when (parts.size) {
        0 -> EMPTY
        1 -> parts[0]
        else -> concatBytes(*parts.toTypedArray())
    }

    private companion object {
        const val HEADER_SIZE = 2
        const val TAG_SIZE = 16
        const val MAX_PAYLOAD = 0x4000
        const val MAX_PENDING_CIPHERTEXT = 1024 * 1024
        val EMPTY = ByteArray(0)
    }
}
