package com.geekplay.platform.android.network

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

internal object AndroidNetworkPermissions {
    @SuppressLint("InlinedApi")
    fun required(
        mode: HeadUnitNetworkMode,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): List<String> {
        if (mode == HeadUnitNetworkMode.MANUAL_HOTSPOT) return emptyList()
        return when {
            sdkInt >= Build.VERSION_CODES.TIRAMISU ->
                listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
            sdkInt >= Build.VERSION_CODES.M ->
                listOf(Manifest.permission.ACCESS_FINE_LOCATION)
            else -> emptyList()
        }
    }

    fun missing(
        context: Context,
        mode: HeadUnitNetworkMode,
    ): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return emptyList()
        return required(mode).filter { permission ->
            context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
        }
    }
}
