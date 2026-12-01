package com.geekplay.network

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.util.Log
import com.geekplay.transport.BluetoothRfcommDuplexStream
import java.io.Closeable
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object AndroidWirelessBluetoothAdapterFactory : WirelessBluetoothAdapterFactory {
    override fun create(context: Context): WirelessBluetoothAdapter =
        AndroidWirelessBluetoothAdapter(context)
}

@SuppressLint("MissingPermission", "HardwareIds")
private class AndroidWirelessBluetoothAdapter(
    context: Context,
) : WirelessBluetoothAdapter {
    private val appContext = context.applicationContext
    private val pendingConnections = PendingBluetoothConnections()
    private val adapter =
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: runCatching {
                @Suppress("DEPRECATION")
                BluetoothAdapter.getDefaultAdapter()
            }.getOrNull()

    override val backend = WirelessBluetoothBackendType.ANDROID_RFCOMM
    override val label = "Android RFCOMM"

    override fun readiness(): WirelessBluetoothReadiness = when {
        adapter == null -> WirelessBluetoothReadiness.UNAVAILABLE
        adapter.isEnabled -> WirelessBluetoothReadiness.READY
        else -> WirelessBluetoothReadiness.DISABLED
    }

    override fun devices(
        timeoutMillis: Long,
        endpoint: WirelessBluetoothEndpoint,
    ): List<WirelessBluetoothDevice> {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        val activeAdapter = requireReadyAdapter()
        val bonded = activeAdapter.bondedDevices.orEmpty()
        val connectedAddresses = connectedBluetoothDevices(activeAdapter, timeoutMillis)
            .mapTo(mutableSetOf()) { it.address }
        return selectAndroidBluetoothPhoneCandidates(
            bonded.map { device ->
                AndroidBluetoothDeviceSnapshot(
                    address = device.address,
                    name = device.name.orEmpty(),
                    deviceClass = device.bluetoothClass?.deviceClass,
                    bonded = device.bondState == BluetoothDevice.BOND_BONDED,
                    connected = device.address in connectedAddresses,
                )
            },
        )
    }

    override fun findDevice(
        address: String,
        timeoutMillis: Long,
        endpoint: WirelessBluetoothEndpoint,
    ): WirelessBluetoothDeviceLookup {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        val activeAdapter = requireReadyAdapter()
        val normalizedAddress = normalizeWirelessBluetoothAddress(address)
            ?: return WirelessBluetoothDeviceLookup.NotPaired
        val device = activeAdapter.bondedDevices.orEmpty().firstOrNull {
            it.address.equals(normalizedAddress, ignoreCase = true)
        } ?: return WirelessBluetoothDeviceLookup.NotPaired
        val selected = selectExactAndroidBluetoothPhoneCandidate(
            address = normalizedAddress,
            device = AndroidBluetoothDeviceSnapshot(
                address = device.address,
                name = device.name.orEmpty(),
                deviceClass = device.bluetoothClass?.deviceClass,
                bonded = device.bondState == BluetoothDevice.BOND_BONDED,
                connected = false,
            ),
        )
        return if (selected == null) {
            WirelessBluetoothDeviceLookup.NotPaired
        } else {
            WirelessBluetoothDeviceLookup.Found(selected)
        }
    }

    override fun connect(
        device: WirelessBluetoothDevice,
        endpoint: WirelessBluetoothEndpoint,
    ): WirelessBluetoothConnection {
        val activeAdapter = requireReadyAdapter()
        val normalizedAddress = normalizeWirelessBluetoothAddress(device.address)
            ?: throw WirelessBluetoothConnectException(
                backend = backend,
                kind = WirelessBluetoothFailureKind.DEVICE_NOT_PAIRED,
                mayTryNextDevice = true,
                message = "Invalid Bluetooth address: ${device.address}",
            )
        val bondedDevice = activeAdapter.bondedDevices.orEmpty().firstOrNull {
            it.address.equals(normalizedAddress, ignoreCase = true)
        } ?: throw WirelessBluetoothConnectException(
            backend = backend,
            kind = WirelessBluetoothFailureKind.DEVICE_NOT_PAIRED,
            mayTryNextDevice = true,
            message = "Bluetooth device $normalizedAddress is not paired",
        )
        val socket = bondedDevice.createRfcommSocketToServiceRecord(endpoint.serviceUuid)
        try {
            pendingConnections.register(socket)
            // Android Bluetooth discovery time-slices the baseband and can add seconds to RFCOMM
            // establishment. The user already selected an exact bonded phone.
            runCatching {
                if (activeAdapter.isDiscovering) activeAdapter.cancelDiscovery()
            }
            connectBluetoothSocket(socket::connect, socket::close, normalizedAddress)
            pendingConnections.transfer(socket)
            return WirelessBluetoothConnection(
                stream = BluetoothRfcommDuplexStream(socket),
                accessoryBluetoothMac = accessoryBluetoothMac(
                    adapterAddress = runCatching { activeAdapter.address }.getOrNull(),
                    unavailableLocalAddress = endpoint.unavailableLocalAddress,
                ),
            )
        } catch (error: Throwable) {
            pendingConnections.remove(socket)
            runCatching { socket.close() }
            if (error is Error) throw error
            throw WirelessBluetoothConnectException(
                backend = backend,
                kind = WirelessBluetoothFailureKind.TRANSPORT_CONNECT,
                mayTryNextDevice = true,
                message = "Could not connect RFCOMM to $normalizedAddress",
                cause = error,
            )
        }
    }

    override fun close() = pendingConnections.close()

    private fun requireReadyAdapter(): BluetoothAdapter = when (readiness()) {
        WirelessBluetoothReadiness.READY -> requireNotNull(adapter)
        WirelessBluetoothReadiness.DISABLED -> throw IOException("Bluetooth is not enabled")
        WirelessBluetoothReadiness.UNAVAILABLE -> throw IOException("Bluetooth adapter is unavailable")
    }

    private fun connectedBluetoothDevices(
        adapter: BluetoothAdapter,
        timeoutMillis: Long,
    ): Set<BluetoothDevice> {
        if (timeoutMillis == 0L) return emptySet()
        val deadline = deadlineAfter(timeoutMillis)
        return buildSet {
            addAll(
                connectedBluetoothDevices(
                    adapter,
                    BluetoothProfile.HEADSET,
                    remainingMillis(deadline),
                ),
            )
            addAll(
                connectedBluetoothDevices(
                    adapter,
                    BluetoothProfile.A2DP,
                    remainingMillis(deadline),
                ),
            )
        }
    }

    private fun connectedBluetoothDevices(
        adapter: BluetoothAdapter,
        profile: Int,
        timeoutMillis: Long,
    ): Set<BluetoothDevice> {
        if (timeoutMillis <= 0) return emptySet()
        val ready = CountDownLatch(1)
        val devices = AtomicReference<Set<BluetoothDevice>>(emptySet())
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profileId: Int, proxy: BluetoothProfile) {
                try {
                    devices.set(proxy.connectedDevices.orEmpty().toSet())
                } catch (error: RuntimeException) {
                    Log.w(TAG, "Could not read Bluetooth profile $profileId", error)
                } finally {
                    runCatching { adapter.closeProfileProxy(profileId, proxy) }
                    ready.countDown()
                }
            }

            override fun onServiceDisconnected(profileId: Int) {
                ready.countDown()
            }
        }
        if (!adapter.getProfileProxy(appContext, listener, profile)) return emptySet()
        try {
            ready.await(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return devices.get()
    }

    private companion object {
        const val TAG = "geekplay-rfcomm"
    }
}

