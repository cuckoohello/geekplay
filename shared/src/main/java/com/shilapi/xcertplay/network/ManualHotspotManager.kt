package com.shilapi.xcertplay.network

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Looper
import android.util.Log
import com.shilapi.xcertplay.orchestration.ManualHotspotBand
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.transport.Iap2WirelessSecurity
import java.io.IOException
import java.net.Inet6Address
import java.util.concurrent.TimeUnit

/**
 * Attaches to a user-owned hotspot that is already running on this device.
 *
 * The hotspot remains owned by the system. This manager uses caller-supplied credentials and only
 * public network/interface observations; it never reads or changes hidden SoftAP configuration.
 */
class ManualHotspotManager(
    context: Context,
    ssid: String,
    passphrase: String,
    band: ManualHotspotBand,
    channel: Int,
    security: ManualHotspotSecurity,
    private val onDiagnostic: (String) -> Unit = {},
) : WirelessHotspotManager {
    private val appContext = context.applicationContext
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        ?: throw WirelessNetworkException(WirelessNetworkBlocker.UNSUPPORTED, "WifiManager is unavailable")
    private val expectedSsid = ssid
    private val passphrase = passphrase
    private val expectedBand = band
    private val expectedChannel = channel
    private val expectedSecurity = security.toIap2Security()

    @Volatile
    private var closed = false

    init {
        requireConfiguration(expectedSsid.isNotBlank()) { "ssid must not be blank" }
        requireConfiguration('\u0000' !in expectedSsid) { "ssid must not contain U+0000" }
        requireConfiguration('\u0000' !in passphrase) { "passphrase must not contain U+0000" }
        requireConfiguration(passphrase.isEmpty() || passphrase.length in 8..63) {
            "passphrase must be empty or between 8 and 63 characters"
        }
        requireConfiguration(channel in 0..196) { "channel must be 0 or in 1..196" }
        requireConfiguration(expectedSecurity == Iap2WirelessSecurity.NONE || passphrase.isNotEmpty()) {
            "passphrase is required for secured manual hotspots"
        }
        requireConfiguration(expectedSecurity != Iap2WirelessSecurity.NONE || passphrase.isEmpty()) {
            "passphrase must be empty for open manual hotspots"
        }
    }

    override fun start(timeoutMillis: Long): WirelessHotspotInfo {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "ManualHotspotManager.start must not run on the main thread"
        }
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }

        val deadlineNanos = deadlineAfter(timeoutMillis)
        var lastReason = "local hotspot interface was not found"
        while (true) {
            check(!closed) { "ManualHotspotManager is closed" }
            val localInterface = runCatching { LocalHotspotInterfaces.find(appContext) }
                .onFailure { lastReason = "interface observation unavailable: ${it.javaClass.simpleName}" }
                .getOrNull()
            if (localInterface != null) {
                val connectionFrequency = frequencyFromConnectionInfo()
                val scanFrequency = frequencyFromScanResult(localInterface)
                val observedChannel = observedManualHotspotChannel(
                    apChannel = 0,
                    connectionFrequencyMHz = connectionFrequency,
                    scanFrequencyMHz = scanFrequency,
                    apFrequencyMHz = null,
                )
                val channel = observedChannel.takeIf { it > 0 } ?: expectedChannel
                val frequencyMHz = when {
                    connectionFrequency != null -> connectionFrequency
                    scanFrequency != null -> scanFrequency
                    channel > 0 -> configuredFrequency(channel)
                    else -> null
                }
                validateObservedFrequency(frequencyMHz)
                val security = expectedSecurity
                onDiagnostic("Manual hotspot userConfigured=true " +
                    "security=$security channelKnown=${channel > 0} " +
                    "hardwareAddressKnown=${localInterface.hardwareAddress != null} iface=${localInterface.name} " +
                    "family=${if (localInterface.hostAddress is Inet6Address) "IPv6" else "IPv4"}")
                if (security != Iap2WirelessSecurity.NONE && passphrase.isEmpty()) {
                    throw WirelessNetworkException(WirelessNetworkBlocker.CONFIGURATION, "Manual hotspot is secured but no passphrase was provided")
                }

                if (channel == 0) {
                    Log.w(
                        TAG,
                        "Could not determine the active hotspot channel; reporting iAP2 channel 0",
                    )
                }
                return WirelessHotspotInfo(
                    ssid = expectedSsid,
                    passphrase = passphrase,
                    security = security,
                    channel = channel,
                    frequencyMHz = frequencyMHz,
                    bssid = localInterface.hardwareAddress,
                    interfaceName = localInterface.name,
                    hostAddress = localInterface.hostAddress,
                    bandLabel = when (expectedBand) {
                        ManualHotspotBand.GHZ_2_4 -> "2.4 GHz"
                        ManualHotspotBand.GHZ_5 -> "5 GHz"
                        ManualHotspotBand.AUTO ->
                            frequencyMHz?.let(::bandLabel) ?: "Auto"
                    },
                    backend = WirelessHotspotBackend.MANUAL_HOTSPOT,
                )
            }

            val remainingNanos = remainingNanos(deadlineNanos)
            if (remainingNanos <= 0) {
                throw WirelessNetworkException(
                    WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE,
                    "Timed out after ${timeoutMillis}ms waiting for the manual hotspot: " +
                        lastReason,
                )
            }
            sleep(minOf(remainingNanos, INTERFACE_POLL_NANOS))
        }
    }

    override fun close() {
        closed = true
    }

    private fun validateObservedFrequency(frequency: Int?) {
        frequency ?: return
        when (expectedBand) {
            ManualHotspotBand.GHZ_2_4 -> if (frequency !in 2_400..2_500) {
                throw WirelessNetworkException(WirelessNetworkBlocker.CONFIGURATION, "Manual hotspot is not running on 2.4 GHz")
            }
            ManualHotspotBand.GHZ_5 -> if (frequency !in 5_150..5_895) {
                throw WirelessNetworkException(WirelessNetworkBlocker.CONFIGURATION, "Manual hotspot is not running on 5 GHz")
            }
            ManualHotspotBand.AUTO -> Unit
        }
    }

    private fun configuredFrequency(channel: Int): Int? {
        val band = when (expectedBand) {
            ManualHotspotBand.GHZ_2_4 -> 1
            ManualHotspotBand.GHZ_5 -> 2
            ManualHotspotBand.AUTO -> null
        }
        return wifiChannelToFrequencyMhz(channel, band)
    }

    private fun frequencyFromConnectionInfo(): Int? {
        val connectionInfo = try {
            wifiManager.connectionInfo
        } catch (_: SecurityException) {
            null
        } ?: return null
        if (unquote(connectionInfo.ssid) != expectedSsid) return null
        return connectionInfo.frequency.takeIf { it > 0 }
    }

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

    private inline fun requireConfiguration(valid: Boolean, message: () -> String) {
        if (!valid) throw WirelessNetworkException(WirelessNetworkBlocker.CONFIGURATION, message())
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

    private companion object {
        const val TAG = "xcertplay-usb"
        const val NANOS_PER_MILLISECOND = 1_000_000L
        val INTERFACE_POLL_NANOS: Long = TimeUnit.MILLISECONDS.toNanos(250)
    }
}

private fun ManualHotspotSecurity.toIap2Security(): Iap2WirelessSecurity = when (this) {
    ManualHotspotSecurity.OPEN -> Iap2WirelessSecurity.NONE
    ManualHotspotSecurity.WPA2 -> Iap2WirelessSecurity.WPA_WPA2
    ManualHotspotSecurity.WPA3_TRANSITION -> Iap2WirelessSecurity.WPA3_TRANSITION
    ManualHotspotSecurity.WPA3 -> Iap2WirelessSecurity.WPA3_ONLY
}
