package com.shilapi.xcertplay.network

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.shilapi.xcertplay.transport.BluetoothRfcommDuplexStream
import com.shilapi.xcertplay.transport.BluetoothRfcommSocket
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@SuppressLint("MissingPermission", "HardwareIds")
class AndroidWirelessBluetoothBackend internal constructor(
    context: Context,
    private val adapter: BluetoothAdapter,
) : WirelessBluetoothBackend {
    private val appContext = context.applicationContext

    override val type = WirelessBluetoothBackendType.ANDROID_RFCOMM

    override fun devices(timeoutMillis: Long): List<WirelessBluetoothDevice> {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        requireAccess()
        requireEnabled()

        val bonded = try {
            adapter.bondedDevices.orEmpty()
        } catch (error: SecurityException) {
            throw permissionFailure(error)
        }
        val directlyConnected = bonded.filterTo(mutableSetOf(), ::isDeviceConnected)
        val connectedAddresses = if (directlyConnected.isNotEmpty()) {
            directlyConnected.mapNotNullTo(mutableSetOf(), ::readDeviceAddress)
        } else {
            connectedProfileDevices(timeoutMillis)
                .mapNotNullTo(mutableSetOf(), ::readDeviceAddress)
        }
        return bonded.mapNotNull { device ->
            try {
                val address = readDeviceAddress(device) ?: return@mapNotNull null
                AndroidBluetoothDeviceSnapshot(
                    address = address,
                    name = device.name?.trim().orEmpty(),
                    deviceClass = device.bluetoothClass?.deviceClass,
                    bonded = device.bondState == BluetoothDevice.BOND_BONDED,
                    connected = address in connectedAddresses,
                )
            } catch (error: SecurityException) {
                throw permissionFailure(error)
            }
        }.let(::selectPhoneCandidates)
    }

    override fun audioProfiles(timeoutMillis: Long): BluetoothAudioProfileSnapshot {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        requireAccess()
        requireEnabled()
        val profileTimeoutMillis =
            if (timeoutMillis == 0L) 0L else {
                (timeoutMillis / 2L + timeoutMillis % 2L).coerceAtLeast(1L)
            }
        val mediaAddresses = connectedProfileDevices(
            A2DP_SINK_PROFILE,
            profileTimeoutMillis,
        ).mapNotNullTo(linkedSetOf(), ::readDeviceAddress)
        val phoneAddresses = connectedProfileDevices(
            HEADSET_CLIENT_PROFILE,
            profileTimeoutMillis,
        ).mapNotNullTo(linkedSetOf(), ::readDeviceAddress)
        return BluetoothAudioProfileSnapshot(
            backend = type,
            mediaAddresses = mediaAddresses,
            phoneAddresses = phoneAddresses,
        )
    }

    override fun connect(
        bluetoothAddress: String,
        fallbackAccessoryBluetoothMac: String,
    ): WirelessBluetoothConnection {
        val stream = connectRfcomm(bluetoothAddress, IAP2_IPHONE_UUID, "iAP2")
        return WirelessBluetoothConnection(
            stream = stream,
            accessoryBluetoothMac = accessoryBluetoothMac(
                adapterAddress = runCatching { adapter.address }.getOrNull(),
                fallback = fallbackAccessoryBluetoothMac,
            ),
        )
    }

    fun connectRfcomm(
        bluetoothAddress: String,
        serviceUuid: UUID,
        serviceName: String,
    ): BluetoothRfcommDuplexStream {
        requireAccess()
        requireEnabled()
        val normalizedAddress = normalizeWirelessBluetoothAddress(bluetoothAddress)
            ?: throw WirelessBluetoothException(
                backend = type,
                kind = WirelessBluetoothFailureKind.DEVICE_NOT_PAIRED,
                message = "Invalid Bluetooth address: $bluetoothAddress",
            )
        val device = try {
            adapter.bondedDevices.orEmpty().firstOrNull {
                it.address.equals(normalizedAddress, ignoreCase = true)
            }
        } catch (error: SecurityException) {
            throw permissionFailure(error)
        } ?: throw WirelessBluetoothException(
            backend = type,
            kind = WirelessBluetoothFailureKind.DEVICE_NOT_PAIRED,
            message = "Bluetooth device $normalizedAddress is not paired",
        )

        val socket = try {
            device.createRfcommSocketToServiceRecord(serviceUuid)
        } catch (error: SecurityException) {
            throw permissionFailure(error)
        } catch (error: Throwable) {
            if (error is Error) throw error
            throw connectFailure(normalizedAddress, serviceName, error)
        }
        val ownedSocket = AndroidBluetoothSocketAdapter(socket)
        try {
            connectRfcommSocket(ownedSocket, normalizedAddress, RFCOMM_CONNECT_TIMEOUT_MILLIS)
        } catch (error: Throwable) {
            runCatching { ownedSocket.close() }
            if (error is Error) throw error
            if (error is WirelessBluetoothException) throw error
            throw connectFailure(normalizedAddress, serviceName, error)
        }

        return try {
            BluetoothRfcommDuplexStream(ownedSocket)
        } catch (error: Throwable) {
            runCatching { ownedSocket.close() }
            if (error is Error) throw error
            throw connectFailure(normalizedAddress, serviceName, error)
        }
    }

    private fun connectedProfileDevices(timeoutMillis: Long): Set<BluetoothDevice> {
        if (timeoutMillis == 0L) return emptySet()
        val deadline = deadlineAfter(timeoutMillis)
        return buildSet {
            addAll(connectedProfileDevices(BluetoothProfile.HEADSET, remainingMillis(deadline)))
            addAll(connectedProfileDevices(BluetoothProfile.A2DP, remainingMillis(deadline)))
        }
    }

    private fun connectedProfileDevices(
        profile: Int,
        timeoutMillis: Long,
    ): Set<BluetoothDevice> {
        if (timeoutMillis <= 0) return emptySet()
        val ready = CountDownLatch(1)
        val result = AtomicReference<Set<BluetoothDevice>>(emptySet())
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profileId: Int, proxy: BluetoothProfile) {
                try {
                    result.set(proxy.connectedDevices.orEmpty().toSet())
                } catch (error: SecurityException) {
                    Log.w(TAG, "Could not read connected Bluetooth profile $profileId", error)
                } catch (error: RuntimeException) {
                    Log.w(TAG, "Bluetooth profile $profileId is unavailable", error)
                } finally {
                    runCatching { adapter.closeProfileProxy(profileId, proxy) }
                    ready.countDown()
                }
            }

            override fun onServiceDisconnected(profileId: Int) {
                ready.countDown()
            }
        }
        val requested = try {
            adapter.getProfileProxy(appContext, listener, profile)
        } catch (error: SecurityException) {
            throw permissionFailure(error)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not request Bluetooth profile $profile", error)
            false
        }
        if (!requested) return emptySet()
        try {
            ready.await(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return result.get()
    }

    private fun isDeviceConnected(device: BluetoothDevice): Boolean = try {
        val method = BluetoothDevice::class.java.getMethod("isConnected")
        method.invoke(device) as? Boolean == true
    } catch (_: ReflectiveOperationException) {
        false
    } catch (_: RuntimeException) {
        false
    }

    private fun readDeviceAddress(device: BluetoothDevice): String? = try {
        device.address
            ?.trim()
            ?.uppercase(Locale.US)
            ?.takeIf(BLUETOOTH_ADDRESS::matches)
    } catch (error: SecurityException) {
        throw permissionFailure(error)
    }

    private fun requireAccess() {
        if (!hasBluetoothConnectPermission(appContext)) {
            throw permissionFailure()
        }
    }

    private fun requireEnabled() {
        val enabled = try {
            adapter.isEnabled
        } catch (error: SecurityException) {
            throw permissionFailure(error)
        }
        if (!enabled) {
            throw WirelessBluetoothException(
                backend = type,
                kind = WirelessBluetoothFailureKind.ADAPTER_DISABLED,
                message = "Bluetooth is not enabled",
            )
        }
    }

    private fun permissionFailure(cause: Throwable? = null) = WirelessBluetoothException(
        backend = type,
        kind = WirelessBluetoothFailureKind.PERMISSION_REQUIRED,
        message = "Nearby devices permission is required for wireless CarPlay",
        cause = cause,
    )

    private fun connectFailure(
        address: String,
        serviceName: String,
        cause: Throwable,
    ) = WirelessBluetoothException(
        backend = type,
        kind = WirelessBluetoothFailureKind.TRANSPORT_CONNECT,
        message = "Could not connect $serviceName RFCOMM to $address",
        cause = cause,
    )

    internal companion object {
        const val TAG = "geekplay-bluetooth"
        const val RFCOMM_CONNECT_TIMEOUT_MILLIS = 15_000L
        // AOSP keeps the head-unit roles hidden, but these profile IDs are stable.
        const val A2DP_SINK_PROFILE = 11
        const val HEADSET_CLIENT_PROFILE = 16
        val IAP2_IPHONE_UUID: UUID =
            UUID.fromString("00000000-deca-fade-deca-deafdecacafe")
    }
}

