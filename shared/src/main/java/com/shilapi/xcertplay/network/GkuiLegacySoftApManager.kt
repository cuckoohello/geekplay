package com.shilapi.xcertplay.network

import android.content.Context
import android.net.wifi.WifiManager
import com.shilapi.xcertplay.orchestration.ManualHotspotBand
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver
import java.io.IOException

/** Owns the hidden SoftAP workflow that is supported only by the GKUI framework. */
class GkuiLegacySoftApManager(
    context: Context,
    private val fallbackSsid: String?,
    private val fallbackPassphrase: String?,
    private val fallbackBand: ManualHotspotBand,
    private val fallbackChannel: Int,
    private val fallbackSecurity: ManualHotspotSecurity,
    private val onDiagnostic: (String) -> Unit = {},
) : WirelessHotspotManager {
    private val appContext = context.applicationContext
    private var delegate: ManualHotspotManager? = null
    private var closed = false

    @Synchronized
    override fun start(timeoutMillis: Long): WirelessHotspotInfo {
        check(!closed) { "GKUI SoftAP manager is closed" }
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        if (!HeadUnitCapabilityResolver.read(appContext).legacySoftAp) {
            throw WirelessNetworkException(WirelessNetworkBlocker.UNSUPPORTED, "GKUI legacy SoftAP is unavailable")
        }
        disableStationMode(timeoutMillis)

        val lookup = WifiApConfigurationLookup(appContext)
        if (!lookup.isEnabled()) {
            onDiagnostic("GKUI SoftAP is disabled; requesting setWifiApEnabled=true")
            if (!lookup.ensureEnabled(timeoutMillis)) {
                throw WirelessNetworkException(WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE, "GKUI SoftAP could not be enabled")
            }
        }
        val detected = lookup.read()
        val ssid = detected?.ssid ?: fallbackSsid?.takeIf { it.isNotBlank() }
            ?: throw WirelessNetworkException(WirelessNetworkBlocker.CONFIGURATION, "GKUI SoftAP configuration could not be read")
        val manager = ManualHotspotManager(
            context = appContext,
            ssid = ssid,
            passphrase = detected?.passphrase ?: fallbackPassphrase.orEmpty(),
            band = detected?.band ?: fallbackBand,
            channel = detected?.channel ?: fallbackChannel,
            security = detected?.security ?: fallbackSecurity,
            onDiagnostic = onDiagnostic,
        )
        delegate = manager
        val hotspot = manager.start(timeoutMillis)
        return WirelessHotspotInfo(
            ssid = hotspot.ssid,
            passphrase = hotspot.passphrase,
            security = hotspot.security,
            channel = hotspot.channel,
            frequencyMHz = hotspot.frequencyMHz,
            bssid = hotspot.bssid,
            interfaceName = hotspot.interfaceName,
            hostAddress = hotspot.hostAddress,
            bandLabel = hotspot.bandLabel,
            backend = WirelessHotspotBackend.GKUI_LEGACY_SOFT_AP,
        )
    }

    @Synchronized
    override fun close() {
        closed = true
        delegate?.close()
        delegate = null
    }

    @Suppress("DEPRECATION")
    private fun disableStationMode(timeoutMillis: Long) {
        val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: throw IOException("Wi-Fi service is unavailable")
        if (!wifiManager.isWifiEnabled) return
        onDiagnostic("GKUI SoftAP: disabling Wi-Fi station mode")
        if (!runCatching { wifiManager.setWifiEnabled(false) }.getOrDefault(false)) {
            throw WirelessNetworkException(WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE, "GKUI SoftAP requires Wi-Fi station mode to be disabled")
        }
        val deadline = System.nanoTime() + timeoutMillis * NANOS_PER_MILLISECOND
        while (wifiManager.isWifiEnabled && System.nanoTime() < deadline) {
            Thread.sleep(WIFI_STATE_POLL_MILLIS)
        }
        if (wifiManager.isWifiEnabled) {
            throw WirelessNetworkException(WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE, "Wi-Fi station mode did not stop before GKUI SoftAP startup")
        }
    }

    private companion object {
        const val NANOS_PER_MILLISECOND = 1_000_000L
        const val WIFI_STATE_POLL_MILLIS = 200L
    }
}
