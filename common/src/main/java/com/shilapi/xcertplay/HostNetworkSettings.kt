package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode

internal object HostNetworkSettings {
    data class Destination(val intent: Intent, val label: Int)

    fun candidates(context: Context, mode: WirelessHotspotMode, legacySoftAp: Boolean): List<Destination> {
        val destinations = buildList {
            if (mode == WirelessHotspotMode.WIFI_P2P) {
                add(Destination(Intent(Settings.ACTION_WIFI_SETTINGS), R.string.host_open_wifi_settings))
            } else if (legacySoftAp) {
                // Confirmed in GE13 Setting.apk; still require resolution on this actual ROM.
                add(Destination(Intent("android.settings.AP_SETTINGS"), R.string.host_open_hotspot_settings))
            }
            add(Destination(Intent(Settings.ACTION_WIRELESS_SETTINGS), R.string.host_open_network_settings))
            add(Destination(Intent(Settings.ACTION_SETTINGS), R.string.host_open_car_settings))
        }
        val resolved = destinations.filter {
            it.intent.resolveActivity(context.packageManager) != null
        }
        // Queries are declared in the manifest. Retain standard candidates on newer ROMs that
        // still hide resolution; actual launch exceptions remain authoritative.
        return if (resolved.isEmpty() && Build.VERSION.SDK_INT >= 30) {
            destinations.filter { it.intent.action != "android.settings.AP_SETTINGS" }
                .map { it.copy(label = R.string.host_open_car_settings) }
        } else resolved
    }

    fun open(candidates: List<Destination>, launch: (Intent) -> Unit): Boolean {
        for (destination in candidates) {
            try {
                launch(destination.intent)
                return true
            } catch (_: android.content.ActivityNotFoundException) {
                // Continue through this finite list once per user click.
            } catch (_: SecurityException) {
            }
        }
        return false
    }
}
