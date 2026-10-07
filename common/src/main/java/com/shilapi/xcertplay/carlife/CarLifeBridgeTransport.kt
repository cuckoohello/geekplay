package com.shilapi.xcertplay.carlife

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.util.Log
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * CarLifeUsbStreamFactory variant that forwards bulk traffic over a loopback
 * TCP bridge. Used only when a debug build sets the "debug.carlife.bridge"
 * system property to "<host>:<port>", so that the Android emulator can reach
 * a host-side libusb helper when QEMU USB passthrough stalls the first
 * bulk-OUT transfer.
 */
internal class CarLifeBridgeStreamFactory(
    private val endpoint: CarLifeBridgeEndpoint,
) : CarLifeUsbStreamFactory {
    override fun open(
        usbManager: UsbManager,
        device: UsbDevice?,
    ): BlockingDuplexByteStream {
        val socket = Socket()
        socket.tcpNoDelay = true
        try {
            socket.connect(
                InetSocketAddress(endpoint.host, endpoint.port),
                CONNECT_TIMEOUT_MILLIS,
            )
        } catch (error: IOException) {
            runCatching { socket.close() }
            throw CarLifeConnectionException(
                CarLifeFailureKind.AOA_UNSUPPORTED,
                "CarLife bridge connect to ${endpoint.host}:${endpoint.port} failed: ${error.message}",
            )
        }
        Log.i(TAG, "CarLife bridge connected to ${endpoint.host}:${endpoint.port}")
        return CarLifeBridgeStream(socket)
    }

    private companion object {
        const val CONNECT_TIMEOUT_MILLIS = 2_000
        const val TAG = "NativeCarLife"
    }
}

internal data class CarLifeBridgeEndpoint(
    val host: String,
    val port: Int,
) {
    companion object {
        fun parse(raw: String?): CarLifeBridgeEndpoint? {
            if (raw.isNullOrBlank()) return null
            val colon = raw.indexOf(':')
            if (colon <= 0 || colon == raw.lastIndex) return null
            val host = raw.substring(0, colon).trim()
            val port = raw.substring(colon + 1).trim().toIntOrNull() ?: return null
            if (host.isEmpty() || port !in 1..65_535) return null
            return CarLifeBridgeEndpoint(host, port)
        }
    }
}

private class CarLifeBridgeStream(
    private val socket: Socket,
) : BlockingDuplexByteStream {
    private val closed = AtomicBoolean(false)
    private val readLock = Any()
    private val writeLock = Any()
    private val input = DataInputStream(socket.getInputStream())
    private val output = socket.getOutputStream()

    override fun send(data: ByteArray) = synchronized(writeLock) {
        checkOpen()
        require(data.size >= OUTER_HEADER_BYTES) {
            "CarLife bridge frame must include its outer header"
        }
        output.write(data, 0, OUTER_HEADER_BYTES)
        output.flush()
        if (data.size > OUTER_HEADER_BYTES) {
            output.write(data, OUTER_HEADER_BYTES, data.size - OUTER_HEADER_BYTES)
            output.flush()
        }
    }

    override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? =
        synchronized(readLock) {
            checkOpen()
            require(maxBytes > 0) { "maxBytes must be positive" }
            require(timeoutMillis > 0) { "timeoutMillis must be positive" }
            socket.soTimeout = timeoutMillis.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val buffer = ByteArray(minOf(maxBytes, MAX_RECV_BYTES))
            val transferred = try {
                input.read(buffer)
            } catch (_: java.net.SocketTimeoutException) {
                return@synchronized null
            } catch (_: EOFException) {
                return@synchronized null
            }
            when {
                transferred <= 0 -> null
                transferred == buffer.size -> buffer
                else -> buffer.copyOf(transferred)
            }
        }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket.close() }
    }

    private fun checkOpen() {
        if (closed.get()) throw IOException("CarLife bridge stream is closed")
    }

    private companion object {
        const val OUTER_HEADER_BYTES = 8
        const val MAX_RECV_BYTES = 16 * 1024
    }
}

internal object NoopCarLifeAoaSwitcher : CarLifeAoaSwitcher {
    override fun switchToAccessory(usbManager: UsbManager, device: UsbDevice) {
        Log.i("NativeCarLife", "AOA switch skipped (bridge mode)")
    }
}

internal object CarLifeBridgeConfig {
    private const val PROPERTY = "debug.carlife.bridge"

    fun resolveEndpoint(): CarLifeBridgeEndpoint? {
        val raw = runCatching {
            val clazz = Class.forName("android.os.SystemProperties")
            val method = clazz.getMethod("get", String::class.java, String::class.java)
            method.invoke(null, PROPERTY, "") as? String
        }.getOrNull()
        return CarLifeBridgeEndpoint.parse(raw)
    }
}
