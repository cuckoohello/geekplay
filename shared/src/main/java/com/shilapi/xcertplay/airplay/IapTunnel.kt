package com.shilapi.xcertplay.airplay

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Receive-only iAP2-over-CarPlay DataStream tunnel (stream type 130).
 *
 * The TCP stream is NetSocketChaCha20Poly1305 framed, then carries APTransportPackage records.
 * iAP2 bodies with message type `comm` are emitted verbatim for the optional wireless relay.
 */
class IapTunnel(
    private val readKey: ByteArray,
    private val bindAddress: InetAddress = InetAddress.getByName("0.0.0.0"),
) : Closeable {
    interface Listener {
        fun onOpen(remoteAddress: String?) {}
        fun onIap(bytes: ByteArray) {}
        fun onDebug(message: String) {}
        fun onClosed(cause: Throwable?) {}
    }

    private val closed = AtomicBoolean(false)
    private val started = AtomicBoolean(false)
    private val socketActive = AtomicBoolean(false)
    private val readCounter = AtomicLong(0)
    private val servers = mutableListOf<ServerSocket>()
    private val threads = mutableListOf<Thread>()
    private val peerConnected = CountDownLatch(1)
    @Volatile private var socket: Socket? = null
    @Volatile private var listener: Listener = object : Listener {}

    init {
        require(readKey.size == KEY_SIZE_BYTES) { "iAP tunnel key must be $KEY_SIZE_BYTES bytes" }
    }

    fun listen(listener: Listener): Int {
        check(started.compareAndSet(false, true)) { "iAP tunnel listener already started" }
        this.listener = listener
        val primary = bindAny(bindAddress)
        servers += primary
        listener.onDebug("AirPlay iAP tunnel listener bound=${primary.localSocketAddress}")

        val secondaryAddress = if (bindAddress.address.size == IPV6_ADDRESS_BYTES) {
            InetAddress.getByName("0.0.0.0")
        } else {
            InetAddress.getByName("::")
        }
        bindSecondary(secondaryAddress, primary.localPort, listener)

        servers.toList().forEach { server ->
            threads += Thread({ accept(server) }, "airplay-iap-tunnel").apply {
                isDaemon = true
                start()
            }
        }
        return primary.localPort
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        safeClose(socket)
        servers.toList().forEach(::safeClose)
        servers.clear()
        threads.toList().forEach(Thread::interrupt)
        threads.clear()
        peerConnected.countDown()
    }

    /** Waits until the iPhone has connected to the advertised dataPort. */
    fun awaitPeerConnection(timeoutMillis: Long): Boolean {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        return try {
            peerConnected.await(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun bindSecondary(address: InetAddress, port: Int, listener: Listener) {
        val secondary = ServerSocket()
        try {
            secondary.reuseAddress = true
            secondary.bind(InetSocketAddress(address, port))
            servers += secondary
            listener.onDebug("AirPlay iAP tunnel secondary listener bound=${secondary.localSocketAddress}")
        } catch (error: Exception) {
            safeClose(secondary)
            listener.onDebug(
                "AirPlay iAP tunnel secondary listener failed address=$address port=$port: " +
                    "${error.message ?: error.javaClass.simpleName}",
            )
        }
    }

    private fun bindAny(address: InetAddress): ServerSocket =
        ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(address, 0))
        }

    private fun accept(bound: ServerSocket) {
        listener.onDebug("AirPlay iAP tunnel accepting local=${bound.localSocketAddress}")
        while (!closed.get()) {
            val accepted = try {
                bound.accept()
            } catch (error: Exception) {
                if (!closed.get()) listener.onClosed(error)
                return
            }
            if (closed.get()) {
                safeClose(accepted)
                return
            }
            if (!socketActive.compareAndSet(false, true)) {
                listener.onDebug("AirPlay iAP tunnel rejected concurrent peer=${accepted.remoteSocketAddress}")
                safeClose(accepted)
                continue
            }
            socket = accepted
            readCounter.set(0)
            peerConnected.countDown()
            listener.onOpen(accepted.remoteSocketAddress?.toString())
            run(accepted)
        }
    }

    private fun run(sock: Socket) {
        var ciphertext = ByteArray(0)
        var plaintext = ByteArray(0)
        var failure: Throwable? = null
        var announcedData = false
        try {
            sock.setSoLinger(true, 0)
            val input = sock.getInputStream()
            val buffer = ByteArray(READ_CHUNK_BYTES)
            while (!closed.get()) {
                val read = input.read(buffer)
                if (read < 0) {
                    if (ciphertext.isNotEmpty() || plaintext.isNotEmpty()) {
                        throw IOException("AirPlay iAP tunnel peer closed with an incomplete frame")
                    }
                    listener.onDebug("AirPlay iAP tunnel peer EOF")
                    break
                }
                if (read == 0) continue
                if (!announcedData) {
                    announcedData = true
                    listener.onDebug("AirPlay iAP tunnel received data")
                }
                ciphertext = appendBounded(ciphertext, buffer, read, MAX_PENDING_CIPHERTEXT, "ciphertext")
                val decrypted = decryptFrames(ciphertext)
                plaintext = appendBounded(
                    plaintext,
                    decrypted.plaintext,
                    decrypted.plaintext.size,
                    MAX_PENDING_PLAINTEXT,
                    "plaintext",
                )
                ciphertext = decrypted.rest
                plaintext = parsePackages(plaintext)
            }
        } catch (error: Exception) {
            failure = error
        } finally {
            if (socket === sock) socket = null
            socketActive.set(false)
            safeClose(sock)
            if (!closed.get() && failure != null) listener.onClosed(failure)
        }
    }

    private fun decryptFrames(buffer: ByteArray): DecryptedFrames {
        val output = ArrayList<ByteArray>()
        var offset = 0
        while (buffer.size - offset >= FRAME_HEADER_LEN) {
            val length = readU16Le(buffer, offset)
            val frameLength = FRAME_HEADER_LEN + length + TAG_SIZE
            if (buffer.size - offset < frameLength) break
            val aad = buffer.copyOfRange(offset, offset + FRAME_HEADER_LEN)
            val sealed = buffer.copyOfRange(offset + FRAME_HEADER_LEN, offset + frameLength)
            val plain = AirPlayCrypto.chachaOpen(
                readKey,
                AirPlayCrypto.nonce64(readCounter.getAndIncrement()),
                sealed,
                aad,
            )
            output += plain
            offset += frameLength
        }
        return DecryptedFrames(
            plaintext = concatBytes(*output.toTypedArray()),
            rest = buffer.copyOfRange(offset, buffer.size),
        )
    }

    private fun parsePackages(buffer: ByteArray): ByteArray {
        var offset = 0
        while (buffer.size - offset >= PACKAGE_HEADER_LEN) {
            val size = readU32Be(buffer, offset)
            if (size < PACKAGE_HEADER_LEN || size > MAX_PACKAGE_BYTES) {
                throw IOException("AirPlay iAP tunnel invalid package size=$size")
            }
            if (buffer.size - offset < size) break
            val messageType = readU32Be(buffer, offset + MESSAGE_TYPE_OFFSET)
            if (messageType == MSG_TYPE_COMM) {
                listener.onDebug("AirPlay iAP tunnel package type=comm body=${size - PACKAGE_HEADER_LEN}")
                listener.onIap(buffer.copyOfRange(offset + PACKAGE_HEADER_LEN, offset + size))
            }
            offset += size
        }
        return buffer.copyOfRange(offset, buffer.size)
    }

    private fun appendBounded(
        existing: ByteArray,
        source: ByteArray,
        sourceLength: Int,
        maximum: Int,
        label: String,
    ): ByteArray {
        if (sourceLength > maximum - existing.size) {
            throw IOException("AirPlay iAP tunnel $label limit exceeded")
        }
        return ByteArray(existing.size + sourceLength).also {
            existing.copyInto(it)
            source.copyInto(it, existing.size, 0, sourceLength)
        }
    }

    private fun readU16Le(source: ByteArray, offset: Int): Int =
        (source[offset].toInt() and 0xff) or ((source[offset + 1].toInt() and 0xff) shl 8)

    private fun readU32Be(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xff) shl 24) or
            ((source[offset + 1].toInt() and 0xff) shl 16) or
            ((source[offset + 2].toInt() and 0xff) shl 8) or
            (source[offset + 3].toInt() and 0xff)

    private data class DecryptedFrames(
        val plaintext: ByteArray,
        val rest: ByteArray,
    )

    private companion object {
        const val KEY_SIZE_BYTES = 32
        const val IPV6_ADDRESS_BYTES = 16
        const val FRAME_HEADER_LEN = 2
        const val TAG_SIZE = 16
        const val PACKAGE_HEADER_LEN = 32
        const val MESSAGE_TYPE_OFFSET = 16
        const val MSG_TYPE_COMM = 0x636f6d6d
        const val MAX_PACKAGE_BYTES = 4 * 1024 * 1024
        const val MAX_PENDING_PLAINTEXT = MAX_PACKAGE_BYTES + 0xffff
        const val MAX_PENDING_CIPHERTEXT = FRAME_HEADER_LEN + 0xffff + TAG_SIZE
        const val READ_CHUNK_BYTES = 16 * 1024
    }
}
