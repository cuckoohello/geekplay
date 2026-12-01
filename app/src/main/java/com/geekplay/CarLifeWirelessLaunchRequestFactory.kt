package com.geekplay

import android.content.Context
import com.geekplay.application.ConnectionDiscoverySnapshot
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkAdapterFactory
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.protocol.carlife.AndroidCarLifeWirelessEndpointProvider
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.protocol.carlife.CarLifeLaunchRequest
import com.geekplay.protocol.carlife.CarLifeTransportMode
import com.geekplay.protocol.carlife.CarLifeWirelessDeviceStore
import com.geekplay.protocol.carlife.toCarLifeWirelessRecords
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import com.geekplay.vehicle.location.VehicleLocationSource

/**
 * Builds one CarLife wireless launch request from host facts.
 *
 * Device persistence, discovery-record translation and endpoint-provider construction stay in this
 * concrete CarLife sidecar. It does not decide when a session may start and does not own the
 * resulting endpoint lifetime after the request is handed to [CarLifeSessionController].
 */
internal class CarLifeWirelessLaunchRequestFactory(
    context: Context,
    private val productDisplayName: String,
    private val networkAdapterFactory: HeadUnitNetworkAdapterFactory,
    private val bluetoothAdapterFactory: WirelessBluetoothAdapterFactory,
    private val rememberedDevices: CarLifeWirelessDeviceStore =
        CarLifeWirelessDeviceStore(context.applicationContext),
    private val onRememberedDeviceChanged: () -> Unit,
) {
    private val appContext = context.applicationContext

    fun create(
        connectionMethod: ConnectionMethodKey,
        displaySize: DisplaySize,
        microphoneEnabled: Boolean,
        navigationAudioPolicy: NavigationAudioPolicy,
        mainMediaAudioBufferDurationMs: Int,
        targetVideoFrameRate: Int,
        locationReportingEnabled: Boolean = false,
        locationSource: VehicleLocationSource? = null,
        appearance: HostAppearance = HostAppearance.AUTO,
        networkSettings: ProjectionNetworkSettings,
        selectedCandidateId: String?,
        discovery: ConnectionDiscoverySnapshot?,
    ): CarLifeLaunchRequest? {
        require(
            connectionMethod == CarLifeConnectionMethods.WIFI_DIRECT ||
                connectionMethod == CarLifeConnectionMethods.HOTSPOT,
        ) {
            "CarLife wireless request cannot use ${connectionMethod.method.value}"
        }
        val mode = networkSettings.transportMode()
        require(
            connectionMethod == CarLifeConnectionMethods.WIFI_DIRECT &&
                mode == CarLifeTransportMode.WIFI_DIRECT ||
                connectionMethod == CarLifeConnectionMethods.HOTSPOT &&
                mode == CarLifeTransportMode.WIFI_HOTSPOT,
        ) {
            "CarLife method ${connectionMethod.method.value} does not match $mode"
        }
        val selectedCandidate =
            if (mode == CarLifeTransportMode.WIFI_DIRECT) {
                val selectedId = selectedCandidateId ?: return null
                discovery
                    ?.toCarLifeWirelessRecords(rememberedDevices.records())
                    ?.firstOrNull { it.id == selectedId }
                    ?: return null
            } else {
                null
            }
        val endpointProvider = AndroidCarLifeWirelessEndpointProvider(
            context = appContext,
            transportMode = mode,
            settings = networkSettings,
            productDisplayName = productDisplayName,
            selectedCandidate = selectedCandidate,
            networkAdapterFactory = networkAdapterFactory,
            bluetoothAdapterFactory = bluetoothAdapterFactory,
        ) { name, bluetoothAddress, phoneAddress ->
            rememberedDevices.rememberWifiSession(
                name = name,
                bluetoothAddress = bluetoothAddress,
                phoneAddress = phoneAddress,
            )
            onRememberedDeviceChanged()
        }
        return CarLifeLaunchRequest(
            connectionMethod = connectionMethod,
            displaySize = displaySize,
            microphoneEnabled = microphoneEnabled,
            navigationAudioPolicy = navigationAudioPolicy,
            mainMediaAudioBufferDurationMs = mainMediaAudioBufferDurationMs,
            targetVideoFrameRate = targetVideoFrameRate,
            locationReportingEnabled = locationReportingEnabled,
            locationSource = locationSource,
            appearance = appearance,
            wirelessEndpointProvider = endpointProvider,
        )
    }

    private fun ProjectionNetworkSettings.transportMode(): CarLifeTransportMode =
        when (wirelessHotspotMode) {
            WirelessHotspotMode.WIFI_P2P ->
                CarLifeTransportMode.WIFI_DIRECT
            WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
            WirelessHotspotMode.MANUAL,
            -> CarLifeTransportMode.WIFI_HOTSPOT
        }
}
