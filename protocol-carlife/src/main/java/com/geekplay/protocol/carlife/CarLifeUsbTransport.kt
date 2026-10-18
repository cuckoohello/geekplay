package com.geekplay.protocol.carlife

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.os.Build
import android.util.Log
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

internal fun interface CarLifeAoaSwitcher {
    fun switchToAccessory(usbManager: UsbManager, device: UsbDevice)
}

internal fun interface CarLifeAoaControlTransfer {
    fun transfer(
        requestType: Int,
        request: Int,
        value: Int,
        index: Int,
        data: ByteArray?,
        length: Int,
    ): Int
}

internal class CarLifeAoaNegotiator(
    private val controlTransfer: CarLifeAoaControlTransfer,
) {
    fun switchToAccessory(): Int {
        val versionBytes = ByteArray(2)
        val versionLength = controlTransfer.transfer(
            USB_DIRECTION_IN or USB_TYPE_VENDOR,
            AOA_GET_PROTOCOL,
            0,
            0,
            versionBytes,
            versionBytes.size,
        )
        if (versionLength != versionBytes.size) {
            throw unsupported("Phone did not return an AOA protocol version")
        }
        val version =
            (versionBytes[0].toInt() and 0xff) or
                ((versionBytes[1].toInt() and 0xff) shl 8)
        if (version !in MIN_PROTOCOL_VERSION..MAX_PROTOCOL_VERSION) {
            throw unsupported("Phone reported unsupported AOA protocol version $version")
        }

        ACCESSORY_IDENTITIES.forEachIndexed { index, identity ->
            val bytes = identity.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
            val transferred = controlTransfer.transfer(
                USB_DIRECTION_OUT or USB_TYPE_VENDOR,
                AOA_SEND_IDENT,
                0,
                index,
                bytes,
                bytes.size,
            )
            if (transferred != bytes.size) {
                throw unsupported("Phone rejected AOA identity index $index")
            }
        }
        val started = controlTransfer.transfer(
            USB_DIRECTION_OUT or USB_TYPE_VENDOR,
            AOA_START_ACCESSORY,
            0,
            0,
            null,
            0,
        )
        if (started < 0) {
            throw unsupported("Phone rejected the AOA accessory-mode request")
        }
        return version
    }

    private fun unsupported(message: String): CarLifeConnectionException =
        CarLifeConnectionException(CarLifeFailureKind.AOA_UNSUPPORTED, message)

    private companion object {
        const val USB_DIRECTION_OUT = 0x00
        const val USB_DIRECTION_IN = 0x80
        const val USB_TYPE_VENDOR = 0x40
        const val AOA_GET_PROTOCOL = 51
        const val AOA_SEND_IDENT = 52
        const val AOA_START_ACCESSORY = 53
        const val MIN_PROTOCOL_VERSION = 1
        const val MAX_PROTOCOL_VERSION = 2
        val ACCESSORY_IDENTITIES = listOf(
            "Baidu",
            "CarLife",
            "Baidu CarLife",
            "1.0.0",
            "http://carlife.baidu.com/",
            "0720SerialNo.",
        )
    }
}

/**
 * Android Open Accessory control requests follow the AOSP AOA 1.0 wire protocol.
 */
internal object AndroidCarLifeAoaSwitcher : CarLifeAoaSwitcher {
    override fun switchToAccessory(usbManager: UsbManager, device: UsbDevice) {
        val connection = usbManager.openDevice(device)
            ?: throw CarLifeConnectionException(
                CarLifeFailureKind.AOA_UNSUPPORTED,
                "Android could not open the phone for AOA negotiation",
            )
        try {
            val version = CarLifeAoaNegotiator(
                CarLifeAoaControlTransfer {
                    requestType,
                    request,
                    value,
                    index,
                    data,
                    length,
                    ->
                    connection.controlTransfer(
                        requestType,
                        request,
                        value,
                        index,
                        data,
                        length,
                        CONTROL_TRANSFER_TIMEOUT_MILLIS,
                    )
                },
            ).switchToAccessory()
            Log.i(TAG, "AOA protocol version=$version")
            Log.i(TAG, "AOA accessory mode requested")
        } finally {
            connection.close()
        }
    }

