package com.geekplay.transport

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.os.Build
import android.util.Log
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Exact Apple USB identities allowed by the deployment configuration. */
class IphoneUsbMatcher private constructor(
    private val allowedDevices: Set<UsbDeviceId>?,
    private val allowAnyAppleProduct: Boolean,
) {
    constructor(allowedDevices: Collection<UsbDeviceId>) : this(
        allowedDevices.toSet(),
        allowAnyAppleProduct = false,
    )

    init {
        require(allowedDevices == null || allowedDevices.isNotEmpty()) {
            "At least one iPhone USB identity is required when not using Apple-vendor discovery"
        }
        require(allowedDevices == null || allowedDevices.all { it.vendorId == APPLE_VENDOR_ID }) {
            "iPhone USB identities must use Apple vendor ID 0x${APPLE_VENDOR_ID.toString(16)}"
        }
    }

    fun matches(vendorId: Int, productId: Int): Boolean =
        if (allowAnyAppleProduct) vendorId == APPLE_VENDOR_ID
        else UsbDeviceId(vendorId, productId) in allowedDevices.orEmpty()

    companion object {
        /** Apple VID used by LIVI commit 0a3dcaa0bf30d5319506d0e47c7b0d46bc942ec3. */
        const val APPLE_VENDOR_ID = 0x05ac

        /** Discovers every Apple device, matching only the vendor ID confirmed by LIVI. */
        fun appleVendor(): IphoneUsbMatcher = IphoneUsbMatcher(null, allowAnyAppleProduct = true)
    }
}

/**
 * Android USB Host bring-up boundary for a configured iPhone identity.
 *
 * LIVI's fixed commit uses Apple vendor request `0x52`, value `0`, index `4`, and then selects
 * configuration `6`. The vendor request can make the iPhone re-enumerate. Android does not offer
 * Linux sysfs configuration control or a synchronous re-enumeration primitive, so this class
 * closes the first connection and requires the caller to receive, re-authorize, and pass the new
 * [UsbDevice] to [selectCarPlayConfigurationAsync]. All opens run on the supplied executor.
 */
