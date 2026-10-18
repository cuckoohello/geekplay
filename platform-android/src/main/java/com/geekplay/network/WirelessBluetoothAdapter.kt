package com.geekplay.network

import android.content.Context
import com.geekplay.projection.ProjectionRuntimeBackendId
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.Closeable
import java.io.IOException
import java.util.Locale
import java.util.UUID

enum class WirelessBluetoothReadiness {
    READY,
    DISABLED,
    UNAVAILABLE,
}

enum class WirelessBluetoothBackendType {
    PLATFORM_SPP,
    ANDROID_RFCOMM,
    ;

    val runtimeId: ProjectionRuntimeBackendId
        get() = ProjectionRuntimeBackendId(
            when (this) {
                PLATFORM_SPP -> "platform-spp"
                ANDROID_RFCOMM -> "android-rfcomm"
            },
        )
}

enum class WirelessBluetoothFailureKind {
    DEVICE_NOT_PAIRED,
    DEVICE_NOT_CONNECTED,
    TRANSPORT_CONNECT,
}

enum class WirelessBluetoothPeerRequirement {
    ALL_AUDIO_PROFILES,
    ANY_AUDIO_PROFILE,
}

/**
 * Protocol-owned RFCOMM endpoint facts consumed by Android and OEM adapters.
 *
 * The platform boundary does not enumerate projection protocols. A future protocol supplies its
 * own UUID and peer requirement without changing this module.
 */
data class WirelessBluetoothEndpoint(
    val serviceUuid: UUID,
    val peerRequirement: WirelessBluetoothPeerRequirement,
    val unavailableLocalAddress: String,
) {
    init {
        require(normalizeWirelessBluetoothAddress(unavailableLocalAddress) != null) {
            "Wireless Bluetooth unavailable-local-address must be a MAC address"
        }
    }
}

data class WirelessBluetoothDevice(
    val address: String,
    val name: String,
    val connected: Boolean,
)

data class WirelessBluetoothConnection(
    val stream: BlockingDuplexByteStream,
    val accessoryBluetoothMac: String,
)

class WirelessBluetoothConnectException(
    val backend: WirelessBluetoothBackendType,
    val kind: WirelessBluetoothFailureKind,
    val mayTryNextDevice: Boolean,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

sealed interface WirelessBluetoothHandoffResult {
    data object NotRequired : WirelessBluetoothHandoffResult

    data class Completed(
        val detail: String,
    ) : WirelessBluetoothHandoffResult

    data class Skipped(
        val reason: String,
    ) : WirelessBluetoothHandoffResult
}

fun interface WirelessBluetoothAdapterFactory {
    fun create(context: Context): WirelessBluetoothAdapter
}

/**
 * Owns discovery and transport setup for one protocol-supplied Bluetooth endpoint.
 *
 * Implementations must not silently fall back to another Bluetooth stack.
 */
interface WirelessBluetoothAdapter : Closeable {
    val backend: WirelessBluetoothBackendType
    val label: String

    fun readiness(): WirelessBluetoothReadiness

    fun devices(
        timeoutMillis: Long,
        endpoint: WirelessBluetoothEndpoint,
    ): List<WirelessBluetoothDevice>

    fun connect(
        device: WirelessBluetoothDevice,
        endpoint: WirelessBluetoothEndpoint,
    ): WirelessBluetoothConnection

    fun completeHandoff(
        device: WirelessBluetoothDevice,
        isCancelled: () -> Boolean,
    ): WirelessBluetoothHandoffResult =
        WirelessBluetoothHandoffResult.NotRequired

    override fun close() = Unit
}

fun normalizeWirelessBluetoothAddress(value: String): String? {
    val compact = value.trim()
        .replace(":", "")
        .replace("-", "")
        .uppercase(Locale.US)
    if (!compact.matches(PLAIN_BLUETOOTH_ADDRESS)) return null
    return compact.chunked(2).joinToString(":")
}

private val PLAIN_BLUETOOTH_ADDRESS = Regex("^[0-9A-F]{12}$")
