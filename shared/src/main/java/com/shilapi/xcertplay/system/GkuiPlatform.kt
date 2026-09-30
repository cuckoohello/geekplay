package com.shilapi.xcertplay.system

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build

/** Platform identity, not a promise that a particular firmware can complete CarPlay. */
data class GkuiPlatformEvidence(
    val model: String,
    val device: String,
    val product: String,
    val display: String,
    val fingerprint: String,
    val systemEcarxBluetooth: Boolean,
) {
    val isGkui: Boolean
        get() = listOf(product, display, fingerprint).any { GKUI_TOKEN.containsMatchIn(it) } ||
            (
                model.equals("E01", ignoreCase = true) &&
                    device.equals("GE13QJ", ignoreCase = true) &&
                    systemEcarxBluetooth
                )

    companion object {
        private val GKUI_TOKEN = Regex("(?i)(?:^|[^a-z0-9])GKUI(?:$|[^a-z])")
    }
}

object GkuiPlatform {
    const val ECARX_BLUETOOTH_PACKAGE = "ecarx.bluetooth.service"

    fun read(context: Context): GkuiPlatformEvidence = GkuiPlatformEvidence(
        model = Build.MODEL.orEmpty(),
        device = Build.DEVICE.orEmpty(),
        product = Build.PRODUCT.orEmpty(),
        display = Build.DISPLAY.orEmpty(),
        fingerprint = Build.FINGERPRINT.orEmpty(),
        systemEcarxBluetooth = runCatching {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getApplicationInfo(ECARX_BLUETOOTH_PACKAGE, 0)
            info.enabled &&
                info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        }.getOrDefault(false),
    )

    fun allowsWireless(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = true
}