internal data class AndroidBluetoothDeviceSnapshot(
    val address: String,
    val name: String,
    val deviceClass: Int?,
    val bonded: Boolean,
    val connected: Boolean,
)

internal fun selectPhoneCandidates(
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
    fallback: String,
): String =
    adapterAddress
        ?.trim()
        ?.uppercase(Locale.US)
        ?.takeIf {
            BLUETOOTH_ADDRESS.matches(it) &&
                !it.equals(ADAPTER_ADDRESS_PLACEHOLDER, ignoreCase = true)
        }
        ?: fallback

fun hasBluetoothConnectPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
        PackageManager.PERMISSION_GRANTED

internal fun connectRfcommSocket(
    socket: BluetoothRfcommSocket,
    address: String,
    timeoutMillis: Long,
) {
    require(timeoutMillis > 0) { "timeoutMillis must be positive" }
    val failure = AtomicReference<Throwable?>()
    val complete = CountDownLatch(1)
    Thread(
        {
            try {
                socket.connect()
            } catch (error: Throwable) {
                failure.set(error)
            } finally {
                complete.countDown()
            }
        },
        "geekplay-rfcomm-connect",
    ).apply {
        isDaemon = true
        start()
    }

    val connected = try {
        complete.await(timeoutMillis, TimeUnit.MILLISECONDS)
    } catch (error: InterruptedException) {
        Thread.currentThread().interrupt()
        runCatching { socket.close() }
        throw IOException("Interrupted while connecting RFCOMM to $address", error)
    }
    if (!connected) {
        runCatching { socket.close() }
        throw IOException("Timed out after ${timeoutMillis}ms connecting RFCOMM to $address")
    }
    when (val error = failure.get()) {
        null -> Unit
        is IOException -> throw error
        is Error -> throw error
        else -> throw IOException("Could not connect RFCOMM to $address", error)
    }
}

private class AndroidBluetoothSocketAdapter(
    private val socket: android.bluetooth.BluetoothSocket,
) : BluetoothRfcommSocket {
    override val inputStream
        get() = socket.inputStream
    override val outputStream
        get() = socket.outputStream

    override fun connect() {
        socket.connect()
    }

    override fun close() {
        socket.close()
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

private const val NANOS_PER_MILLISECOND = 1_000_000L
private const val ADAPTER_ADDRESS_PLACEHOLDER = "02:00:00:00:00:00"
private val BLUETOOTH_ADDRESS = Regex("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$")