class IphoneUsbHost(
    context: Context,
    private val usbManager: UsbManager,
    private val matcher: IphoneUsbMatcher,
    private val permissionAction: String = "${context.packageName}.IPHONE_USB_PERMISSION",
) {
    private val appContext = context.applicationContext

    sealed class PermissionRequest {
        data class AlreadyGranted(val device: UsbDevice) : PermissionRequest()
        data class Requested(val device: UsbDevice) : PermissionRequest()
    }

    sealed class PermissionResult {
        data class Granted(val device: UsbDevice) : PermissionResult()
        data class Denied(val device: UsbDevice) : PermissionResult()
    }

    sealed class TransitionResult {
        /** The connection was closed; wait for a new matching attached device before continuing. */
        data object ReenumerationRequested : TransitionResult()

        data class Failed(val error: IphoneUsbException) : TransitionResult()
    }

    sealed class Iap2SessionResult {
        data class Connected(
            val session: Iap2UsbSession,
            val ncm: NcmUsbBridge,
        ) : Iap2SessionResult()
        data class Failed(val error: IphoneUsbException) : Iap2SessionResult()
    }

    fun discover(): List<UsbDevice> =
        usbManager.deviceList.values.filter { matcher.matches(it.vendorId, it.productId) }

    @Throws(IphoneUsbException::class)
    fun requestPermission(device: UsbDevice): PermissionRequest {
        requireConfiguredDevice(device)
        if (usbManager.hasPermission(device)) return PermissionRequest.AlreadyGranted(device)

        usbManager.requestPermission(device, permissionPendingIntent())
        return PermissionRequest.Requested(device)
    }

    /** Returns null for unrelated broadcasts, malformed results, or non-configured devices. */
    fun parsePermissionResult(intent: Intent): PermissionResult? {
        if (intent.action != permissionAction) return null
        val device = intent.usbDevice() ?: return null
        if (!matcher.matches(device.vendorId, device.productId)) return null
        return if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
            PermissionResult.Granted(device)
        } else {
            PermissionResult.Denied(device)
        }
    }

    /** Returns the new matching device after the vendor request caused Android USB re-enumeration. */
    fun parseAttachedDevice(intent: Intent): UsbDevice? {
        if (intent.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return null
        val device = intent.usbDevice() ?: return null
        return device.takeIf { matcher.matches(it.vendorId, it.productId) }
    }

    /** Returns the configured iPhone that was removed, ignoring unrelated USB detach broadcasts. */
    fun parseDetachedDevice(intent: Intent): UsbDevice? {
        if (intent.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return null
        val device = intent.usbDevice() ?: return null
        return device.takeIf { matcher.matches(it.vendorId, it.productId) }
    }

    /** Register once for this host instance and close the returned handle to unregister it. */
    fun registerPermissionReceiver(onResult: (PermissionResult) -> Unit): Closeable =
        registerReceiver(IntentFilter(permissionAction)) { parsePermissionResult(it)?.let(onResult) }

    /** Register once for this host instance and close the returned handle to unregister it. */
    fun registerAttachReceiver(onAttached: (UsbDevice) -> Unit): Closeable =
        registerReceiver(IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED)) {
            parseAttachedDevice(it)?.let(onAttached)
        }

    /** Register once for this host instance and close the returned handle to unregister it. */
    fun registerDetachReceiver(onDetached: (UsbDevice) -> Unit): Closeable =
        registerReceiver(IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED)) {
            parseDetachedDevice(it)?.let(onDetached)
        }

    /**
     * Sends the LIVI-evidenced vendor request then closes the connection before re-enumeration.
     * The callback is invoked from [executor].
     */
    fun requestCarPlayReenumerationAsync(
        device: UsbDevice,
        executor: Executor,
        callback: (TransitionResult) -> Unit,
    ) {
        executor.execute {
            callback(runTransition(device) { connection ->
                val response = ByteArray(VENDOR_RESPONSE_LENGTH)
                val transferred = connection.controlTransfer(
                    USB_VENDOR_DEVICE_IN,
                    CARPLAY_CONFIGURATION_REQUEST,
                    0,
                    CARPLAY_CONFIGURATION_INDEX,
                    response,
                    response.size,
                    CONTROL_TRANSFER_TIMEOUT_MILLIS,
                )
                if (transferred != response.size) {
                    throw IphoneUsbException.Protocol(
                        "CarPlay configuration request transferred $transferred of ${response.size} bytes",
                    )
                }
                TransitionResult.ReenumerationRequested
            })
        }
    }

    /**
     * Opens LIVI's USBMUX bulk pipe on the re-enumerated iPhone.
     *
     * This repeats CarPlay configuration selection on the newly opened Android connection and
     * claims the Apple USB Multiplexor interface, preferring the LIVI bulk pair 0x04/0x85.
     * After a successful callback, it owns the returned session and must close it. If the callback
     * throws, this method closes the session before propagating the callback failure.
     */
    fun openIap2UsbSessionAsync(
        device: UsbDevice,
        executor: Executor,
        callback: (Iap2SessionResult) -> Unit,
    ) {
        executor.execute {
            val result = try {
                openDataPaths(device)
            } catch (error: IphoneUsbException) {
                Iap2SessionResult.Failed(error)
            } catch (error: SecurityException) {
                Iap2SessionResult.Failed(
                    IphoneUsbException.PermissionDenied("USB permission was denied", error),
                )
            } catch (error: RuntimeException) {
                Iap2SessionResult.Failed(
                    IphoneUsbException.DeviceUnavailable("iPhone USBMUX operation failed", error),
                )
            }
            try {
                callback(result)
            } catch (error: Throwable) {
                if (result is Iap2SessionResult.Connected) {
                    try {
                        result.session.close()
                    } catch (closeError: Throwable) {
                        error.addSuppressed(closeError)
                    }
                    try {
                        result.ncm.close()
                    } catch (closeError: Throwable) {
                        error.addSuppressed(closeError)
                    }
                }
                throw error
            }
        }
    }

    private fun runTransition(
        device: UsbDevice,
        operation: (UsbDeviceConnection) -> TransitionResult,
    ): TransitionResult = try {
        requireConfiguredDevice(device)
        if (!usbManager.hasPermission(device)) {
            throw IphoneUsbException.PermissionDenied("USB permission has not been granted")
        }
        val connection = usbManager.openDevice(device)
            ?: throw IphoneUsbException.DeviceUnavailable("UsbManager could not open the iPhone")
        try {
            operation(connection)
        } finally {
            connection.close()
        }
    } catch (error: IphoneUsbException) {
        TransitionResult.Failed(error)
    } catch (error: SecurityException) {
        TransitionResult.Failed(IphoneUsbException.PermissionDenied("USB permission was denied", error))
    } catch (error: RuntimeException) {
        TransitionResult.Failed(IphoneUsbException.DeviceUnavailable("iPhone USB operation failed", error))
    }

    private fun openDataPaths(device: UsbDevice): Iap2SessionResult.Connected {
        requireConfiguredDevice(device)
        if (!usbManager.hasPermission(device)) {
            throw IphoneUsbException.PermissionDenied("USB permission has not been granted")
        }
        val connection = usbManager.openDevice(device)
            ?: throw IphoneUsbException.DeviceUnavailable("UsbManager could not open the iPhone")
        var usbMuxClaimed = false
        var usbMuxInterface: UsbInterface? = null
        var session: Iap2UsbSession? = null
        var ncm: NcmUsbBridge? = null
        var sharedConnection: SharedUsbConnection? = null
        try {
            val configuration = IphoneCarPlayConfiguration.find(device)
                ?: throw IphoneUsbException.Protocol(
                    "Re-enumerated iPhone exposes no USBMUX CarPlay configuration",
                )
            if (!connection.setConfiguration(configuration)) {
                Log.w(
                    IphoneCarPlayConfiguration.TAG,
                    "setConfiguration ${configuration.id} reported failure; claiming anyway",
                )
            }
            val usbMux = IphoneCarPlayConfiguration.usbMuxInterface(configuration)
                ?: throw IphoneUsbException.Protocol("CarPlay configuration exposes no USBMUX interface")
            val endpoints = IphoneCarPlayConfiguration.usbMuxEndpoints(usbMux)
                ?: throw IphoneUsbException.Protocol("USBMUX interface exposes no bulk endpoint pair")
            Log.i(
                IphoneCarPlayConfiguration.TAG,
                "usbmux iface=${usbMux.id} alt=${usbMux.alternateSetting} " +
                    "out=0x${endpoints.first.address.toString(16)} in=0x${endpoints.second.address.toString(16)}",
            )
            val ncmFunction = NcmFunctionDiscovery.find(configuration)
                ?: throw IphoneUsbException.Protocol(
                    "iPhone configuration does not expose an NCM function",
                )
            Log.i(
                IphoneCarPlayConfiguration.TAG,
                "ncm config=${configuration.id} " +
                    "control=${ncmFunction.control.id}/${ncmFunction.control.alternateSetting} " +
                    "data=${ncmFunction.data.id}/${ncmFunction.data.alternateSetting} " +
                    "status=${ncmFunction.statusIn?.address?.let { "0x${it.toString(16)}" } ?: "none"} " +
                    "in=0x${ncmFunction.bulkIn.address.toString(16)} " +
                    "out=0x${ncmFunction.bulkOut.address.toString(16)}",
            )
            sharedConnection = SharedUsbConnection(owners = 2, connection::close)
            // On Huawei Android 8, selecting the NCM data alternate setting after USBMUX is
            // claimed invalidates the earlier bulk endpoints. Fully configure NCM first, then
            // claim USBMUX last so no interface state changes occur while USBMUX is active.
            ncm = NcmUsbBridge.open(
                connection = connection,
                function = ncmFunction,
                connectionOwner = sharedConnection,
            )
            if (!connection.claimInterface(usbMux, true)) {
                throw IphoneUsbException.DeviceUnavailable("Android could not claim USBMUX interface 1")
            }
            usbMuxClaimed = true
            usbMuxInterface = usbMux
            session = Iap2UsbSession(
                connection = connection,
                outEndpoint = endpoints.first,
                inEndpoint = endpoints.second,
                claimedInterface = usbMux,
                connectionOwner = sharedConnection,
            )
            return Iap2SessionResult.Connected(session, ncm)
        } catch (error: Throwable) {
            if (session != null) {
                session.close()
            } else {
                if (usbMuxClaimed) usbMuxInterface?.let(connection::releaseInterface)
                sharedConnection?.close() ?: connection.close()
            }
            ncm?.close()
            throw error
        }
    }

    private fun requireConfiguredDevice(device: UsbDevice) {
        if (!matcher.matches(device.vendorId, device.productId)) {
            throw IphoneUsbException.DeviceUnavailable("USB device is not a configured iPhone identity")
        }
    }

    private fun permissionPendingIntent(): PendingIntent {
        val intent = Intent(permissionAction).setPackage(appContext.packageName)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getBroadcast(
            appContext,
            0,
            intent,
            flags,
        )
    }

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

    private fun Intent.usbDevice(): UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(UsbManager.EXTRA_DEVICE)
    }

    companion object {
        private const val USB_VENDOR_DEVICE_IN = 0xc0
        private const val CARPLAY_CONFIGURATION_REQUEST = 0x52
        private const val CARPLAY_CONFIGURATION_INDEX = 0x0004
        private const val VENDOR_RESPONSE_LENGTH = 1
        private const val CONTROL_TRANSFER_TIMEOUT_MILLIS = 1_000
    }

}