internal data class AndroidBluetoothDeviceSnapshot(
    val address: String,
    val name: String,
    val deviceClass: Int?,
    val bonded: Boolean,
    val connected: Boolean,
)

internal fun selectExactAndroidBluetoothPhoneCandidate(
    address: String,
    device: AndroidBluetoothDeviceSnapshot?,
): WirelessBluetoothDevice? {
    val normalizedAddress = normalizeWirelessBluetoothAddress(address) ?: return null
    return device
        ?.takeIf {
            it.bonded &&
                it.deviceClass == BluetoothClass.Device.PHONE_SMART &&
                normalizeWirelessBluetoothAddress(it.address) == normalizedAddress
        }
        ?.let {
            WirelessBluetoothDevice(
                address = normalizedAddress,
                name = it.name,
                // The exact selection removes the need for HFP/A2DP proxy lookup. RFCOMM connect
                // is the authoritative liveness check.
                connected = false,
            )
        }
}

internal fun selectAndroidBluetoothPhoneCandidates(
    devices: List<AndroidBluetoothDeviceSnapshot>,
): List<WirelessBluetoothDevice> =
    devices.asSequence()
        .filter { it.bonded && it.deviceClass == BluetoothClass.Device.PHONE_SMART }
        .map {
            WirelessBluetoothDevice(
                address = it.address,
                name = it.name,
                connected = it.connected,
            )
        }
        .sortedWith(
            compareByDescending<WirelessBluetoothDevice>(WirelessBluetoothDevice::connected)
                .thenBy { it.name.lowercase(Locale.US) }
                .thenBy(WirelessBluetoothDevice::address),
        )
        .toList()

