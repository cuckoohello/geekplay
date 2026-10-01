package com.shilapi.xcertplay.airplay

import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.IOException
import java.util.ArrayDeque

/**
 * Type-130 receives encrypted iAP2 data on TCP; replies use the AirPlay event channel.
 * Based on xcertplay 1c386f8. Buffering and readiness waits are bounded.
 */
internal class AirPlayIapTunnelStream(
    private val session: AirPlaySession,
    private val tunnel: IapTunnel,
    private val sendCommand: (ByteArray, Long) -> Boolean = session::sendIapMessage,
) : BlockingDuplexByteStream {
    private val lock = Object()
    private val pending = ArrayDeque<ByteArray>()
    private var pendingBytes = 0
    private var closed = false
    private var failure: Throwable? = null

    fun listen(): Int = tunnel.listen(object : IapTunnel.Listener {
        override fun onIap(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            val overflow = synchronized(lock) {
                if (closed || failure != null) return
                if (bytes.size > MAX_PENDING_BYTES - pendingBytes) {
                    failure = IOException("AirPlay iAP pending-data limit exceeded")
                    lock.notifyAll()
                    true
                } else {
                    pending.addLast(bytes.copyOf())
                    pendingBytes += bytes.size
                    lock.notifyAll()
                    false
                }
            }
            if (overflow) {
                tunnel.close()
                session.close()
            }
        }

        override fun onOpen(remoteAddress: String?) {
            session.logDebug("AirPlay iAP tunnel connected")
        }

        override fun onClosed(cause: Throwable?) {
            val notify = synchronized(lock) {
                if (closed || failure != null) false else {
                    failure = cause ?: IOException("AirPlay iAP tunnel ended")
                    lock.notifyAll()
                    true
                }
            }
            if (notify) session.close()
        }
    })

    override fun send(data: ByteArray) {
        checkWritable()
        if (!tunnel.awaitPeerConnection(15_000)) {
            throw IOException("AirPlay iAP peer did not connect")
        }
        checkWritable()
        if (!sendCommand(data, 10_000)) {
            throw IOException("AirPlay event channel rejected an iAP message")
        }
    }

    private fun checkWritable() = synchronized(lock) {
        failure?.let { throw IOException("AirPlay iAP tunnel failed", it) }
        if (closed) throw IOException("AirPlay iAP tunnel is closed")
    }

    override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
        require(maxBytes > 0)
        require(timeoutMillis in 0..300_000)
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        synchronized(lock) {
            while (true) {
                failure?.let { throw IOException("AirPlay iAP tunnel failed", it) }
                if (closed) return byteArrayOf()
                val chunk = pending.pollFirst()
                if (chunk != null) {
                    val count = minOf(chunk.size, maxBytes)
                    pendingBytes -= count
                    if (count == chunk.size) return chunk
                    pending.addFirst(chunk.copyOfRange(count, chunk.size))
                    return chunk.copyOf(count)
                }
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) return null
                try {
                    lock.wait(remaining / 1_000_000, (remaining % 1_000_000).toInt())
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("AirPlay iAP receive interrupted", interrupted)
                }
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            pending.clear()
            pendingBytes = 0
            lock.notifyAll()
        }
        tunnel.close()
    }

    private companion object {
        const val MAX_PENDING_BYTES = 1_048_576
    }
}