/**
 * A blocking, full-duplex USBMUX pipe. A null [read] result means only that its timeout elapsed.
 *
 * All operations must run off the Android main thread. The session does not parse iAP2 frames.
 */
class Iap2UsbSession internal constructor(
    private val connection: UsbDeviceConnection,
    private val outEndpoint: UsbEndpoint,
    private val inEndpoint: UsbEndpoint,
    private val claimedInterface: UsbInterface,
    private val connectionOwner: Closeable,
) : Closeable {
    private val stateLock = Any()
    private val readLock = Any()
    private val writeLock = Any()
    private var closed = false
    private var failure: IphoneUsbException? = null
    private var pendingRead: UsbRequest? = null

    fun write(data: ByteArray, timeoutMillis: Int) = synchronized(writeLock) {
        checkOpen()
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        if (data.isEmpty()) return@synchronized
        val transferred = writeUsbMuxBulk(data.size, timeoutMillis, Build.VERSION.SDK_INT) { offset, length, remainingMillis ->
            checkOpen()
            connection.bulkTransfer(outEndpoint, data, offset, length, remainingMillis)
        }
        if (transferred != data.size) {
            throw failSession("USBMUX write transferred $transferred of ${data.size} bytes")
        }
    }

    /** Returns null only when no completed USB request arrives before [timeoutMillis]. */
    fun read(timeoutMillis: Long): ByteArray? = synchronized(readLock) {
        checkOpen()
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        if (usesSynchronousUsbMuxRead(Build.VERSION.SDK_INT)) {
            val buffer = ByteArray(usbMuxReadChunkBytes(Build.VERSION.SDK_INT))
            val transferred = connection.bulkTransfer(
                inEndpoint,
                buffer,
                buffer.size,
                timeoutMillis.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            )
            return@synchronized if (transferred > 0) buffer.copyOf(transferred) else null
        }
        val request = UsbRequest()
        var initialized = false
        var completionObserved = false
        try {
            if (!request.initialize(connection, inEndpoint)) {
                throw IphoneUsbException.DeviceUnavailable("Android could not initialize USBMUX read request")
            }
            initialized = true
            synchronized(stateLock) {
                checkOpenLocked()
                pendingRead = request
            }
            val buffer = ByteBuffer.allocateDirect(usbMuxReadChunkBytes(Build.VERSION.SDK_INT))
            if (!queueReadRequest(request, buffer)) {
                throw IphoneUsbException.DeviceUnavailable("Android could not queue USBMUX read request")
            }
            val completed = awaitReadRequest(request, timeoutMillis)
            // A null result on API 26+ means awaitReadRequest already cancelled and drained the
            // request. A non-null result is complete. Cancelling either one again poisons the
            // bulk endpoint on Huawei Android 8 and makes the next queue() return false.
            completionObserved = true
            if (completed == null) {
                return@synchronized null
            }
            if (completed !== request) {
                throw failSession("Android completed an unexpected USB request")
            }
            return@synchronized ByteArray(buffer.position()).also {
                buffer.flip()
                buffer.get(it)
            }
        } catch (error: IphoneUsbException) {
            throw error
        } catch (error: RuntimeException) {
            throw failSession("USBMUX read failed", error)
        } finally {
            synchronized(stateLock) {
                if (pendingRead === request) pendingRead = null
            }
            if (initialized && !completionObserved) request.cancel()
            request.close()
        }
    }

    override fun close() {
        val requestToCancel = synchronized(stateLock) {
            if (closed) return
            closed = true
            pendingRead
        }
        requestToCancel?.cancel()
        try {
            connection.releaseInterface(claimedInterface)
        } finally {
            connectionOwner.close()
        }
    }

    private fun checkOpen() {
        synchronized(stateLock) { checkOpenLocked() }
    }

    private fun checkOpenLocked() {
        failure?.let { throw it }
        if (closed) throw IphoneUsbException.DeviceUnavailable("USBMUX session is closed")
    }

    private fun queueReadRequest(request: UsbRequest, buffer: ByteBuffer): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            request.queue(buffer)
        } else {
            @Suppress("DEPRECATION")
            request.queue(buffer, buffer.capacity())
        }

    private fun awaitReadRequest(
        request: UsbRequest,
        timeoutMillis: Long,
    ): UsbRequest? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return try {
                connection.requestWait(timeoutMillis)
            } catch (_: TimeoutException) {
                drainCancelledRead(request)
                null
            }
        }

        val finished = AtomicBoolean(false)
        val timedOut = AtomicBoolean(false)
        val cancellation = Thread(
            {
                try {
                    Thread.sleep(timeoutMillis)
                    if (finished.compareAndSet(false, true)) {
                        timedOut.set(true)
                        request.cancel()
                    }
                } catch (_: InterruptedException) {
                    // The request completed before its timeout.
                }
            },
            "geekplay-usbmux-timeout",
        ).apply {
            isDaemon = true
            start()
        }
        return try {
            val completed = connection.requestWait()
            if (timedOut.get()) null else completed
        } finally {
            finished.set(true)
            cancellation.interrupt()
        }
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.O)
    private fun drainCancelledRead(request: UsbRequest) {
        if (!request.cancel()) {
            throw failSession("Android could not cancel timed out USBMUX read request")
        }
        val completed = try {
            connection.requestWait(CANCEL_DRAIN_TIMEOUT_MILLIS)
        } catch (_: TimeoutException) {
            throw failSession("Timed out draining cancelled USBMUX read request")
        }
        if (completed !== request) {
            throw failSession("Android did not drain the cancelled USBMUX read request")
        }
    }

    private fun failSession(message: String, cause: Throwable? = null): IphoneUsbException.DeviceUnavailable {
        val error = IphoneUsbException.DeviceUnavailable(message, cause)
        synchronized(stateLock) {
            if (failure == null) failure = error
        }
        return error
    }

    private companion object {
        const val CANCEL_DRAIN_TIMEOUT_MILLIS = 1_000L
    }
}

