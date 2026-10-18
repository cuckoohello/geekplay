package com.geekplay.platform.gkui

import android.net.LocalSocket
import android.net.LocalSocketAddress
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.util.Locale

internal enum class GocRfcommService(
    val selector: Int,
) {
    IAP2(1),
    SERIAL_PORT(2),
}

/**
 * Ordered SPP stream exposed by GKUI's GOC daemon through the reserved `goc_spp` socket.
 */
internal class GocSppTransport private constructor(
    private val socket: GocSppSocket,
    val remoteAddress: String,
    val service: GocRfcommService,
) : BlockingDuplexByteStream {
    private val input: InputStream = socket.inputStream
    private val output: OutputStream = socket.outputStream
    private val stateLock = Any()
    private val readLock = Any()
    private val writeLock = Any()
    private var closed = false

    override fun send(data: ByteArray) {
        synchronized(writeLock) {
            ensureOpen()
            try {
                output.write(data)
                output.flush()
            } catch (failure: IOException) {
                throw failAndClose(failure)
            }
        }
    }

    override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
        require(maxBytes > 0) { "maxBytes must be positive" }
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        synchronized(readLock) {
            if (isClosed()) return EMPTY
            try {
                if (timeoutMillis == 0L && input.available() == 0) return null
                socket.setReadTimeout(timeoutMillis.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt())
                val buffer = ByteArray(maxBytes)
                return when (val count = input.read(buffer)) {
                    -1 -> EMPTY
                    0 -> null
                    buffer.size -> buffer
                    else -> buffer.copyOf(count)
                }
            } catch (_: SocketTimeoutException) {
                return null
            } catch (failure: IOException) {
                if (isClosed()) return EMPTY
                if (isReadTimeout(failure)) return null
                throw failAndClose(failure)
            }
        }
    }

    override fun close() {
        val shouldClose = synchronized(stateLock) {
            if (closed) {
                false
            } else {
                closed = true
                true
            }
        }
        if (shouldClose) socket.close()
    }

    private fun writeHandshake(address: String, service: GocRfcommService) {
        synchronized(writeLock) {
            try {
                output.write(serviceHandshake(address, service))
                output.flush()
            } catch (failure: IOException) {
                throw failAndClose(failure)
            }
        }
    }

    private fun ensureOpen() {
        if (isClosed()) throw IOException("GOC SPP transport is closed")
    }

    private fun isClosed(): Boolean = synchronized(stateLock) { closed }

    private fun failAndClose(failure: IOException): IOException {
        try {
            close()
        } catch (closeFailure: Throwable) {
            if (closeFailure is Error) throw closeFailure
            if (closeFailure !== failure) failure.addSuppressed(closeFailure)
        }
        return failure
    }

    internal companion object {
        const val SOCKET_NAME = "goc_spp"
        private const val DEFAULT_CONNECT_ATTEMPTS = 3
        private const val DEFAULT_RETRY_DELAY_MILLIS = 200L
        private const val SERVICE_HANDSHAKE_SIZE = 13
        private val EMPTY = ByteArray(0)
        private val PLAIN_ADDRESS = Regex("^[0-9A-Fa-f]{12}$")
        private val COLON_ADDRESS = Regex("^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")

        fun connect(
            bluetoothAddress: String,
            service: GocRfcommService,
        ): GocSppTransport =
            connect(
                bluetoothAddress = bluetoothAddress,
                service = service,
                connectAttempts = DEFAULT_CONNECT_ATTEMPTS,
                retryDelayMillis = DEFAULT_RETRY_DELAY_MILLIS,
                socketFactory = ::AndroidGocSppSocket,
                sleeper = Thread::sleep,
            )

        fun connect(
            bluetoothAddress: String,
            service: GocRfcommService,
            connectAttempts: Int,
            retryDelayMillis: Long,
            socketFactory: () -> GocSppSocket,
            sleeper: (Long) -> Unit,
        ): GocSppTransport {
            require(connectAttempts > 0) { "connectAttempts must be positive" }
            require(retryDelayMillis >= 0) { "retryDelayMillis must not be negative" }
            val address = normalizeBluetoothAddress(bluetoothAddress)
            var lastFailure: IOException? = null
            for (attempt in 1..connectAttempts) {
                val socket = socketFactory()
                try {
                    socket.connectReserved(SOCKET_NAME)
                } catch (failure: IOException) {
                    closeAfterFailure(socket, failure)
                    lastFailure = failure
                    if (!isSocketNotReady(failure) || attempt == connectAttempts) break
                    try {
                        sleeper(retryDelayMillis)
                    } catch (interrupted: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw IOException(
                            "Interrupted while waiting for GOC SPP socket",
                            interrupted,
                        )
                    }
                    continue
                }
                val transport = try {
                    GocSppTransport(socket, address, service)
                } catch (failure: Throwable) {
                    closeAfterFailure(socket, failure)
                    throw failure
                }
                transport.writeHandshake(address, service)
                return transport
            }
            throw IOException(
                "Could not connect to reserved LocalSocket $SOCKET_NAME " +
                    "after $connectAttempts attempts",
                lastFailure,
            )
        }

        fun normalizeBluetoothAddress(value: String): String {
            val address = value.trim()
            require(PLAIN_ADDRESS.matches(address) || COLON_ADDRESS.matches(address)) {
                "Bluetooth address must contain exactly 12 hexadecimal digits"
            }
            return address.replace(":", "").uppercase(Locale.US)
        }

        fun serviceHandshake(
            normalizedAddress: String,
            service: GocRfcommService,
        ): ByteArray {
            require(PLAIN_ADDRESS.matches(normalizedAddress)) {
                "normalizedAddress must contain exactly 12 hexadecimal digits"
            }
            return ByteArray(SERVICE_HANDSHAKE_SIZE).also { handshake ->
                handshake[0] = service.selector.toByte()
                normalizedAddress.toByteArray(Charsets.US_ASCII)
                    .copyInto(handshake, destinationOffset = 1)
            }
        }

        fun isReadTimeout(failure: IOException): Boolean {
            var cause: Throwable? = failure
            while (cause != null) {
                if (cause is SocketTimeoutException) return true
                val message = cause.message.orEmpty()
                if (READ_TIMEOUT_MESSAGES.any { message.contains(it, ignoreCase = true) }) {
                    return true
                }
                cause = cause.cause
            }
            return false
        }

        private fun isSocketNotReady(failure: IOException): Boolean {
            var cause: Throwable? = failure
            while (cause != null) {
                val message = cause.message.orEmpty()
                if (SOCKET_NOT_READY_ERRORS.any { message.contains(it, ignoreCase = true) }) {
                    return true
                }
                cause = cause.cause
            }
            return false
        }

        private fun closeAfterFailure(socket: Closeable, failure: Throwable) {
            try {
                socket.close()
            } catch (closeFailure: Throwable) {
                if (closeFailure is Error) throw closeFailure
                if (closeFailure !== failure) failure.addSuppressed(closeFailure)
            }
        }

        private val SOCKET_NOT_READY_ERRORS = listOf(
            "ENOENT",
            "ECONNREFUSED",
            "No such file or directory",
            "Connection refused",
        )
        private val READ_TIMEOUT_MESSAGES = listOf(
            "EAGAIN",
            "EWOULDBLOCK",
            "Try again",
            "Resource temporarily unavailable",
        )
    }
}

internal interface GocSppSocket : Closeable {
    val inputStream: InputStream
    val outputStream: OutputStream

    fun connectReserved(socketName: String)

    fun setReadTimeout(timeoutMillis: Int)
}

private class AndroidGocSppSocket : GocSppSocket {
    private val socket = LocalSocket(LocalSocket.SOCKET_STREAM)

    override val inputStream: InputStream
        get() = socket.inputStream

    override val outputStream: OutputStream
        get() = socket.outputStream

    override fun connectReserved(socketName: String) {
        socket.connect(
            LocalSocketAddress(socketName, LocalSocketAddress.Namespace.RESERVED),
        )
    }

    override fun setReadTimeout(timeoutMillis: Int) {
        socket.soTimeout = timeoutMillis
    }

    override fun close() {
        socket.close()
    }
}
