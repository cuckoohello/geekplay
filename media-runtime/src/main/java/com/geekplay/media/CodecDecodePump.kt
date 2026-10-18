package com.geekplay.media

/** One worker owns input and output; temporary codec backpressure must not lose a sample. */
internal class CodecDecodePump(
    private val port: Port,
    private val onReleased: () -> Unit = {},
) {
    interface Port {
        fun drain()
        fun queue(bytes: ByteArray, presentationTimeUs: Long): Boolean
    }

    private var pendingBytes: ByteArray? = null
    private var pendingPtsUs = 0L
    val hasPending: Boolean get() = pendingBytes != null

    fun submit(bytes: ByteArray, presentationTimeUs: Long) {
        check(pendingBytes == null)
        pendingBytes = bytes
        pendingPtsUs = presentationTimeUs
    }

    fun clear() {
        if (pendingBytes != null) onReleased()
        pendingBytes = null
        pendingPtsUs = 0L
    }

    /** Also call while the sender is idle, so the last output does not wait for another input. */
    fun tick() {
        port.drain()
        val bytes = pendingBytes
        if (bytes != null && port.queue(bytes, pendingPtsUs)) clear()
        port.drain()
    }
}
