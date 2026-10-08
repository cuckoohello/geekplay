package com.shilapi.xcertplay.transport

import java.io.Closeable

/**
 * A blocking, ordered, full-duplex byte stream.
 *
 * [recv] returns `null` only when its timeout expires and an empty array after the peer has
 * ended its output. [recvInto] has the same semantics, returning zero after the peer has ended its
 * output. Implementations may split or coalesce writes arbitrarily. Calls belong on a worker thread,
 * never Android's main thread.
 */
interface BlockingDuplexByteStream : Closeable {
    fun send(data: ByteArray)

    fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray?

    /**
     * Reads directly into [target]. Implementations backed by reusable native or socket buffers should
     * override this to avoid allocating the intermediate array used by the compatibility fallback.
     */
    fun recvInto(
        target: ByteArray,
        offset: Int,
        maxBytes: Int,
        timeoutMillis: Long,
    ): Int? {
        require(offset >= 0 && maxBytes > 0 && offset <= target.size - maxBytes) {
            "Invalid receive range offset=$offset maxBytes=$maxBytes size=${target.size}"
        }
        val received = recv(maxBytes, timeoutMillis) ?: return null
        check(received.size <= maxBytes) {
            "Stream returned ${received.size} bytes for a $maxBytes-byte receive"
        }
        received.copyInto(target, offset)
        return received.size
    }

    override fun close()
}
