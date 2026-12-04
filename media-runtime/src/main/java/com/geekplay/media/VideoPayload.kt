package com.geekplay.media

import java.io.Closeable
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

/** Exclusive ownership of the valid bytes in one encoded video access unit. */
class VideoPayload internal constructor(
    private val storage: ByteArray,
    val length: Int,
    private val recycle: (ByteArray) -> Unit,
) : Closeable {
    private val released = AtomicBoolean(false)

    init { require(length in 0..storage.size) }

    val bytes: ByteArray
        get() { check(!released.get()) { "Video payload already released" }; return storage }

    override fun close() {
        if (released.compareAndSet(false, true)) recycle(storage)
    }

    companion object {
        fun owned(bytes: ByteArray): VideoPayload = VideoPayload(bytes, bytes.size) {}
    }
}

/** Size-classed storage, adapted from xcertplay's GPLv3 VideoBufferPool. */
class VideoPayloadPool(
    private val maxPerBucket: Int = 12,
    // A few hundred typical access units are enough to absorb decoder bursts; 16 MiB per
    // screen stream kept too much decoded input alive on memory-constrained head units.
    private val maxRetainedBytes: Int = 8 * 1_048_576,
) {
    private val buckets = HashMap<Int, ArrayDeque<ByteArray>>()
    internal var retainedBytes = 0
        private set

    init { require(maxPerBucket > 0 && maxRetainedBytes >= 0) }

    fun acquire(length: Int): VideoPayload {
        require(length >= 0)
        val capacity = if (length <= 16_384) 16_384 else {
            val highest = Integer.highestOneBit(length - 1)
            if (highest > Int.MAX_VALUE / 2) length else highest shl 1
        }
        val bytes = synchronized(buckets) {
            buckets[capacity]?.pollFirst()?.also { retainedBytes -= it.size }
        } ?: ByteArray(capacity)
        return VideoPayload(bytes, length, ::release)
    }

    private fun release(bytes: ByteArray) = synchronized(buckets) {
        val bucket = buckets.getOrPut(bytes.size) { ArrayDeque() }
        if (bucket.size < maxPerBucket && bytes.size <= maxRetainedBytes - retainedBytes) {
            bucket.addLast(bytes)
            retainedBytes += bytes.size
        }
    }
}
