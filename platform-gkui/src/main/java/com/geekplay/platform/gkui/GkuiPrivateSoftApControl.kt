package com.geekplay.platform.gkui

import android.content.Context
import android.net.wifi.WifiManager
import com.geekplay.platform.android.network.HeadUnitNetworkDeadline
import com.geekplay.platform.android.network.HeadUnitWifiBand
import com.geekplay.platform.android.network.HeadUnitWifiCredentials
import com.geekplay.platform.android.network.HeadUnitWifiSecurity
import java.util.BitSet

internal enum class GkuiRadioState {
    ENABLED,
    DISABLED,
    UNKNOWN,
}

internal data class GkuiSoftApConfiguration(
    val credentials: HeadUnitWifiCredentials,
    val band: HeadUnitWifiBand,
    val channel: Int,
)

internal interface GkuiRadioControl {
    fun wifiState(): GkuiRadioState
    fun softApState(): GkuiRadioState
    fun readSoftApConfiguration(): GkuiSoftApConfiguration?
    fun setWifiEnabled(enabled: Boolean, deadline: HeadUnitNetworkDeadline): Boolean
    fun setSoftApEnabled(enabled: Boolean, deadline: HeadUnitNetworkDeadline): Boolean
}

internal class ReflectiveGkuiRadioControl(context: Context) : GkuiRadioControl {
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: throw IllegalStateException("Wi-Fi service is unavailable")

    override fun wifiState(): GkuiRadioState = when (wifiManager.wifiState) {
        WifiManager.WIFI_STATE_ENABLED -> GkuiRadioState.ENABLED
        WifiManager.WIFI_STATE_DISABLED -> GkuiRadioState.DISABLED
        else -> GkuiRadioState.UNKNOWN
    }

    override fun softApState(): GkuiRadioState = when (readSoftApState()) {
        WIFI_AP_STATE_ENABLED -> GkuiRadioState.ENABLED
        WIFI_AP_STATE_DISABLED -> GkuiRadioState.DISABLED
        else -> GkuiRadioState.UNKNOWN
    }

    override fun readSoftApConfiguration(): GkuiSoftApConfiguration? =
        readWifiApConfiguration()?.let(::readGkuiSoftApConfiguration)

    @Suppress("DEPRECATION")
    override fun setWifiEnabled(
        enabled: Boolean,
        deadline: HeadUnitNetworkDeadline,
    ): Boolean {
        val desired = if (enabled) GkuiRadioState.ENABLED else GkuiRadioState.DISABLED
        if (wifiState() == desired) return true
        if (!runCatching { wifiManager.setWifiEnabled(enabled) }.getOrDefault(false)) return false
        return awaitState(deadline) { wifiState() == desired }
    }

    override fun setSoftApEnabled(
        enabled: Boolean,
        deadline: HeadUnitNetworkDeadline,
    ): Boolean {
        val desired = if (enabled) GkuiRadioState.ENABLED else GkuiRadioState.DISABLED
        if (softApState() == desired) return true
        val configuration = readWifiApConfiguration()
        val requested = runCatching {
            val method = allMethods().firstOrNull {
                it.name == "setWifiApEnabled" &&
                    it.parameterTypes.size == 2 &&
                    it.parameterTypes[1] == Boolean::class.javaPrimitiveType
            } ?: return@runCatching false
            method.isAccessible = true
            method.invoke(wifiManager, configuration, enabled) as? Boolean ?: true
        }.getOrDefault(false)
        if (!requested) return false
        return awaitState(deadline) { softApState() == desired }
    }

    private fun readSoftApState(): Int? = runCatching {
        val method = allMethods().firstOrNull {
            it.name == "getWifiApState" && it.parameterTypes.isEmpty()
        } ?: return@runCatching null
        method.isAccessible = true
        method.invoke(wifiManager) as? Int
    }.getOrNull()

    private fun readWifiApConfiguration(): Any? = runCatching {
        val method = allMethods().firstOrNull {
            it.name == "getWifiApConfiguration" && it.parameterTypes.isEmpty()
        } ?: return@runCatching null
        method.isAccessible = true
        method.invoke(wifiManager)
    }.getOrNull()

    private fun allMethods(): Sequence<java.lang.reflect.Method> =
        wifiManager.javaClass.methods.asSequence() +
            wifiManager.javaClass.declaredMethods.asSequence()

    private fun awaitState(
        deadline: HeadUnitNetworkDeadline,
        reached: () -> Boolean,
    ): Boolean {
        while (deadline.remainingMillis() > 0) {
            if (reached()) return true
            try {
                Thread.sleep(
                    minOf(
                        RADIO_STATE_POLL_MILLIS,
                        deadline.remainingMillis().coerceAtLeast(1),
                    ),
                )
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return reached()
    }

    private companion object {
        const val WIFI_AP_STATE_DISABLED = 11
        const val WIFI_AP_STATE_ENABLED = 13
        const val RADIO_STATE_POLL_MILLIS = 200L
    }
}

internal fun readGkuiSoftApConfiguration(
    configuration: Any,
): GkuiSoftApConfiguration? {
    val ssid = readStringField(configuration, "SSID")
        ?.trim()
        ?.removeSurrounding("\"")
        ?.takeIf(String::isNotBlank)
        ?: return null
    val passphrase = readStringField(configuration, "preSharedKey")
        ?.trim()
        ?.removeSurrounding("\"")
        .orEmpty()
    val keyManagement = readField(configuration, "allowedKeyManagement") as? BitSet
    val security = when {
        passphrase.isEmpty() -> HeadUnitWifiSecurity.OPEN
        keyManagement?.get(WPA3_SAE_KEY_MANAGEMENT_BIT) == true &&
            keyManagement.get(WPA_PSK_KEY_MANAGEMENT_BIT) ->
            HeadUnitWifiSecurity.WPA3_TRANSITION
        keyManagement?.get(WPA3_SAE_KEY_MANAGEMENT_BIT) == true ->
            HeadUnitWifiSecurity.WPA3
        else -> HeadUnitWifiSecurity.WPA2
    }
    val credentials = runCatching {
        HeadUnitWifiCredentials(ssid, passphrase, security)
    }.getOrNull() ?: return null
    val band = when (readIntField(configuration, "apBand")) {
        OEM_AP_BAND_2_GHZ -> HeadUnitWifiBand.GHZ_2_4
        OEM_AP_BAND_5_GHZ -> HeadUnitWifiBand.GHZ_5
        else -> HeadUnitWifiBand.AUTO
    }
    val channel = readIntField(configuration, "apChannel")
        ?.takeIf { it in 0..196 }
        ?: 0
    return GkuiSoftApConfiguration(credentials, band, channel)
}

private fun readStringField(configuration: Any, name: String): String? =
    readField(configuration, name) as? String

private fun readIntField(configuration: Any, name: String): Int? =
    (readField(configuration, name) as? Number)?.toInt()

private fun readField(configuration: Any, name: String): Any? = runCatching {
    configuration.javaClass.getField(name).get(configuration)
}.recoverCatching {
    configuration.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(configuration)
}.getOrNull()

private const val OEM_AP_BAND_2_GHZ = 0
private const val OEM_AP_BAND_5_GHZ = 1
private const val WPA_PSK_KEY_MANAGEMENT_BIT = 1
private const val WPA3_SAE_KEY_MANAGEMENT_BIT = 4
