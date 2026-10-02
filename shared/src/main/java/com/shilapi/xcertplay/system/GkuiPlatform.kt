package com.shilapi.xcertplay.system

import android.content.Context
import android.content.pm.ApplicationInfo

/** Platform identity, not a promise that a particular firmware can complete CarPlay. */
data class GkuiPlatformEvidence(
    val systemEcarxBluetooth: Boolean,
) {
    val isGkui: Boolean
        get() = systemEcarxBluetooth
}

enum class HeadUnitPlatform {
    GKUI,
    STANDARD_ANDROID,
}

data class HeadUnitCapabilities(
    val platform: HeadUnitPlatform,
    val gocBluetooth: Boolean,
    val gocFirmwareManagement: Boolean,
    val e01NavigationAudioPolicy: Boolean,
    val gkuiAssistantAudioFocus: Boolean,
    val geelyVoiceKey: Boolean,
    val legacySoftAp: Boolean,
    val e01Diagnostics: Boolean,
    val e01VehicleStatus: Boolean,
) {
    val isGkui: Boolean
        get() = platform == HeadUnitPlatform.GKUI
}

object GkuiPlatform {
    const val ECARX_BLUETOOTH_PACKAGE = "ecarx.bluetooth.service"

    fun read(context: Context): GkuiPlatformEvidence = GkuiPlatformEvidence(
        systemEcarxBluetooth = runCatching {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getApplicationInfo(ECARX_BLUETOOTH_PACKAGE, 0)
            isSystemApplication(info)
        }.getOrDefault(false),
    )

    fun allowsWireless(context: Context): Boolean = read(context).isGkui

    internal fun isSystemApplication(info: ApplicationInfo): Boolean =
        info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
}

object HeadUnitCapabilityResolver {
    fun read(context: Context): HeadUnitCapabilities =
        fromGkui(GkuiPlatform.read(context).isGkui)

    internal fun fromGkui(isGkui: Boolean): HeadUnitCapabilities =
        HeadUnitCapabilities(
            platform = if (isGkui) {
                HeadUnitPlatform.GKUI
            } else {
                HeadUnitPlatform.STANDARD_ANDROID
            },
            gocBluetooth = isGkui,
            gocFirmwareManagement = isGkui,
            e01NavigationAudioPolicy = isGkui,
            gkuiAssistantAudioFocus = isGkui,
            geelyVoiceKey = isGkui,
            legacySoftAp = isGkui,
            e01Diagnostics = isGkui,
            e01VehicleStatus = isGkui,
        )
}
