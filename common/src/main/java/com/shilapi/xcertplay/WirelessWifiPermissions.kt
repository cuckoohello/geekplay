package com.shilapi.xcertplay

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode

internal object WirelessWifiPermissions {
    fun required(mode: WirelessHotspotMode, sdkInt: Int = Build.VERSION.SDK_INT): List<String> {
        if (mode != WirelessHotspotMode.WIFI_P2P) return emptyList()
        return when {
            sdkInt >= Build.VERSION_CODES.TIRAMISU ->
                listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
            sdkInt >= Build.VERSION_CODES.M ->
                listOf(Manifest.permission.ACCESS_FINE_LOCATION)
            else -> emptyList()
        }
    }

    fun hasRequired(context: Context, mode: WirelessHotspotMode): Boolean =
        required(mode).all { permission ->
            ContextCompat.checkSelfPermission(context, permission) ==
                PackageManager.PERMISSION_GRANTED
        }
}
