package com.shilapi.xcertplay.carlife

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.util.Log
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal fun interface CarLifeAoaSwitcher {
    fun switchToAccessory(usbManager: UsbManager, device: UsbDevice)
}

/**
 * Android Open Accessory identity and requests follow Baidu's Apache-2.0 CarLife vehicle sample.
 */
internal object AndroidCarLifeAoaSwitcher : CarLifeAoaSwitcher {
    override fun switchToAccessory(usbManager: UsbManager, device: UsbDevice) {
        val connection = usbManager.openDevice(device)
            ?: throw CarLifeConnectionException(
                CarLifeFailureKind.AOA_UNSUPPORTED,
                "Android could not open the phone for AOA negotiation",
            )
        try {
            val versionBytes = ByteArray(2)
            val versionLength = connection.controlTransfer(
                UsbConstants.USB_DIR_IN or UsbConstants.USB_TYPE_VENDOR,
                AOA_GET_PROTOCOL,
                0,
                0,
                versionBytes,
                versionBytes.size,
                CONTROL_TRANSFER_TIMEOUT_MILLIS,
            )
            if (versionLength != versionBytes.size) {
                throw CarLifeConnectionException(
                    CarLifeFailureKind.AOA_UNSUPPORTED,
                    "Phone did not return an AOA protocol version",
                )
            }
            val version =
                (versionBytes[0].toInt() and 0xff) or
                    ((versionBytes[1].toInt() and 0xff) shl 8)
            if (version !in 1..2) {
                throw CarLifeConnectionException(
                    CarLifeFailureKind.AOA_UNSUPPORTED,
                    "Phone reported unsupported AOA protocol version $version",
                )
            }
            Log.i(TAG, "AOA protocol version=$version")

            ACCESSORY_IDENTITIES.forEachIndexed { index, identity ->
                val bytes = identity.toByteArray(Charsets.UTF_8)
                val transferred = connection.controlTransfer(
                    UsbConstants.USB_DIR_OUT or UsbConstants.USB_TYPE_VENDOR,
                    AOA_SEND_IDENT,
                    0,
                    index,
                    bytes,
                    bytes.size,
                    CONTROL_TRANSFER_TIMEOUT_MILLIS,
                )
                if (transferred < 0) {
                    throw CarLifeConnectionException(
                        CarLifeFailureKind.AOA_UNSUPPORTED,
                        "Phone rejected AOA identity index $index",
                    )
                }
            }
            val started = connection.controlTransfer(
                UsbConstants.USB_DIR_OUT or UsbConstants.USB_TYPE_VENDOR,
                AOA_START_ACCESSORY,
                0,
                0,
                null,
                0,
                CONTROL_TRANSFER_TIMEOUT_MILLIS,
            )
            if (started < 0) {
                throw CarLifeConnectionException(
                    CarLifeFailureKind.AOA_UNSUPPORTED,
                    "Phone rejected the AOA accessory-mode request",
                )
            }
            Log.i(TAG, "AOA accessory mode requested")
        } finally {
            connection.close()
        }
    }

    private const val AOA_GET_PROTOCOL = 51
    private const val AOA_SEND_IDENT = 52
    private const val AOA_START_ACCESSORY = 53
    private const val CONTROL_TRANSFER_TIMEOUT_MILLIS = 2_000
    private const val TAG = "NativeCarLife"
    private val ACCESSORY_IDENTITIES = listOf(
        "Baidu",
        "CarLife",
        "Baidu CarLife",
        "1.0.0",
        "http://carlife.baidu.com/",
        "0720SerialNo.",
    )
}

internal fun interface CarLifeUsbStreamFactory {
    fun open(usbManager: UsbManager, device: UsbDevice): BlockingDuplexByteStream
}

internal object AndroidCarLifeUsbStreamFactory : CarLifeUsbStreamFactory {
    override fun open(
        usbManager: UsbManager,
        device: UsbDevice,
    ): BlockingDuplexByteStream {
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

private class AndroidCarLifeUsbStream(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val inputEndpoint: UsbEndpoint,
    private val outputEndpoint: UsbEndpoint,
) : BlockingDuplexByteStream {
    private val closed = AtomicBoolean(false)
    private val readLock = Any()
    private val writeLock = Any()
    private val writer = CarLifeUsbWriter(
        maxTransferBytes = USB_TRANSFER_BYTES,
        timeoutMillis = WRITE_TIMEOUT_MILLIS,
        transfer = CarLifeUsbBulkTransfer { data, offset, byteCount, timeoutMillis ->
            connection.bulkTransfer(
                outputEndpoint,
                data,
                offset,
                byteCount,
                timeoutMillis,
            )
        },
    )

    override fun send(data: ByteArray) = synchronized(writeLock) {
        checkOpen()
        writer.send(data)
    }

    override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? =
        synchronized(readLock) {
            checkOpen()
            require(maxBytes > 0) { "maxBytes must be positive" }
            require(timeoutMillis > 0) { "timeoutMillis must be positive" }
            val buffer = ByteArray(minOf(maxBytes, USB_TRANSFER_BYTES))
            val transferred = connection.bulkTransfer(
                inputEndpoint,
                buffer,
                buffer.size,
                timeoutMillis.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            )
            when {
                transferred <= 0 -> null
                transferred == buffer.size -> buffer
                else -> buffer.copyOf(transferred)
            }
        }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { connection.releaseInterface(usbInterface) }
        connection.close()
    }

    private fun checkOpen() {
        if (closed.get()) throw IOException("CarLife USB transport is closed")
    }

    companion object {
        private const val USB_TRANSFER_BYTES = 16 * 1024
        private const val WRITE_TIMEOUT_MILLIS = 5_000
    }
}
