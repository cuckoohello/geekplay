package com.geekplay.airplay

internal fun concatBytes(vararg arrays: ByteArray): ByteArray {
    val output = ByteArray(arrays.sumOf { it.size })
    var offset = 0
    for (array in arrays) {
        array.copyInto(output, offset)
        offset += array.size
    }
    return output
}

internal fun String.asciiBytes(): ByteArray = toByteArray(Charsets.US_ASCII)

internal fun ByteArray.toHexString(): String {
    val alphabet = "0123456789abcdef"
    val output = CharArray(size * 2)
    for (index in indices) {
        val value = this[index].toInt() and 0xff
        output[index * 2] = alphabet[value ushr 4]
        output[index * 2 + 1] = alphabet[value and 0x0f]
    }
    return String(output)
}

/** Single-threaded, bounded byte accumulation with amortized append and cheap prefix consumption. */
internal class ByteAccumulator(
    initialCapacity: Int,
    private val maximumCapacity: Int,
) {
    var bytes = ByteArray(initialCapacity.coerceAtMost(maximumCapacity))
        private set
    var offset = 0
        private set
    var size = 0
        private set

    init {
        require(initialCapacity > 0)
        require(maximumCapacity >= initialCapacity)
    }

    fun append(source: ByteArray, sourceOffset: Int, length: Int) {
        require(sourceOffset >= 0 && length >= 0 && sourceOffset <= source.size - length)
        if (length == 0) return
        require(size <= maximumCapacity - length) {
            "Accumulated input exceeds $maximumCapacity bytes"
        }
        ensureTailCapacity(length)
        source.copyInto(bytes, offset + size, sourceOffset, sourceOffset + length)
        size += length
    }

    fun consume(length: Int) {
        require(length in 0..size)
        offset += length
        size -= length
        if (size == 0) offset = 0
    }

    private fun ensureTailCapacity(length: Int) {
        if (bytes.size - offset - size >= length) return
        if (bytes.size - size >= length) {
            bytes.copyInto(bytes, 0, offset, offset + size)
            offset = 0
            return
        }
        var capacity = bytes.size
        val required = size + length
        while (capacity < required) {
            capacity = minOf(maximumCapacity, maxOf(capacity * 2, required))
        }
        bytes = ByteArray(capacity).also { next ->
            bytes.copyInto(next, 0, offset, offset + size)
        }
        offset = 0
    }
}
