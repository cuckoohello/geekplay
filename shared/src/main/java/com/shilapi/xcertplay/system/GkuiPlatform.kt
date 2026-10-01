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
