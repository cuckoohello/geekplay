package com.geekplay

import android.os.Build
import com.geekplay.configuration.ManualHotspotBand
import com.geekplay.configuration.ManualHotspotSecurity
import com.geekplay.configuration.ManualHotspotValidationError
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.configuration.manualHotspotValidationError
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.platform.android.network.HeadUnitWifiBand
import com.geekplay.platform.android.network.HeadUnitWifiCredentials
import com.geekplay.platform.android.network.HeadUnitWifiSecurity

/** Resolves the home/settings choice to the same network request for either protocol. */
internal class HostNetworkPolicy(
    val headUnitHotspotMode: HeadUnitNetworkMode = HeadUnitNetworkMode.MANUAL_HOTSPOT,
    apiLevel: Int = Build.VERSION.SDK_INT,
) {
    init {
        require(headUnitHotspotMode == HeadUnitNetworkMode.MANUAL_HOTSPOT ||
            headUnitHotspotMode == HeadUnitNetworkMode.SYSTEM_HOTSPOT)
    }

    val availableModes = buildList {
        add(WirelessHotspotMode.WIFI_P2P)
        if (apiLevel >= Build.VERSION_CODES.O) add(WirelessHotspotMode.LOCAL_ONLY_HOTSPOT)
        add(WirelessHotspotMode.HEAD_UNIT_HOTSPOT)
    }

    fun validationError(settings: ProjectionNetworkSettings): ManualHotspotValidationError? =
        if (modeFor(settings.wirelessHotspotMode) == HeadUnitNetworkMode.MANUAL_HOTSPOT) {
            settings.manualHotspotValidationError()
        } else {
            null
        }

    fun request(settings: ProjectionNetworkSettings): HeadUnitNetworkRequest? {
        val mode = modeFor(settings.wirelessHotspotMode)
        if (mode != HeadUnitNetworkMode.MANUAL_HOTSPOT) return HeadUnitNetworkRequest(mode)
        if (settings.manualHotspotValidationError() != null) return null
        return HeadUnitNetworkRequest(
            mode = mode,
            credentials = HeadUnitWifiCredentials(
                ssid = settings.manualHotspotSsid,
                passphrase = settings.manualHotspotPassphrase,
                security = when (settings.manualHotspotSecurity) {
                    ManualHotspotSecurity.OPEN -> HeadUnitWifiSecurity.OPEN
                    ManualHotspotSecurity.WPA2 -> HeadUnitWifiSecurity.WPA2
                    ManualHotspotSecurity.WPA3_TRANSITION -> HeadUnitWifiSecurity.WPA3_TRANSITION
                    ManualHotspotSecurity.WPA3 -> HeadUnitWifiSecurity.WPA3
                },
            ),
            band = when (settings.manualHotspotBand) {
                ManualHotspotBand.AUTO -> HeadUnitWifiBand.AUTO
                ManualHotspotBand.GHZ_2_4 -> HeadUnitWifiBand.GHZ_2_4
                ManualHotspotBand.GHZ_5 -> HeadUnitWifiBand.GHZ_5
            },
            channel = settings.manualHotspotChannel,
        )
    }

    private fun modeFor(preference: WirelessHotspotMode): HeadUnitNetworkMode =
        when (preference) {
            WirelessHotspotMode.WIFI_P2P -> HeadUnitNetworkMode.WIFI_DIRECT
            WirelessHotspotMode.LOCAL_ONLY_HOTSPOT ->
                if (preference in availableModes) HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT
                else HeadUnitNetworkMode.WIFI_DIRECT
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT -> headUnitHotspotMode
        }
}
