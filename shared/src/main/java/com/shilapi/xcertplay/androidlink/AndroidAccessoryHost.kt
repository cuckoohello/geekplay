package com.shilapi.xcertplay.androidlink

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier
import com.shilapi.xcertplay.transport.UsbProjectionRoutingMode
import com.shilapi.xcertplay.transport.UsbProjectionTarget
import java.io.Closeable
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

data class AndroidAccessoryIdentity(
    val carId: String,
    val modelId: String,
    val carName: String,
    val usbPin: String,
    val protocolVersion: String = "1.2",
    val vendorData: String = "0000",
) {
    fun serialNumber(): String = listOf(
        carId.take(12),
        modelId.take(8),
        truncateUtf8(carName, 16),
        usbPin.take(12),
        normalizeVersion(protocolVersion),
        vendorData.take(4),
    ).joinToString(";")

    private fun normalizeVersion(value: String): String {
        val parts = value.split('.')
        require(parts.size >= 2) { "ICCOA protocol version must contain major and minor values" }
        return "${parts[0].toInt() and 0xff}.${parts[1].toInt() and 0xff}"
    }

    private fun truncateUtf8(value: String, maximumBytes: Int): String {
        var result = value
        while (result.toByteArray(StandardCharsets.UTF_8).size > maximumBytes && result.isNotEmpty()) {
            result = result.dropLast(1)
        }
        return result
    }
}

