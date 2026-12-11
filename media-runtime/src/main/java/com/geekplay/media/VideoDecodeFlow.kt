package com.geekplay.media

import com.geekplay.media.VideoCodec
import java.io.Closeable
import java.util.ArrayDeque

/** Apply TCP backpressure to compressed pictures, never discard a reference on queue overflow. */
internal class VideoWorkQueue<T>(capacity: Int, private val discard: (T) -> Unit = {}) : Closeable {
    private class Entry<T>(
        var value: T? = null,
        val frame: Boolean,
    )

    private val frameCapacity = capacity
    private val entries = ArrayDeque<Entry<T>>()
    private val freeFrames = ArrayDeque<Entry<T>>(capacity)
    @Volatile private var closed = false

    init {
        require(capacity > 0)
        repeat(capacity) { freeFrames.addLast(Entry(frame = true)) }
    }

    val size: Int
        @Synchronized get() = entries.size

    @Synchronized
    fun frame(value: T): Boolean {
        var interrupted = false
        try {
            while (!closed && freeFrames.isEmpty()) {
                try {
                    (this as java.lang.Object).wait()
                } catch (_: InterruptedException) {
                    interrupted = true
                    return false
                }
            }
            if (closed) return false
            val entry = checkNotNull(freeFrames.pollFirst())
            entry.value = value
            entries.addLast(entry)
            (this as java.lang.Object).notifyAll()
            return true
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    @Synchronized
    fun control(value: T) {
        if (!closed) {
            entries.addLast(Entry(value = value, frame = false))
            (this as java.lang.Object).notifyAll()
        }
    }

    /** Drop queued frames while keeping control messages, so recovery can start at a keyframe. */
    @Synchronized
    fun discardFrames(): Int {
        if (closed) return 0
        var discarded = 0
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (!entry.frame) continue
            entry.value?.let(discard)
            entry.value = null
            iterator.remove()
            freeFrames.addLast(entry)
            discarded++
        }
        if (discarded > 0) {
            check(freeFrames.size <= frameCapacity)
            (this as java.lang.Object).notifyAll()
        }
        return discarded
    }

    @Synchronized
    fun poll(timeoutMs: Long): T? {
        require(timeoutMs >= 0)
        val deadlineNs = System.nanoTime() + timeoutMs * NANOS_PER_MILLISECOND
        var interrupted = false
        try {
            while (!closed && entries.isEmpty()) {
                if (timeoutMs == 0L) return null
                val remainingNs = deadlineNs - System.nanoTime()
                if (remainingNs <= 0L) return null
                try {
                    (this as java.lang.Object).wait(
                        (remainingNs / NANOS_PER_MILLISECOND).coerceAtLeast(1L),
                    )
                } catch (_: InterruptedException) {
                    interrupted = true
                    return null
                }
            }
            val entry = entries.pollFirst() ?: return null
            val value = checkNotNull(entry.value)
            entry.value = null
            if (entry.frame) {
                freeFrames.addLast(entry)
                check(freeFrames.size <= frameCapacity)
                (this as java.lang.Object).notifyAll()
            }
            return value
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        while (true) {
            val entry = entries.pollFirst() ?: break
            entry.value?.let(discard)
            entry.value = null
            if (entry.frame) freeFrames.addLast(entry)
        }
        check(freeFrames.size == frameCapacity)
        (this as java.lang.Object).notifyAll()
    }

    private companion object {
        const val NANOS_PER_MILLISECOND = 1_000_000L
    }
}

/** Every new decoder needs random access. CRA's RASL pictures may refer to the discarded GOP. */
internal class VideoSyncGate(private val codec: VideoCodec) {
    private var waiting = true
    private var skipRasl = false
    val waitingForRandomAccess: Boolean get() = waiting

    fun reset() {
        waiting = true
        skipRasl = false
    }

    fun accept(annexB: ByteArray, length: Int = annexB.size): Boolean {
        require(length in 0..annexB.size)
        var cursor = 0
        var unitCount = 0
        var hasRandomAccess = false
        var hasRasl = false
        var hasPostRaslPicture = false
        while (cursor < length) {
            val prefixSize = startCodeSize(annexB, cursor, length)
            require(prefixSize != 0) { "Empty or malformed video access unit" }
            val unitStart = cursor + prefixSize
            cursor = unitStart
            while (cursor < length && startCodeSize(annexB, cursor, length) == 0) cursor++
            val unitSize = cursor - unitStart
            require(unitSize > 0) { "Empty or malformed video access unit" }
            require(annexB[unitStart].toInt() and 0x80 == 0) { "Invalid NAL header" }
            val type = if (codec == VideoCodec.H265) {
                require(unitSize >= 2 && annexB[unitStart + 1].toInt() and 7 != 0) {
                    "Invalid HEVC NAL header"
                }
                (annexB[unitStart].toInt() ushr 1) and 0x3f
            } else {
                annexB[unitStart].toInt() and 0x1f
            }
            hasRandomAccess = hasRandomAccess ||
                if (codec == VideoCodec.H265) type in 16..21 else type == 5
            if (codec == VideoCodec.H265) {
                hasRasl = hasRasl || type == 8 || type == 9
                hasPostRaslPicture = hasPostRaslPicture || type in 0..5 || type in 10..15
            }
            unitCount++
        }
        require(unitCount > 0) { "Empty or malformed video access unit" }
        if (waiting) {
            if (!hasRandomAccess) return false
            waiting = false
            skipRasl = codec == VideoCodec.H265
        }
        if (skipRasl) {
            if (hasRasl) return false
            if (hasPostRaslPicture) skipRasl = false
        }
        return true
    }

    private fun startCodeSize(bytes: ByteArray, offset: Int, length: Int): Int {
        if (offset > length - 3 ||
            bytes[offset] != 0.toByte() ||
            bytes[offset + 1] != 0.toByte()
        ) return 0
        if (bytes[offset + 2] == 1.toByte()) return 3
        return if (offset <= length - 4 &&
            bytes[offset + 2] == 0.toByte() &&
            bytes[offset + 3] == 1.toByte()
        ) 4 else 0
    }
}
