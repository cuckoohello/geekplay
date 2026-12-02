package com.geekplay

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionInitiation

internal fun wirelessPermissions(
    api: Int,
    initiation: ConnectionInitiation,
    networkMode: WirelessHotspotMode?,
): List<String> = buildList {
    if (initiation == ConnectionInitiation.USB_ATTACH || api < 23) return@buildList
    if (initiation == ConnectionInitiation.SELECT_DEVICE && api >= 31) {
        add(Manifest.permission.BLUETOOTH_CONNECT)
        add(Manifest.permission.BLUETOOTH_SCAN)
    }
    if (networkMode == null || networkMode == WirelessHotspotMode.HEAD_UNIT_HOTSPOT) return@buildList
    if (api >= 33) {
        add(Manifest.permission.NEARBY_WIFI_DEVICES)
    } else {
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
    }
}

internal class HostWirelessPermissions(private val activity: ComponentActivity) {
    private var pending: Pair<List<String>, (Boolean) -> Unit>? = null
    private val request = activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val (permissions, result) = pending ?: return@registerForActivityResult
        pending = null
        result(granted(permissions))
    }

    fun granted(permissions: List<String>) = permissions.all {
        activity.checkCallingOrSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    fun request(permissions: List<String>, result: (Boolean) -> Unit) {
        if (granted(permissions)) {
            result(true)
        } else if (pending == null) {
            pending = permissions to result
            request.launch(permissions.toTypedArray())
        }
    }
}
