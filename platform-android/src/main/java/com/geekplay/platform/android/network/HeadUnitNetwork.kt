package com.geekplay.platform.android.network

import android.content.Context
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit

enum class HeadUnitNetworkMode {
    WIFI_DIRECT,
    LOCAL_ONLY_HOTSPOT,
    MANUAL_HOTSPOT,
    SYSTEM_HOTSPOT,
}

enum class HeadUnitWifiBand {
    AUTO,
    GHZ_2_4,
    GHZ_5,
}

enum class HeadUnitWifiSecurity {
    OPEN,
    WPA2,
    WPA3_TRANSITION,
    WPA3,
}

enum class HeadUnitNetworkBackend(val label: String) {
    WIFI_DIRECT("Wi-Fi P2P"),
    LOCAL_ONLY_HOTSPOT("LocalOnlyHotspot"),
    MANUAL_HOTSPOT("Manual hotspot"),
    OEM_PRIVATE_SOFT_AP("OEM private SoftAP"),
}

data class HeadUnitWifiCredentials(
    val ssid: String,
    val passphrase: String,
    val security: HeadUnitWifiSecurity,
) {
    init {
        require(ssid.isNotBlank()) { "ssid must not be blank" }
        require('\u0000' !in ssid) { "ssid must not contain U+0000" }
        require('\u0000' !in passphrase) { "passphrase must not contain U+0000" }
        require(passphrase.isEmpty() || passphrase.length in 8..63) {
            "passphrase must be empty or between 8 and 63 characters"
        }
        require(security == HeadUnitWifiSecurity.OPEN || passphrase.isNotEmpty()) {
            "passphrase is required for secured Wi-Fi"
        }
        require(security != HeadUnitWifiSecurity.OPEN || passphrase.isEmpty()) {
            "passphrase must be empty for open Wi-Fi"
        }
    }

    override fun toString(): String =
        "HeadUnitWifiCredentials(ssid='$ssid', passphrase=<redacted>, security=$security)"
}

data class HeadUnitNetworkRequest(
    val mode: HeadUnitNetworkMode,
    val credentials: HeadUnitWifiCredentials? = null,
    val band: HeadUnitWifiBand = HeadUnitWifiBand.AUTO,
    val channel: Int = 0,
) {
    init {
        require(channel in 0..196) { "channel must be 0 or in 1..196" }
        require(
            channel == 0 ||
                band == HeadUnitWifiBand.AUTO ||
                band == HeadUnitWifiBand.GHZ_2_4 && channel in 1..14 ||
                band == HeadUnitWifiBand.GHZ_5 && channel in 32..177,
        ) {
            "channel is not valid for the selected band"
        }
        require(mode != HeadUnitNetworkMode.MANUAL_HOTSPOT || credentials != null) {
            "credentials are required for a manual hotspot"
        }
        require(mode !in setOf(HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT, HeadUnitNetworkMode.SYSTEM_HOTSPOT) || credentials == null) {
            "This hotspot's credentials are system-owned"
        }
    }
}

data class HeadUnitNetworkEndpoint(
    val credentials: HeadUnitWifiCredentials,
    val channel: Int,
    val frequencyMHz: Int?,
    val bssid: String?,
    val interfaceName: String?,
    val hostAddress: InetAddress?,
    val bandLabel: String,
    val backend: HeadUnitNetworkBackend,
    val peerDeviceName: String? = null,
) {
    init {
        require(channel in 0..255) { "channel must be 0 or in 1..255" }
    }

    override fun toString(): String =
        "HeadUnitNetworkEndpoint(backend=${backend.label}, " +
            "credentials=$credentials, channel=$channel, frequencyMHz=$frequencyMHz, " +
            "bssid=$bssid, interfaceName=$interfaceName, hostAddress=$hostAddress, " +
            "bandLabel='$bandLabel', peerDeviceName='$peerDeviceName')"
}

enum class HeadUnitNetworkReadiness {
    READY,
    WIFI_DISABLED,
    LOCATION_DISABLED,
    MANUAL_HOTSPOT_NOT_READY,
}

enum class HeadUnitNetworkFailureReason {
    WIFI_DISABLED,
    LOCATION_DISABLED,
    MANUAL_HOTSPOT_NOT_READY,
    HOTSPOT_UNAVAILABLE,
    PERMISSION,
    CONFIGURATION,
    UNSUPPORTED,
    TIMED_OUT,
    RELEASE_FAILED,
}

class HeadUnitNetworkException(
    val reason: HeadUnitNetworkFailureReason,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

enum class HeadUnitNetworkResource {
    NETWORK_BACKEND,
    NETWORK_PERFORMANCE,
    WIFI_STATION,
    OEM_PRIVATE_SOFT_AP,
}

data class HeadUnitNetworkRestoreFailure(
    val resource: HeadUnitNetworkResource,
    val detail: String,
)

data class HeadUnitNetworkRestoreOutcome(
    val releasedResources: Set<HeadUnitNetworkResource> = emptySet(),
    val failures: List<HeadUnitNetworkRestoreFailure> = emptyList(),
) {
    val completed: Boolean
        get() = failures.isEmpty()
}

/**
 * Owns one live head-unit network and every radio mutation made while acquiring it.
 *
 * [close] is idempotent. It first releases the network backend, then restores only radio states
 * changed by this lease.
 */
interface HeadUnitNetworkLease {
    val endpoint: HeadUnitNetworkEndpoint

    /** Blocking, public-API revalidation. Unknown backends must not reuse a cached endpoint. */
    fun isValidForReuse(deadline: HeadUnitNetworkDeadline): Boolean = false

    /** Returns whether a client has joined this owned network. Unsupported backends return false. */
    fun hasConnectedPeer(deadline: HeadUnitNetworkDeadline): Boolean = false

    fun close(): HeadUnitNetworkRestoreOutcome
}

/**
 * Platform seam for acquiring one projection network.
 *
 * Acquisition is blocking and must run off the main thread. The returned lease is the sole owner
 * of the endpoint and its radio restoration journal.
 */
interface HeadUnitNetworkAdapter {
    val label: String

    fun readiness(mode: HeadUnitNetworkMode): HeadUnitNetworkReadiness

    fun acquire(
        request: HeadUnitNetworkRequest,
        deadline: HeadUnitNetworkDeadline,
    ): HeadUnitNetworkLease
}

fun interface HeadUnitNetworkAdapterFactory {
    fun create(context: Context): HeadUnitNetworkAdapter
}

class HeadUnitNetworkDeadline private constructor(
    private val deadlineNanos: Long,
) {
    fun remainingMillis(): Long {
        val remaining = deadlineNanos - System.nanoTime()
        if (remaining <= 0) return 0
        return TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1)
    }

    companion object {
        fun afterMillis(timeoutMillis: Long): HeadUnitNetworkDeadline {
            require(timeoutMillis > 0) { "timeoutMillis must be positive" }
            val now = System.nanoTime()
            val delta = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            val deadline = if (Long.MAX_VALUE - now < delta) Long.MAX_VALUE else now + delta
            return HeadUnitNetworkDeadline(deadline)
        }
    }
}