class AndroidAccessoryException(
    val kind: AndroidLinkFailureKind,
    val code: AndroidLinkFailureCode,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

internal fun writeUsbPayloadFully(
    data: ByteArray,
    maximumTransferSize: Int,
    transfer: (chunk: ByteArray, count: Int) -> Int,
) {
    require(maximumTransferSize > 0)
    var offset = 0
    while (offset < data.size) {
        val count = minOf(maximumTransferSize, data.size - offset)
        val chunk = if (offset == 0 && count == data.size) {
            data
        } else {
            data.copyOfRange(offset, offset + count)
        }
        val transferred = transfer(chunk, count)
        if (transferred !in 1..count) {
            throw IOException("Accessory USB write transferred $transferred of $count bytes")
        }
        offset += transferred
    }
}

/**
 * Android Open Accessory host implementation used only by the wired ICCOA transport.
 */
class AndroidAccessoryHost(
    context: Context,
    private val usbManager: UsbManager,
    private val identity: AndroidAccessoryIdentity,
    private val permissionAction: String = "${context.packageName}.ANDROID_LINK_USB_PERMISSION",
) {
    private val appContext = context.applicationContext

    sealed class PermissionResult {
        data class Granted(val device: UsbDevice) : PermissionResult()
        data class Denied(val device: UsbDevice) : PermissionResult()
    }

    sealed class AccessoryTransition {
        data class AlreadyAccessory(val device: UsbDevice) : AccessoryTransition()
        data object ReenumerationRequested : AccessoryTransition()
        data class Failed(val error: AndroidAccessoryException) : AccessoryTransition()
    }

    fun discover(expectedAccessoryReenumeration: Boolean = false): List<UsbDevice> =
        usbManager.deviceList.values.filter {
            UsbProjectionDeviceClassifier.classifyAttachment(
                device = it,
                routingMode = UsbProjectionRoutingMode.ICCOA_ONLY,
                expectedAccessoryTarget = if (expectedAccessoryReenumeration) {
                    UsbProjectionTarget.ICCOA_CARLINK
                } else {
                    UsbProjectionTarget.NONE
                },
            ) == UsbProjectionTarget.ICCOA_CARLINK
        }

    fun requestPermission(device: UsbDevice): Boolean {
        requireAndroidLinkDevice(device)
        if (usbManager.hasPermission(device)) return false
        usbManager.requestPermission(device, permissionPendingIntent())
        return true
    }

    fun parsePermissionResult(intent: Intent): PermissionResult? {
        if (intent.action != permissionAction) return null
        val device = intent.usbDevice() ?: return null
        if (!UsbProjectionDeviceClassifier.isAndroidLinkDevice(device.vendorId, device.productId)) {
            return null
        }
        return if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
            PermissionResult.Granted(device)
        } else {
            PermissionResult.Denied(device)
        }
    }

    fun parseAttachedDevice(intent: Intent): UsbDevice? {
        if (intent.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return null
        val device = intent.usbDevice() ?: return null
        return device.takeIf {
            UsbProjectionDeviceClassifier.isAndroidLinkDevice(it.vendorId, it.productId)
        }
    }

    fun parseDetachedDevice(intent: Intent): UsbDevice? {
        if (intent.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return null
        val device = intent.usbDevice() ?: return null
        return device.takeIf {
            UsbProjectionDeviceClassifier.isAndroidLinkDevice(it.vendorId, it.productId)
        }
    }

    fun registerPermissionReceiver(onResult: (PermissionResult) -> Unit): Closeable =
        registerReceiver(IntentFilter(permissionAction)) {
            parsePermissionResult(it)?.let(onResult)
        }

    fun registerAttachReceiver(onAttached: (UsbDevice) -> Unit): Closeable =
        registerReceiver(IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED)) {
            parseAttachedDevice(it)?.let(onAttached)
        }

    fun registerDetachReceiver(onDetached: (UsbDevice) -> Unit): Closeable =
        registerReceiver(IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED)) {
            parseDetachedDevice(it)?.let(onDetached)
        }

    fun enterAccessoryModeAsync(
        device: UsbDevice,
        executor: Executor,
        callback: (AccessoryTransition) -> Unit,
    ) {
        executor.execute {
            callback(enterAccessoryMode(device))
        }
    }

    fun openAccessorySession(
        device: UsbDevice,
        resetExistingSession: Boolean = false,
    ): AndroidAccessorySession {
        requireAndroidLinkDevice(device)
        if (!UsbProjectionDeviceClassifier.isAccessoryMode(device.vendorId, device.productId)) {
            throw AndroidAccessoryException(
                AndroidLinkFailureKind.AOA_SWITCH_FAILED,
                AndroidLinkFailureCode.AOA_START_FAILED,
                "USB device has not entered Android accessory mode",
            )
        }
        if (!usbManager.hasPermission(device)) {
            throw AndroidAccessoryException(
                AndroidLinkFailureKind.USB_PERMISSION_DENIED,
                AndroidLinkFailureCode.USB_PERMISSION_DENIED,
                "USB permission has not been granted",
            )
        }
        val connection = openDevice(device)
        var claimedInterface: UsbInterface? = null
        try {
            val endpoints = findBulkEndpoints(device)
                ?: throw AndroidAccessoryException(
                    AndroidLinkFailureKind.AOA_SWITCH_FAILED,
                    AndroidLinkFailureCode.USB_ENDPOINTS_MISSING,
                    "Android accessory exposes no bulk endpoint pair",
                )
            if (!connection.claimInterface(endpoints.usbInterface, true)) {
                throw AndroidAccessoryException(
                    AndroidLinkFailureKind.USB_IO,
                    AndroidLinkFailureCode.USB_INTERFACE_CLAIM_FAILED,
                    "Android could not claim the accessory USB interface",
                )
            }
            claimedInterface = endpoints.usbInterface
            if (resetExistingSession) {
                resetUsbConnection(connection)
            }
            return AndroidAccessorySession(
                connection = connection,
                usbInterface = endpoints.usbInterface,
                input = endpoints.input,
                output = endpoints.output,
            )
        } catch (error: Throwable) {
            claimedInterface?.let { runCatching { connection.releaseInterface(it) } }
            connection.close()
            throw error
        }
    }

    @SuppressLint("PrivateApi")
    private fun resetUsbConnection(connection: UsbDeviceConnection) {
        runCatching {
            val method = UsbDeviceConnection::class.java.getDeclaredMethod("resetDevice")
            method.isAccessible = true
            method.invoke(connection) as? Boolean
        }.onSuccess { reset ->
            Log.i(TAG, "Existing AOA USB session reset result=${reset == true}")
        }.onFailure { error ->
            Log.w(TAG, "Existing AOA USB session reset unavailable", error)
        }
    }

    private fun enterAccessoryMode(device: UsbDevice): AccessoryTransition {
        return try {
            requireAndroidLinkDevice(device)
            if (UsbProjectionDeviceClassifier.isAccessoryMode(device.vendorId, device.productId)) {
                return AccessoryTransition.AlreadyAccessory(device)
            }
            if (!usbManager.hasPermission(device)) {
                throw AndroidAccessoryException(
                    AndroidLinkFailureKind.USB_PERMISSION_DENIED,
                    AndroidLinkFailureCode.USB_PERMISSION_DENIED,
                    "USB permission has not been granted",
                )
            }
            val connection = openDevice(device)
            try {
                val versionBytes = ByteArray(2)
                val versionLength = connection.controlTransfer(
                    USB_DEVICE_TO_HOST,
                    AOA_GET_PROTOCOL,
                    0,
                    0,
                    versionBytes,
                    versionBytes.size,
                    CONTROL_TIMEOUT_MILLIS,
                )
                if (versionLength != versionBytes.size) {
                    throw AndroidAccessoryException(
                        AndroidLinkFailureKind.AOA_UNSUPPORTED,
                        AndroidLinkFailureCode.AOA_PROTOCOL_QUERY_FAILED,
                        "Phone did not return an Android Open Accessory protocol version",
                    )
                }
                val version =
                    (versionBytes[0].toInt() and 0xff) or
                        ((versionBytes[1].toInt() and 0xff) shl 8)
                if (version !in MINIMUM_AOA_VERSION..MAXIMUM_AOA_VERSION) {
                    throw AndroidAccessoryException(
                        AndroidLinkFailureKind.AOA_UNSUPPORTED,
                        AndroidLinkFailureCode.AOA_PROTOCOL_UNSUPPORTED,
                        "Unsupported Android Open Accessory protocol version $version",
                    )
                }
                val serial = identity.serialNumber()
                listOf(
                    "ICCOA",
                    "CarLink",
                    "ICCOA CarLink",
                    "1.0.0",
                    "http://www.iccoa.cn/",
                    serial,
                ).forEachIndexed { index, value ->
                    val bytes = value.toByteArray(StandardCharsets.UTF_8)
                    val sent = connection.controlTransfer(
                        USB_HOST_TO_DEVICE,
                        AOA_SEND_IDENTITY,
                        0,
                        index,
                        bytes,
                        bytes.size,
                        CONTROL_TIMEOUT_MILLIS,
                    )
                    if (sent != bytes.size) {
                        throw AndroidAccessoryException(
                            AndroidLinkFailureKind.AOA_SWITCH_FAILED,
                            AndroidLinkFailureCode.AOA_IDENTITY_FAILED,
                            "Android accessory identity field $index transferred $sent of ${bytes.size} bytes",
                        )
                    }
                }
                val started = connection.controlTransfer(
                    USB_HOST_TO_DEVICE,
                    AOA_START_ACCESSORY,
                    0,
                    0,
                    null,
                    0,
                    CONTROL_TIMEOUT_MILLIS,
                )
                if (started < 0) {
                    throw AndroidAccessoryException(
                        AndroidLinkFailureKind.AOA_SWITCH_FAILED,
                        AndroidLinkFailureCode.AOA_START_FAILED,
                        "Phone rejected the Android accessory mode request",
                    )
                }
                AccessoryTransition.ReenumerationRequested
            } finally {
                connection.close()
            }
        } catch (error: AndroidAccessoryException) {
            AccessoryTransition.Failed(error)
        } catch (error: SecurityException) {
            AccessoryTransition.Failed(
                AndroidAccessoryException(
                    AndroidLinkFailureKind.USB_PERMISSION_DENIED,
                    AndroidLinkFailureCode.USB_PERMISSION_DENIED,
                    "USB permission was denied",
                    error,
                ),
            )
        } catch (error: Throwable) {
            AccessoryTransition.Failed(
                AndroidAccessoryException(
                    AndroidLinkFailureKind.USB_IO,
                    AndroidLinkFailureCode.USB_IO_FAILED,
                    "Android accessory USB operation failed",
                    error,
                ),
            )
        }
    }

    private fun openDevice(device: UsbDevice): UsbDeviceConnection =
        usbManager.openDevice(device)
            ?: throw AndroidAccessoryException(
                AndroidLinkFailureKind.USB_IO,
                AndroidLinkFailureCode.USB_OPEN_FAILED,
                "UsbManager could not open the Android phone",
            )

    private fun requireAndroidLinkDevice(device: UsbDevice) {
        if (!UsbProjectionDeviceClassifier.isAndroidLinkDevice(device.vendorId, device.productId)) {
            throw AndroidAccessoryException(
                AndroidLinkFailureKind.INTERNAL,
                AndroidLinkFailureCode.INTERNAL,
                "USB device is not a supported ICCOA identity",
            )
        }
    }

    private fun findBulkEndpoints(device: UsbDevice): BulkEndpoints? {
        for (interfaceIndex in 0 until device.interfaceCount) {
            val usbInterface = device.getInterface(interfaceIndex)
            var input: UsbEndpoint? = null
            var output: UsbEndpoint? = null
            for (endpointIndex in 0 until usbInterface.endpointCount) {
                val endpoint = usbInterface.getEndpoint(endpointIndex)
                if (endpoint.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                when (endpoint.direction) {
                    UsbConstants.USB_DIR_IN -> input = endpoint
                    UsbConstants.USB_DIR_OUT -> output = endpoint
                }
            }
            if (input != null && output != null) {
                return BulkEndpoints(usbInterface, input, output)
            }
        }
        return null
    }

    private fun permissionPendingIntent(): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        return PendingIntent.getBroadcast(
            appContext,
            PERMISSION_REQUEST_CODE,
            Intent(permissionAction).setPackage(appContext.packageName),
            flags,
        )
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerReceiver(filter: IntentFilter, onReceive: (Intent) -> Unit): Closeable {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = onReceive(intent)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            appContext.registerReceiver(receiver, filter)
        }
        val registered = AtomicBoolean(true)
        return Closeable {
            if (registered.compareAndSet(true, false)) appContext.unregisterReceiver(receiver)
        }
    }

    private fun Intent.usbDevice(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }

    private data class BulkEndpoints(
        val usbInterface: UsbInterface,
        val input: UsbEndpoint,
        val output: UsbEndpoint,
    )

    companion object {
        private const val TAG = "android-link-usb"
        private const val USB_DEVICE_TO_HOST = 0xc0
        private const val USB_HOST_TO_DEVICE = 0x40
        private const val AOA_GET_PROTOCOL = 51
        private const val AOA_SEND_IDENTITY = 52
        private const val AOA_START_ACCESSORY = 53
        private const val MINIMUM_AOA_VERSION = 1
        private const val MAXIMUM_AOA_VERSION = 2
        private const val CONTROL_TIMEOUT_MILLIS = 1_000
        private const val PERMISSION_REQUEST_CODE = 0x1cc0a
    }
}

