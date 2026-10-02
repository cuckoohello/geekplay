package com.shilapi.xcertplay

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode

internal object WirelessWifiPermissions {
    fun required(mode: WirelessHotspotMode, sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
        com.shilapi.xcertplay.network.WirelessNetworkPermissions.required(mode, sdkInt)

    fun hasRequired(context: Context, mode: WirelessHotspotMode): Boolean =
        required(mode).all { permission ->
            ContextCompat.checkSelfPermission(context, permission) ==
                PackageManager.PERMISSION_GRANTED
        }
}
