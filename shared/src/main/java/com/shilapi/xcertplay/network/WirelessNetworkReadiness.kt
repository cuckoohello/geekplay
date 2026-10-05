package com.shilapi.xcertplay.network

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections

enum class WirelessNetworkBlocker {
    WIFI_DISABLED, HOTSPOT_UNAVAILABLE, PERMISSION, CONFIGURATION, UNSUPPORTED,
}

class WirelessNetworkException(
    val blocker: WirelessNetworkBlocker,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/** Permissions for network setup, independent of optional location reporting. */
object WirelessNetworkPermissions {
    @SuppressLint("InlinedApi")
    fun required(mode: WirelessHotspotMode, sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
        when {
            mode != WirelessHotspotMode.WIFI_P2P -> emptyList()
            sdkInt >= 33 -> listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
            sdkInt >= 23 -> listOf(Manifest.permission.ACCESS_FINE_LOCATION)
            else -> emptyList()
        }

    fun missing(context: Context, mode: WirelessHotspotMode): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return emptyList()
        return required(mode).filter {
            context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
    }
}

/** A read-only hint to attempt a connection; never a claim that credentials or CarPlay work. */
data class WirelessNetworkObservation(val ready: Boolean?, val evidence: String)

object WirelessNetworkReadiness {
    fun observe(context: Context, mode: WirelessHotspotMode): WirelessNetworkObservation =
        try {
            if (mode == WirelessHotspotMode.WIFI_P2P) {
                val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val state = wifi?.wifiState
                WirelessNetworkObservation(
                    when (state) {
                        WifiManager.WIFI_STATE_ENABLED -> true
                        WifiManager.WIFI_STATE_DISABLED, WifiManager.WIFI_STATE_DISABLING -> false
                        else -> null
                    },
                    "wifi:$state",
                )
            } else {
                val candidate = LocalHotspotInterfaces.find(context)
                WirelessNetworkObservation(
                    if (candidate == null) null else true,
                    candidate?.let { "hotspot:${it.name}:${it.hostAddress.hostAddress}" } ?: "hotspot:unknown",
                )
            }
        } catch (_: Exception) {
            WirelessNetworkObservation(null, "unobservable")
        }
}

internal data class LocalHotspotInterface(
    val name: String,
    val hostAddress: InetAddress,
    val hardwareAddress: String?,
    val score: Int,
)

/** Shared by actual fixed-hotspot attachment and waiting observation. Does not scan or write Wi-Fi. */
internal object LocalHotspotInterfaces {
    fun find(context: Context): LocalHotspotInterface? {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val primary = if (Build.VERSION.SDK_INT >= 23) {
            manager?.activeNetwork?.let { manager.getLinkProperties(it)?.interfaceName }
        } else null
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
        return Collections.list(interfaces).asSequence()
            .filter { network ->
                network.name != primary && !network.isLoopback && network.isUp &&
                    EXCLUDED.none { network.name.startsWith(it) }
            }
            .mapNotNull { network ->
                wirelessHostAddress(Collections.list(network.inetAddresses), network.index)?.let { address ->
                    LocalHotspotInterface(
                        network.name,
                        address,
                        runCatching {
                            network.hardwareAddress?.joinToString(":") { "%02x".format(it.toInt() and 0xff) }
                        }.getOrNull()?.takeUnless {
                            it == "02:00:00:00:00:00" || it == "00:00:00:00:00:00"
                        } ?: HotspotInterfaceBssid.read(network.name),
                        score(network.name, address),
                    )
                }
            }.maxByOrNull { it.score }
    }

    private fun score(name: String, address: InetAddress): Int {
        var score = when {
            name.startsWith("ap") || name.contains("softap", true) -> 100
            name.startsWith("p2p") -> 80
            name.startsWith("wlan") -> 70
            else -> 0
        }
        if (address is Inet4Address) {
            val bytes = address.address
            score += when {
                bytes[0] == 192.toByte() && bytes[1] == 168.toByte() -> 30
                address.isSiteLocalAddress -> 20
                else -> 0
            }
        }
        if (address is Inet6Address && address.isLinkLocalAddress) score += 15
        return score
    }

    private val EXCLUDED = listOf("lo", "dummy", "rmnet", "r_rmnet", "tun", "ppp", "sit", "ip6", "bond")
}