    private const val CONTROL_TRANSFER_TIMEOUT_MILLIS = 2_000
    private const val TAG = "NativeCarLife"
}

internal fun interface CarLifeUsbStreamFactory {
    fun open(usbManager: UsbManager, device: UsbDevice?): BlockingDuplexByteStream
}

internal object AndroidCarLifeUsbStreamFactory : CarLifeUsbStreamFactory {
    override fun open(
        usbManager: UsbManager,
        device: UsbDevice?,
    ): BlockingDuplexByteStream {
        requireNotNull(device) { "CarLife USB factory requires a non-null UsbDevice" }
        val endpoints = findBulkEndpoints(device)
            ?: throw CarLifeConnectionException(
                CarLifeFailureKind.AOA_UNSUPPORTED,
                "CarLife accessory exposes no bulk IN/OUT endpoint pair",
            )
        val connection = usbManager.openDevice(device)
            ?: throw CarLifeConnectionException(
                CarLifeFailureKind.USB_PERMISSION_DENIED,
                "Android could not open the CarLife accessory",
            )
        if (!connection.claimInterface(endpoints.usbInterface, true)) {
            connection.close()
            throw CarLifeConnectionException(
                CarLifeFailureKind.AOA_UNSUPPORTED,
                "Android could not claim the CarLife accessory interface",
            )
        }
        Log.i(
            TAG,
            "USB claimed interface=${endpoints.usbInterface.id}/" +
                "${endpoints.usbInterface.alternateSetting} " +
                "bulkIn=0x${endpoints.inputEndpoint.address.toString(16)} " +
                "bulkOut=0x${endpoints.outputEndpoint.address.toString(16)}",
        )
        return AndroidCarLifeUsbStream(
            connection = connection,
            usbInterface = endpoints.usbInterface,
            inputEndpoint = endpoints.inputEndpoint,
            outputEndpoint = endpoints.outputEndpoint,
        )
    }