class AndroidAccessorySession internal constructor(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val input: UsbEndpoint,
    private val output: UsbEndpoint,
) : BlockingDuplexByteStream {
    private val stateLock = Any()
    private val readLock = Any()
    private val writeLock = Any()
    private var closed = false

    override fun send(data: ByteArray) = synchronized(writeLock) {
        checkOpen()
        writeUsbPayloadFully(data, MAX_TRANSFER_SIZE) { chunk, count ->
            connection.bulkTransfer(output, chunk, count, WRITE_TIMEOUT_MILLIS)
        }
    }

    override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? = synchronized(readLock) {
        checkOpen()
        require(maxBytes > 0) { "maxBytes must be positive" }
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val buffer = ByteArray(minOf(maxBytes, MAX_TRANSFER_SIZE))
        val transferred = connection.bulkTransfer(
            input,
            buffer,
            buffer.size,
            timeoutMillis.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
        )
        when {
            transferred > 0 -> buffer.copyOf(transferred)
            else -> null
        }
    }

    override fun close() {
        synchronized(stateLock) {
            if (closed) return
            closed = true
        }
        runCatching { connection.releaseInterface(usbInterface) }
        connection.close()
    }

    private fun checkOpen() {
        synchronized(stateLock) {
            if (closed) throw IOException("Android accessory USB session is closed")
        }
    }

    companion object {
        private const val MAX_TRANSFER_SIZE = 16_384
        private const val WRITE_TIMEOUT_MILLIS = 1_000
    }
}
