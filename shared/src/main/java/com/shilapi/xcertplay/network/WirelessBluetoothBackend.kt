package com.shilapi.xcertplay.network

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import com.shilapi.xcertplay.transport.GocRfcommService
import com.shilapi.xcertplay.transport.GocSppTransport
import java.io.Closeable
import java.io.IOException
import java.util.Locale

enum class WirelessBluetoothBackendType(val label: String) {
    GOC("GOC"),
    ANDROID_RFCOMM("Android RFCOMM"),
    UNAVAILABLE("Unavailable"),
}

enum class WirelessBluetoothFailureKind {
    BACKEND_UNAVAILABLE,
    PERMISSION_REQUIRED,
    ADAPTER_DISABLED,
    DEVICE_NOT_PAIRED,
    TRANSPORT_CONNECT,
    IAP2_READY,
}

data class WirelessBluetoothDevice(
    val address: String,
    val name: String,
    val connected: Boolean = true,
)

class WirelessBluetoothException(
    val backend: WirelessBluetoothBackendType,
    val kind: WirelessBluetoothFailureKind,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

data class WirelessBluetoothConnection(
    val stream: BlockingDuplexByteStream,
    val accessoryBluetoothMac: String,
)

interface WirelessBluetoothBackend : Closeable {
    val type: WirelessBluetoothBackendType

    fun devices(timeoutMillis: Long = 3_000L): List<WirelessBluetoothDevice>

    fun audioProfiles(timeoutMillis: Long = 3_000L): BluetoothAudioProfileSnapshot

    @Throws(WirelessBluetoothException::class)
    fun connect(
        bluetoothAddress: String,
        fallbackAccessoryBluetoothMac: String,
    ): WirelessBluetoothConnection

    override fun close() = Unit
}

object WirelessBluetoothBackendResolver {
    fun resolve(context: Context): WirelessBluetoothBackend {
        val appContext = context.applicationContext
        val isGkui = HeadUnitCapabilityResolver.read(appContext).gocBluetooth
        if (isGkui) return GocWirelessBluetoothBackend(appContext)
        val adapter = standardBluetoothAdapter(appContext)
        return when (select(isGkui = false, standardAdapterAvailable = adapter != null)) {
            WirelessBluetoothBackendType.ANDROID_RFCOMM ->
                AndroidWirelessBluetoothBackend(appContext, requireNotNull(adapter))
            WirelessBluetoothBackendType.UNAVAILABLE -> UnavailableWirelessBluetoothBackend
            WirelessBluetoothBackendType.GOC -> error("Non-GKUI selection returned GOC")
        }
    }

    fun type(context: Context): WirelessBluetoothBackendType {
        val appContext = context.applicationContext
        if (HeadUnitCapabilityResolver.read(appContext).gocBluetooth) {
            return WirelessBluetoothBackendType.GOC
        }
        return select(isGkui = false, standardAdapterAvailable = standardBluetoothAdapter(appContext) != null)
    }

    fun isAvailable(context: Context): Boolean =
        type(context) != WirelessBluetoothBackendType.UNAVAILABLE

    internal fun select(
        isGkui: Boolean,
        standardAdapterAvailable: Boolean,
    ): WirelessBluetoothBackendType = when {
        isGkui -> WirelessBluetoothBackendType.GOC
        standardAdapterAvailable -> WirelessBluetoothBackendType.ANDROID_RFCOMM
        else -> WirelessBluetoothBackendType.UNAVAILABLE
    }

    @Suppress("DEPRECATION")
    private fun standardBluetoothAdapter(context: Context): BluetoothAdapter? =
        runCatching {
            (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        }.getOrNull() ?: runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull()
}

private class GocWirelessBluetoothBackend(
    context: Context,
) : WirelessBluetoothBackend {
    private val lookup = EcarxConnectedIphoneLookup(context)

    override val type = WirelessBluetoothBackendType.GOC

    override fun devices(timeoutMillis: Long): List<WirelessBluetoothDevice> =
        lookup.connectedDevices(timeoutMillis)

    override fun audioProfiles(timeoutMillis: Long): BluetoothAudioProfileSnapshot =
        lookup.connectedAudioProfiles(timeoutMillis)

    override fun connect(
        bluetoothAddress: String,
        fallbackAccessoryBluetoothMac: String,
    ): WirelessBluetoothConnection {
        val normalizedAddress = normalizeWirelessBluetoothAddress(bluetoothAddress)
            ?: throw WirelessBluetoothException(
                backend = type,
                kind = WirelessBluetoothFailureKind.DEVICE_NOT_PAIRED,
                message = "Invalid Bluetooth address: $bluetoothAddress",
            )
        val stream = try {
            GocSppTransport.connect(normalizedAddress, GocRfcommService.IAP2)
        } catch (error: Throwable) {
            if (error is Error) throw error
            throw WirelessBluetoothException(
                backend = type,
                kind = WirelessBluetoothFailureKind.TRANSPORT_CONNECT,
                message = "GOC SPP connection failed for $normalizedAddress",
                cause = error,
            )
        }
        return WirelessBluetoothConnection(
            stream = stream,
            // Existing GKUI firmware expects the selected phone address in this field.
            accessoryBluetoothMac = normalizedAddress,
        )
    }

    override fun close() {
        lookup.close()
    }
}

private object UnavailableWirelessBluetoothBackend : WirelessBluetoothBackend {
    override val type = WirelessBluetoothBackendType.UNAVAILABLE

    override fun devices(timeoutMillis: Long): List<WirelessBluetoothDevice> = emptyList()

    override fun audioProfiles(timeoutMillis: Long): BluetoothAudioProfileSnapshot =
        BluetoothAudioProfileSnapshot(type)

    override fun connect(
        bluetoothAddress: String,
        fallbackAccessoryBluetoothMac: String,
    ): WirelessBluetoothConnection = throw WirelessBluetoothException(
        backend = type,
        kind = WirelessBluetoothFailureKind.BACKEND_UNAVAILABLE,
        message = "No supported Bluetooth backend is available",
    )
}

internal fun normalizeWirelessBluetoothAddress(value: String): String? {
    val compact = value.trim()
        .replace(":", "")
        .replace("-", "")
        .uppercase(Locale.US)
    if (!compact.matches(PLAIN_BLUETOOTH_ADDRESS)) return null
    return compact.chunked(2).joinToString(":")
}

private val PLAIN_BLUETOOTH_ADDRESS = Regex("^[0-9A-F]{12}$")
