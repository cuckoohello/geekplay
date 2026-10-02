package com.shilapi.xcertplay.network

import android.content.Context
import android.net.wifi.WifiManager
import com.shilapi.xcertplay.orchestration.ManualHotspotBand
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver

/**
 * Reads and, when explicitly asked, enables the head unit's SoftAp via the @hide APIs on
 * [WifiManager]. Both `getWifiApConfiguration()` and `setWifiApEnabled(config, enabled)` are
 * public methods on the GE13 framework and require normal-protection permissions only:
 * - `getWifiApConfiguration`  -> ACCESS_WIFI_STATE (verified in wifi-service.odex)
 * - `setWifiApEnabled`        -> CHANGE_WIFI_STATE + CHANGE_NETWORK_STATE (empty
 *   `config_mobile_hotspot_provision_app` array in framework-res selects the CHANGE_NETWORK_STATE
 *   branch of ConnectivityManager.enforceTetherChangePermission).
 * All calls happen through reflection because compileSdk 37 hides the underlying methods.
 * Every method returns a safe default (null / false) if the framework does not expose the
 * expected shape.
 */
class WifiApConfigurationLookup(context: Context) {
    private val legacySoftApAvailable =
        HeadUnitCapabilityResolver.read(context.applicationContext).legacySoftAp
    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    data class Snapshot(
        val ssid: String,
        val passphrase: String,
        val band: ManualHotspotBand?,
        val channel: Int?,
        val security: ManualHotspotSecurity,
    )

    fun isEnabled(): Boolean {
        if (!legacySoftApAvailable) return false
        val manager = wifiManager ?: return false
        return readState(manager) == WIFI_AP_STATE_ENABLED
    }

    fun read(): Snapshot? {
        if (!legacySoftApAvailable) return null
        val manager = wifiManager ?: return null
        val configuration = readWifiApConfiguration(manager) ?: return null
        return readLegacyWifiApSnapshot(configuration)
    }

    /**
     * Blocks up to [timeoutMillis] waiting for the SoftAp to reach ENABLED. Requests the state
     * change via `setWifiApEnabled(currentConfig, true)` when the initial state is not already
     * ENABLED. Returns true when the state settles to ENABLED, false otherwise.
     */
    fun ensureEnabled(timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS): Boolean {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        if (!legacySoftApAvailable) return false
        val manager = wifiManager ?: return false
        if (readState(manager) == WIFI_AP_STATE_ENABLED) return true
        val configuration = readWifiApConfiguration(manager)
        val requested = invokeSetWifiApEnabled(manager, configuration, true)
        if (!requested) return false
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (readState(manager) == WIFI_AP_STATE_ENABLED) return true
            Thread.sleep(POLL_INTERVAL_MILLIS)
        }
        return readState(manager) == WIFI_AP_STATE_ENABLED
    }

    /**
     * Blocks up to [timeoutMillis] waiting for the SoftAp to reach DISABLED. Requests the state
     * change via `setWifiApEnabled(currentConfig, false)` when the initial state is not already
     * DISABLED. Returns true when the state settles to DISABLED, false otherwise.
     */
    fun ensureDisabled(timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS): Boolean {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        if (!legacySoftApAvailable) return false
        val manager = wifiManager ?: return true
        if (readState(manager) == WIFI_AP_STATE_DISABLED) return true
        val configuration = readWifiApConfiguration(manager)
        val requested = invokeSetWifiApEnabled(manager, configuration, false)
        if (!requested) return false
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (readState(manager) == WIFI_AP_STATE_DISABLED) return true
            Thread.sleep(POLL_INTERVAL_MILLIS)
        }
        return readState(manager) == WIFI_AP_STATE_DISABLED
    }

    private fun readState(manager: WifiManager): Int = runCatching {
        val method = manager.javaClass.methods.firstOrNull {
            it.name == "getWifiApState" && it.parameterTypes.isEmpty()
        }
        (method?.invoke(manager) as? Int) ?: WIFI_AP_STATE_FAILED
    }.getOrDefault(WIFI_AP_STATE_FAILED)

    private fun readWifiApConfiguration(manager: WifiManager): Any? = runCatching {
        val method = manager.javaClass.methods.firstOrNull {
            it.name == "getWifiApConfiguration" && it.parameterTypes.isEmpty()
        } ?: manager.javaClass.declaredMethods.firstOrNull {
            it.name == "getWifiApConfiguration" && it.parameterTypes.isEmpty()
        }?.apply { isAccessible = true }
        method?.invoke(manager)
    }.getOrNull()

    private fun invokeSetWifiApEnabled(
        manager: WifiManager,
        configuration: Any?,
        enabled: Boolean,
    ): Boolean = runCatching {
        val method = manager.javaClass.methods.firstOrNull {
            it.name == "setWifiApEnabled" &&
                it.parameterTypes.size == 2 &&
                it.parameterTypes[1] == Boolean::class.javaPrimitiveType
        } ?: return@runCatching false
        method.invoke(manager, configuration, enabled) as? Boolean ?: true
    }.getOrDefault(false)

    private companion object {
        const val WIFI_AP_STATE_DISABLED = 11
        const val WIFI_AP_STATE_ENABLED = 13
        const val WIFI_AP_STATE_FAILED = 14
        const val DEFAULT_TIMEOUT_MILLIS = 10_000L
        const val POLL_INTERVAL_MILLIS = 200L
    }
}

internal fun readLegacyWifiApSnapshot(
    configuration: Any,
): WifiApConfigurationLookup.Snapshot? {
    val ssid = readStringField(configuration, "SSID")?.trim()?.removeSurrounding("\"")
        ?.takeIf(String::isNotBlank) ?: return null
    val passphrase = readStringField(configuration, "preSharedKey")
        ?.trim()?.removeSurrounding("\"").orEmpty()
    val band = when (readIntField(configuration, "apBand")) {
        0 -> ManualHotspotBand.GHZ_2_4
        1 -> ManualHotspotBand.GHZ_5
        -1 -> ManualHotspotBand.AUTO
        else -> null
    }
    val channel = readIntField(configuration, "apChannel")
        ?.takeIf { it in 0..196 }
    val security = readSecurity(configuration, passphrase)
    return WifiApConfigurationLookup.Snapshot(
        ssid = ssid,
        passphrase = passphrase,
        band = band,
        channel = channel,
        security = security,
    )
}

private fun readStringField(configuration: Any, name: String): String? = runCatching {
    configuration.javaClass.getField(name).get(configuration) as? String
}.getOrNull()

private fun readIntField(configuration: Any, name: String): Int? = runCatching {
    (configuration.javaClass.getField(name).get(configuration) as? Number)?.toInt()
}.getOrNull()

private fun readSecurity(configuration: Any, passphrase: String): ManualHotspotSecurity {
    val keyManagement = runCatching {
        configuration.javaClass.getField("allowedKeyManagement").get(configuration)
            as? java.util.BitSet
    }.getOrNull()
    val openOnly = keyManagement != null && keyManagement.get(0) &&
        !keyManagement.get(1) && !keyManagement.get(4)
    return when {
        openOnly && passphrase.isEmpty() -> ManualHotspotSecurity.OPEN
        passphrase.isEmpty() -> ManualHotspotSecurity.OPEN
        else -> ManualHotspotSecurity.WPA2
    }
}