internal class SharedUsbConnection(
    owners: Int,
    private val closeConnection: () -> Unit,
) : Closeable {
    private val remainingOwners = AtomicInteger(owners)

    init {
        require(owners > 0)
    }

    override fun close() {
        val remaining = remainingOwners.decrementAndGet()
        check(remaining >= 0) { "USB connection owner closed more than once" }
        if (remaining == 0) closeConnection()
    }
}

internal fun usbMuxReadChunkBytes(sdkInt: Int): Int =
    if (sdkInt in Build.VERSION_CODES.O..Build.VERSION_CODES.O_MR1) {
        16_384
    } else {
        65_536
    }

/**
 * Huawei's Android 8 USB host stack cannot reliably queue another [UsbRequest] after a timed
 * request is cancelled and drained. A bounded synchronous bulk read supplies the same timeout
 * semantics without invalidating the endpoint.
 */
internal fun usesSynchronousUsbMuxRead(sdkInt: Int): Boolean =
    sdkInt in Build.VERSION_CODES.O..Build.VERSION_CODES.O_MR1

internal fun writeUsbMuxBulk(
    byteCount: Int,
    timeoutMillis: Int,
    sdkInt: Int,
    nowNanos: () -> Long = System::nanoTime,
    transfer: (offset: Int, length: Int, timeoutMillis: Int) -> Int,
): Int {
    if (byteCount == 0) return 0
    if (sdkInt >= Build.VERSION_CODES.P) return transfer(0, byteCount, timeoutMillis)

    // Before Android 9, bulkTransfer truncates requests larger than 16 KiB.
    val startedAt = nowNanos()
    val budgetNanos = timeoutMillis * 1_000_000L
    var written = 0
    while (written < byteCount) {
        val remainingNanos = budgetNanos - (nowNanos() - startedAt)
        if (remainingNanos <= 0) break
        val remainingMillis = ((remainingNanos + 999_999L) / 1_000_000L).toInt()
        val chunkSize = minOf(byteCount - written, 16 * 1024)
        val transferred = transfer(written, chunkSize, remainingMillis)
        if (transferred !in 1..chunkSize) break
        written += transferred
    }
    return written
}

/** USB bring-up failures that precede iAP2 and are distinct from MFi I2C failures. */
sealed class IphoneUsbException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    class PermissionDenied(message: String, cause: Throwable? = null) : IphoneUsbException(message, cause)
    class DeviceUnavailable(message: String, cause: Throwable? = null) : IphoneUsbException(message, cause)
    class TimedOut(message: String, cause: Throwable? = null) : IphoneUsbException(message, cause)
    class Protocol(message: String) : IphoneUsbException(message)
}
