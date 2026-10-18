package com.geekplay.media

import java.nio.ByteBuffer

/** In-place PCM operations respect the codec's position/limit, including nonzero offsets. */
internal object Pcm16Buffer {
    fun swapEndian(data: ByteBuffer) {
        var position = data.position()
        while (position + 1 < data.limit()) {
            val first = data.get(position)
            data.put(position, data.get(position + 1))
            data.put(position + 1, first)
            position += 2
        }
    }

    /** Codec output may be read-only; only the initial fade requires a writable copy. */
    fun fadeIn(source: ByteBuffer, sampleCount: Int): ByteBuffer {
        val data = if (source.isReadOnly) {
            ByteBuffer.allocate(source.remaining()).apply {
                put(source.duplicate())
                flip()
            }
        } else {
            source
        }
        val count = minOf(data.remaining() / 2, sampleCount.coerceAtLeast(1))
        repeat(count) { index ->
            val position = data.position() + index * 2
            val sample = (data.get(position).toInt() and 255) or
                (data.get(position + 1).toInt() shl 8)
            val scaled = (sample.toLong() * (index + 1) / count).toInt()
            data.put(position, scaled.toByte())
            data.put(position + 1, (scaled shr 8).toByte())
        }
        return data
    }
}
