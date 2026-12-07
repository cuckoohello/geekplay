package com.geekplay.platform.android.network

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Looper
import android.util.Log
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.net.UnknownHostException
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * Attaches to a hotspot that is already running on this device.
 *
 * The hotspot remains owned by the system. This manager only uses public APIs to locate its
 * interface and observe connection data. The caller-supplied credentials remain authoritative;
 * unavailable channel information is reported as zero ("auto").
 */
internal class ManualHotspotManager(
    context: Context,
    ssid: String,
    passphrase: String,
    band: HeadUnitWifiBand,
    channel: Int,
    security: HeadUnitWifiSecurity,
) : WirelessHotspotManager {
    private val appContext = context.applicationContext
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        ?: throw IllegalStateException("WifiManager is unavailable")
    private val expectedSsid = ssid
    private val passphrase = passphrase
    private val expectedBand = band
    private val expectedChannel = channel
    private val expectedSecurity = security

    @Volatile
    private var closed = false

    init {
        require(expectedSsid.isNotBlank()) { "ssid must not be blank" }
        require('\u0000' !in expectedSsid) { "ssid must not contain U+0000" }
        require('\u0000' !in passphrase) { "passphrase must not contain U+0000" }
        require(passphrase.isEmpty() || passphrase.length in 8..63) {
            "passphrase must be empty or between 8 and 63 characters"
        }
        require(channel in 0..196) { "channel must be 0 or in 1..196" }
        require(expectedSecurity == HeadUnitWifiSecurity.OPEN || passphrase.isNotEmpty()) {
            "passphrase is required for secured manual hotspots"
        }
        require(expectedSecurity != HeadUnitWifiSecurity.OPEN || passphrase.isEmpty()) {
            "passphrase must be empty for open manual hotspots"
        }
    }

    override fun start(timeoutMillis: Long): WirelessHotspotInfo {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "ManualHotspotManager.start must not run on the main thread"
        }
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }

        val deadlineNanos = deadlineAfter(timeoutMillis)
        while (true) {
            check(!closed) { "ManualHotspotManager is closed" }
            val localInterface = findLocalHotspotInterface(appContext)
            if (localInterface != null) {
                val connectionFrequency = frequencyFromConnectionInfo()
                val scanFrequency = frequencyFromScanResult(localInterface)
                val channel = observedManualHotspotChannel(
                    apChannel = 0,
                    connectionFrequencyMHz = connectionFrequency,
                    scanFrequencyMHz = scanFrequency,
                    apFrequencyMHz = null,
                )
                val frequencyMHz = when {
                    connectionFrequency != null -> connectionFrequency
                    scanFrequency != null -> scanFrequency
                    else -> null
                }

                if (channel == 0) {
                    Log.w(
                        TAG,
                        "Could not read the active hotspot channel from Android public APIs; " +
                            "reporting channel 0 (auto)",
                    )
                }
                return WirelessHotspotInfo(
                    ssid = expectedSsid,
                    passphrase = passphrase,
                    security = expectedSecurity,
                    channel = channel,
                    frequencyMHz = frequencyMHz,
                    bssid = localInterface.hardwareAddress,
                    interfaceName = localInterface.name,
                    hostAddress = localInterface.hostAddress,
                    bandLabel = when (expectedBand) {
                        HeadUnitWifiBand.GHZ_2_4 -> "2.4 GHz"
                        HeadUnitWifiBand.GHZ_5 -> "5 GHz"
                        HeadUnitWifiBand.AUTO ->
                            frequencyMHz?.let(::bandLabel) ?: "Auto"
                    },
                    backend = HeadUnitNetworkBackend.MANUAL_HOTSPOT,
                )
            }

            val remainingNanos = remainingNanos(deadlineNanos)
            if (remainingNanos <= 0) {
                throw HeadUnitNetworkException(
                    HeadUnitNetworkFailureReason.MANUAL_HOTSPOT_NOT_READY,
                    "No usable manual hotspot interface was found",
                )
            }
            sleep(minOf(remainingNanos, INTERFACE_POLL_NANOS))
        }
    }

    override fun close() {
        closed = true
    }

    fun matchesLiveHotspot(endpoint: HeadUnitNetworkEndpoint): Boolean {
        if (closed) return false
        val live = findLocalHotspotInterface(appContext) ?: return false
        return live.name == endpoint.interfaceName && live.hostAddress == endpoint.hostAddress &&
            live.hardwareAddress.equals(endpoint.bssid, ignoreCase = true)
    }

    @Suppress("DEPRECATION")
    private fun frequencyFromConnectionInfo(): Int? {
        val connectionInfo = try {
            wifiManager.connectionInfo
        } catch (_: SecurityException) {
            null
        } ?: return null
        if (unquote(connectionInfo.ssid) != expectedSsid) return null
        return connectionInfo.frequency.takeIf { it > 0 }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun frequencyFromScanResult(localInterface: LocalHotspotInterface): Int? {
        val localBssid = localInterface.hardwareAddress ?: return null
        val scanResults = try {
            wifiManager.scanResults
        } catch (_: SecurityException) {
            return null
        }
        return scanResults.firstOrNull { result ->
            result.SSID == expectedSsid &&
                result.BSSID.equals(localBssid, ignoreCase = true) &&
                result.frequency > 0
        }?.frequency
    }

    private fun bandLabel(frequencyMHz: Int): String = when (frequencyMHz) {
        in 2400..2500 -> "2.4 GHz"
        in 5150..5895 -> "5 GHz"
        in 5925..7125 -> "6 GHz"
        else -> "Unknown band"
    }

    private fun unquote(value: String?): String? {
        if (value == null) return null
        return if (value.length >= 2 && value.first() == '"' && value.last() == '"') {
            value.substring(1, value.length - 1)
        } else {
            value
        }
    }

    private fun sleep(nanos: Long) {
        try {
            TimeUnit.NANOSECONDS.sleep(nanos)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Interrupted while waiting for the manual hotspot", interrupted)
        }
    }

    private fun deadlineAfter(timeoutMillis: Long): Long {
        val now = System.nanoTime()
        val delta = timeoutMillis * NANOS_PER_MILLISECOND
        return if (Long.MAX_VALUE - now < delta) Long.MAX_VALUE else now + delta
    }

    private fun remainingNanos(deadlineNanos: Long): Long =
        (deadlineNanos - System.nanoTime()).coerceAtLeast(0L)

    private class LocalHotspotInterface(
        val name: String,
        val hostAddress: InetAddress,
        val hardwareAddress: String?,
        val score: Int,
    )

    companion object {
        fun hasUsableInterface(context: Context): Boolean = findLocalHotspotInterface(context) != null

        private fun findLocalHotspotInterface(context: Context): LocalHotspotInterface? {
            val interfaces = try {
                NetworkInterface.getNetworkInterfaces()
            } catch (_: SocketException) {
                null
            } ?: return null
            val clientInterfaces = clientInterfaceNames(context)
            return Collections.list(interfaces)
                .asSequence()
                .filter { isUsableInterface(it, clientInterfaces) }
                .mapNotNull { networkInterface ->
                    networkInterface.hotspotAddress()?.let { address ->
                        LocalHotspotInterface(
                            name = networkInterface.name,
                            hostAddress = address,
                            hardwareAddress = networkInterface.hardwareAddress?.toMacAddressString(),
                            score = interfaceScore(networkInterface.name, address),
                        )
                    }
                }
                .maxByOrNull(LocalHotspotInterface::score)
        }

        @Suppress("DEPRECATION")
        private fun clientInterfaceNames(context: Context): Set<String> {
            val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return emptySet()
            val active = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) connectivity.activeNetwork else null
            return connectivity.allNetworks.mapNotNull { network ->
                if (network == active || connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
                    connectivity.getLinkProperties(network)?.interfaceName
                } else null
            }.toSet()
        }

        private fun isUsableInterface(
            networkInterface: NetworkInterface,
            clientInterfaces: Set<String>,
        ): Boolean = try {
            networkInterface.name !in clientInterfaces &&
                !networkInterface.isLoopback &&
                networkInterface.isUp &&
                EXCLUDED_INTERFACE_PREFIXES.none { networkInterface.name.startsWith(it) }
        } catch (_: SocketException) {
            false
        }

        private fun interfaceScore(name: String, address: InetAddress): Int {
            var score = when {
                name.startsWith("ap") || name.contains("softap", ignoreCase = true) -> 100
                name.startsWith("p2p") -> 80
                name.startsWith("wlan") -> 70
                else -> 0
            }
            if (address is Inet4Address) {
                val bytes = address.address
                when {
                    bytes[0] == 192.toByte() && bytes[1] == 168.toByte() -> score += 30
                    address.isSiteLocalAddress -> score += 20
                }
            }
            if (address is Inet6Address && address.isLinkLocalAddress) score += 15
            return score
        }

        private fun NetworkInterface.hotspotAddress(): InetAddress? {
            var ipv6: Inet6Address? = null
            for (address in Collections.list(inetAddresses)) {
                if (address is Inet4Address && !address.isLoopbackAddress &&
                    !address.isLinkLocalAddress
                ) {
                    return address
                }
                if (address is Inet6Address && address.isLinkLocalAddress) {
                    if (ipv6 == null) {
                        ipv6 = if (address.scopeId == index) {
                            address
                        } else {
                            try {
                                Inet6Address.getByAddress(null, address.address, this)
                            } catch (_: UnknownHostException) {
                                null
                            }
                        }
                    }
                }
            }
            return ipv6
        }

        private fun ByteArray.toMacAddressString(): String =
            joinToString(":") { byte -> "%02x".format(byte.toInt() and 0xff) }

        const val TAG = "geekplay-usb"
        const val NANOS_PER_MILLISECOND = 1_000_000L
        val INTERFACE_POLL_NANOS: Long = TimeUnit.MILLISECONDS.toNanos(250)
        val EXCLUDED_INTERFACE_PREFIXES = listOf(
            "lo",
            "dummy",
            "rmnet",
            "r_rmnet",
            "tun",
            "ppp",
            "sit",
            "ip6",
            "bond",
        )
    }
}

/** A local AP interface is positive evidence only; an unknown name does not prove it is off. */
fun hasObservableOriginalHotspot(): Boolean = try {
    val interfaces = NetworkInterface.getNetworkInterfaces()
    interfaces != null && Collections.list(interfaces).any { network ->
        val name = network.name.orEmpty()
        (name.startsWith("ap") || name.contains("softap", ignoreCase = true)) &&
            network.isUp && Collections.list(network.inetAddresses).any { address ->
                address is Inet4Address && address.isSiteLocalAddress
            }
    }
} catch (_: SocketException) {
    false
}