    internal fun findBulkEndpoints(device: UsbDevice): CarLifeUsbEndpoints? {
        for (interfaceIndex in 0 until device.interfaceCount) {
            val usbInterface = device.getInterface(interfaceIndex)
            var input: UsbEndpoint? = null
            var output: UsbEndpoint? = null
            for (endpointIndex in 0 until usbInterface.endpointCount) {
                val endpoint = usbInterface.getEndpoint(endpointIndex)
                if (endpoint.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                when (endpoint.direction) {
                    UsbConstants.USB_DIR_IN -> if (input == null) input = endpoint
                    UsbConstants.USB_DIR_OUT -> if (output == null) output = endpoint
                }
            }
            if (input != null && output != null) {
                return CarLifeUsbEndpoints(usbInterface, input, output)
            }
        }
        return null
    }

    private const val TAG = "NativeCarLife"
}

internal data class CarLifeUsbEndpoints(
    val usbInterface: UsbInterface,
    val inputEndpoint: UsbEndpoint,
    val outputEndpoint: UsbEndpoint,
)

internal fun interface CarLifeUsbBulkTransfer {
    fun write(
        data: ByteArray,
        offset: Int,
        byteCount: Int,
        timeoutMillis: Int,
    ): Int
}

internal fun usesTimedSynchronousUsbTransfer(sdkInt: Int): Boolean =
    sdkInt < Build.VERSION_CODES.O

internal class CarLifeUsbWriter(
    private val maxTransferBytes: Int,
    private val timeoutMillis: Int,
    private val transfer: CarLifeUsbBulkTransfer,
) {
    fun send(data: ByteArray) {
        require(data.size >= OUTER_HEADER_BYTES) {
            "CarLife USB frame must include its outer header"
        }
        writeFully(data, offset = 0, byteCount = OUTER_HEADER_BYTES)
        writeFully(
            data,
            offset = OUTER_HEADER_BYTES,
            byteCount = data.size - OUTER_HEADER_BYTES,
        )
    }

    private fun writeFully(
        data: ByteArray,
        offset: Int,
        byteCount: Int,
    ) {
        var currentOffset = offset
        val endOffset = offset + byteCount
        while (currentOffset < endOffset) {
            val requested = minOf(maxTransferBytes, endOffset - currentOffset)
            val transferred = transfer.write(
                data,
                currentOffset,
                requested,
                timeoutMillis,
            )
            if (transferred !in 1..requested) {
                throw IOException(
                    "CarLife USB write transferred $transferred of $requested bytes",
                )
            }
            currentOffset += transferred
        }
    }

    private companion object {
        const val OUTER_HEADER_BYTES = 8
    }
}

internal fun interface CarLifeUsbCompletionSource<T : Any> {
    fun waitForNext(timeoutMillis: Long): T?
}

internal class CarLifeUsbCompletionRouter<T : Any>(
    private val source: CarLifeUsbCompletionSource<T>,
) {
    private val monitor = java.lang.Object()
    private val completed = mutableListOf<T>()
    private var sourceWaitInProgress = false

    fun await(expected: T, timeoutMillis: Long): Boolean {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val deadlineNanos = System.nanoTime() + timeoutMillis * NANOS_PER_MILLISECOND
        while (true) {
            var waitOnSource = false
            synchronized(monitor) {
                val completedIndex = completed.indexOfFirst { it === expected }
                if (completedIndex >= 0) {
                    completed.removeAt(completedIndex)
                    return true
                }
                val remainingNanos = deadlineNanos - System.nanoTime()
                if (remainingNanos <= 0L) return false
                if (sourceWaitInProgress) {
                    try {
                        monitor.wait(
                            remainingNanos / NANOS_PER_MILLISECOND,
                            (remainingNanos % NANOS_PER_MILLISECOND).toInt(),
                        )
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return false
                    }
                } else {
                    sourceWaitInProgress = true
                    waitOnSource = true
                }
            }
            if (!waitOnSource) continue

            var next: T? = null
            try {
                val remainingNanos = deadlineNanos - System.nanoTime()
                if (remainingNanos <= 0L) return false
                val remainingMillis =
                    ((remainingNanos + NANOS_PER_MILLISECOND - 1L) /
                        NANOS_PER_MILLISECOND).coerceAtLeast(1L)
                next = source.waitForNext(remainingMillis)
            } finally {
                synchronized(monitor) {
                    next?.let(completed::add)
                    sourceWaitInProgress = false
                    monitor.notifyAll()
                }
            }
            if (next == null) return false
        }
    }

    private companion object {
        const val NANOS_PER_MILLISECOND = 1_000_000L
    }
}

private class AndroidCarLifeUsbStream(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val inputEndpoint: UsbEndpoint,
    private val outputEndpoint: UsbEndpoint,
) : BlockingDuplexByteStream {
    private val closed = AtomicBoolean(false)
    private val readLock = Any()
    private val writeLock = Any()
    private val outRequest = UsbRequest().also { it.initialize(connection, outputEndpoint) }
    private val inRequest = UsbRequest().also { it.initialize(connection, inputEndpoint) }
    private val inputBuffer = ByteBuffer.allocateDirect(USB_TRANSFER_BYTES).apply { limit(0) }
    private val synchronousInputBytes = ByteArray(USB_TRANSFER_BYTES)
    private val outputBuffer = ByteBuffer.allocateDirect(USB_TRANSFER_BYTES)
    private val completionRouter = CarLifeUsbCompletionRouter<UsbRequest>(
        CarLifeUsbCompletionSource(::waitForNextRequest),
    )
    private val writer = CarLifeUsbWriter(
        maxTransferBytes = USB_TRANSFER_BYTES,
        timeoutMillis = WRITE_TIMEOUT_MILLIS,
        transfer = CarLifeUsbBulkTransfer { data, offset, byteCount, timeoutMillis ->
            queueBulkOut(data, offset, byteCount, timeoutMillis)
        },
    )

    override fun send(data: ByteArray) = synchronized(writeLock) {
        checkOpen()
        writer.send(data)
    }

    override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
        require(maxBytes > 0) { "maxBytes must be positive" }
        val output = ByteArray(minOf(maxBytes, USB_TRANSFER_BYTES))
        val read = recvInto(output, 0, output.size, timeoutMillis) ?: return null
        return when {
            read == 0 -> ByteArray(0)
            read == output.size -> output
            else -> output.copyOf(read)
        }
    }