internal fun accessoryBluetoothMac(
    adapterAddress: String?,
    unavailableLocalAddress: String,
): String =
    normalizeWirelessBluetoothAddress(adapterAddress.orEmpty())
        ?.takeUnless { it == ADAPTER_ADDRESS_PLACEHOLDER }
        ?: unavailableLocalAddress

internal fun connectBluetoothSocket(
    connect: () -> Unit,
    close: () -> Unit,
    address: String,
) {
    val result = AtomicReference<Throwable?>()
    val connected = CountDownLatch(1)
    Thread(
        {
            try {
                connect()
            } catch (error: Throwable) {
                result.set(error)
            } finally {
                connected.countDown()
            }
        },
        "geekplay-rfcomm-connect",
    ).apply {
        isDaemon = true
        start()
    }
    val completed = try {
        connected.await(RFCOMM_CONNECT_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
    } catch (error: InterruptedException) {
        runCatching(close)
        awaitConnectExit(connected)
        Thread.currentThread().interrupt()
        throw IOException("Interrupted while connecting RFCOMM to $address", error)
    }
    if (!completed) {
        runCatching(close)
        awaitConnectExit(connected)
        throw IOException(
            "Timed out after ${RFCOMM_CONNECT_TIMEOUT_MILLIS}ms connecting RFCOMM to $address",
        )
    }
    when (val failure = result.get()) {
        null -> Unit
        is IOException -> throw failure
        is Error -> throw failure
        else -> throw IOException("Could not connect RFCOMM to $address", failure)
    }
}

private fun awaitConnectExit(connected: CountDownLatch) {
    var interrupted = false
    while (true) {
        try {
            connected.await()
            break
        } catch (_: InterruptedException) {
            interrupted = true
        }
    }
    if (interrupted) Thread.currentThread().interrupt()
}

/** Pending sockets belong to the adapter until connect hands them to the caller. */
internal class PendingBluetoothConnections : Closeable {
    private val lock = Any()
    private val pending = mutableSetOf<Closeable>()
    private var closed = false

    fun register(socket: Closeable) = synchronized(lock) {
        if (closed) throw IOException("Bluetooth adapter is closed")
        pending.add(socket)
        Unit
    }

    fun transfer(socket: Closeable) = synchronized(lock) {
        if (closed || !pending.remove(socket)) {
            throw IOException("Bluetooth connection was cancelled")
        }
    }

    fun remove(socket: Closeable) = synchronized(lock) { pending.remove(socket); Unit }

    override fun close() {
        val sockets = synchronized(lock) {
            if (closed) return
            closed = true
            pending.toList().also { pending.clear() }
        }
        sockets.forEach { runCatching { it.close() } }
    }
}

private fun deadlineAfter(timeoutMillis: Long): Long {
    val now = System.nanoTime()
    val delta = timeoutMillis.coerceAtMost(Long.MAX_VALUE / NANOS_PER_MILLISECOND) *
        NANOS_PER_MILLISECOND
    return if (Long.MAX_VALUE - now < delta) Long.MAX_VALUE else now + delta
}

private fun remainingMillis(deadlineNanos: Long): Long {
    val remaining = deadlineNanos - System.nanoTime()
    if (remaining <= 0) return 0
    return TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1)
}

private const val RFCOMM_CONNECT_TIMEOUT_MILLIS = 15_000L
private const val NANOS_PER_MILLISECOND = 1_000_000L
private const val ADAPTER_ADDRESS_PLACEHOLDER = "02:00:00:00:00:00"
