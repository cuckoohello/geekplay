package com.geekplay.media

/** One worker owns input and output; temporary codec backpressure must not lose a sample. */
internal class CodecDecodePump(
    private val port: Port,
    private val onReleased: () -> Unit = {},
) {
    interface Port {
        fun drain()
        fun queue(
            bytes: ByteArray,
            offset: Int,
            length: Int,
            presentationTimeUs: Long,
        ): Boolean
    }

    private var pendingBytes: ByteArray? = null
    private var pendingOffset = 0
    private var pendingLength = 0
    private var pendingPtsUs = 0L
    val hasPending: Boolean get() = pendingBytes != null

    fun submit(bytes: ByteArray, presentationTimeUs: Long) {
        submit(bytes, 0, bytes.size, presentationTimeUs)
    }

    fun submit(
        bytes: ByteArray,
        offset: Int,
        length: Int,
        presentationTimeUs: Long,
    ) {
        check(pendingBytes == null)
        require(offset >= 0 && length >= 0 && offset <= bytes.size - length)
        pendingBytes = bytes
        pendingOffset = offset
        pendingLength = length
        pendingPtsUs = presentationTimeUs
    }

    fun clear() {
        if (pendingBytes != null) onReleased()
        pendingBytes = null
        pendingOffset = 0
        pendingLength = 0
        pendingPtsUs = 0L
    }

    /** Also call while the sender is idle, so the last output does not wait for another input. */
    fun tick() {
        port.drain()
        val bytes = pendingBytes
        if (
            bytes != null &&
            port.queue(bytes, pendingOffset, pendingLength, pendingPtsUs)
        ) {
            clear()
        }
        port.drain()
    }
}