    override fun recvInto(
        target: ByteArray,
        offset: Int,
        maxBytes: Int,
        timeoutMillis: Long,
    ): Int? = synchronized(readLock) {
        checkOpen()
        require(offset >= 0 && maxBytes > 0 && offset <= target.size - maxBytes) {
            "Invalid receive range offset=$offset maxBytes=$maxBytes size=${target.size}"
        }
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val buffer = inputBuffer
        if (!buffer.hasRemaining()) {
            buffer.clear()
            val transferred = readBulkIn(buffer, timeoutMillis)
            if (transferred <= 0) {
                buffer.limit(0)
                return@synchronized null
            }
            buffer.flip()
        }
        val count = minOf(maxBytes, buffer.remaining())
        buffer.get(target, offset, count)
        count
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { outRequest.cancel() }
        runCatching { inRequest.cancel() }
        runCatching { outRequest.close() }
        runCatching { inRequest.close() }
        runCatching { connection.releaseInterface(usbInterface) }
        connection.close()
    }

    private fun queueBulkOut(
        data: ByteArray,
        offset: Int,
        byteCount: Int,
        timeoutMillis: Int,
    ): Int {
        if (usesTimedSynchronousUsbTransfer(Build.VERSION.SDK_INT)) {
            return connection.bulkTransfer(
                outputEndpoint,
                data,
                offset,
                byteCount,
                timeoutMillis,
            )
        }
        val buffer = outputBuffer
        buffer.clear()
        buffer.put(data, offset, byteCount)
        buffer.flip()
        if (!queueRequest(outRequest, buffer)) return -1
        if (!completionRouter.await(outRequest, timeoutMillis.toLong())) return -1
        return buffer.position()
    }

    private fun readBulkIn(buffer: ByteBuffer, timeoutMillis: Long): Int {
        if (usesTimedSynchronousUsbTransfer(Build.VERSION.SDK_INT)) {
            val transferred = connection.bulkTransfer(
                inputEndpoint,
                synchronousInputBytes,
                0,
                synchronousInputBytes.size,
                timeoutMillis.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            )
            if (transferred > 0) {
                buffer.put(synchronousInputBytes, 0, transferred)
            }
            return transferred
        }
        if (!queueRequest(inRequest, buffer)) return -1
        if (!completionRouter.await(inRequest, timeoutMillis)) return -1
        return buffer.position()
    }

    private fun queueRequest(request: UsbRequest, buffer: ByteBuffer): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            request.queue(buffer)
        } else {
            @Suppress("DEPRECATION")
            request.queue(buffer, buffer.remaining())
        }
    }

    private fun waitForNextRequest(timeoutMillis: Long): UsbRequest? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { connection.requestWait(timeoutMillis) }.getOrNull()
        } else {
            @Suppress("DEPRECATION")
            connection.requestWait()
        }
    }

    private fun checkOpen() {
        if (closed.get()) throw IOException("CarLife USB transport is closed")
    }

    companion object {
        private const val USB_TRANSFER_BYTES = 16 * 1024
        private const val WRITE_TIMEOUT_MILLIS = 5_000
    }
}
