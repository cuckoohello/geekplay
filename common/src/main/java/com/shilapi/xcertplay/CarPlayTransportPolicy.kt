package com.shilapi.xcertplay

import com.shilapi.xcertplay.network.WirelessBluetoothDevice
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity

internal enum class CarPlayLaunchMode {
    DISABLED,
    WIRED,
    WIRELESS,
    WIRELESS_CONFIGURATION_REQUIRED,
}

internal object CarPlayTransportPolicy {
    fun hasWirelessConfiguration(
        hotspotMode: WirelessHotspotMode,
        bluetoothAddress: String,
        hotspotSsid: String,
        hotspotPassphrase: String,
        hotspotSecurity: ManualHotspotSecurity,
    ): Boolean =
        bluetoothAddress.isNotBlank() &&
            (
                hotspotMode == WirelessHotspotMode.GKUI_LEGACY_SOFT_AP ||
                    hotspotMode == WirelessHotspotMode.WIFI_P2P ||
                    (
                        hotspotSsid.isNotBlank() &&
                            (
                                hotspotSecurity == ManualHotspotSecurity.OPEN ||
                                    hotspotPassphrase.length in 8..63
                                )
                        )
                )

    fun select(
        wiredEnabled: Boolean,
        wirelessEnabled: Boolean,
        wiredIphoneAttached: Boolean,
        wirelessConfigured: Boolean,
    ): CarPlayLaunchMode = when {
        !wiredEnabled && !wirelessEnabled -> CarPlayLaunchMode.DISABLED
        wiredEnabled && wiredIphoneAttached -> CarPlayLaunchMode.WIRED
        wirelessEnabled && wirelessConfigured -> CarPlayLaunchMode.WIRELESS
        wiredEnabled -> CarPlayLaunchMode.WIRED
        else -> CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED
    }

    fun selectWirelessCandidate(
        connectedDevices: List<WirelessBluetoothDevice>,
        selectedAddress: String?,
        rememberedAddress: String?,
    ): WirelessBluetoothDevice? =
        connectedDevices.firstOrNull { it.address.equals(selectedAddress, ignoreCase = true) }
            ?: connectedDevices.firstOrNull {
                it.address.equals(rememberedAddress, ignoreCase = true)
            }
            ?: connectedDevices.singleOrNull()
}
