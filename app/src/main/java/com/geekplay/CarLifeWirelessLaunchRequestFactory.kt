package com.geekplay

import android.content.Context
import com.geekplay.application.ConnectionDiscoverySnapshot
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.platform.android.network.HeadUnitNetworkMode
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
    private val networkPolicy: HostNetworkPolicy = HostNetworkPolicy(),
    private val onRememberedDeviceChanged: () -> Unit,
) {
    private val appContext = context.applicationContext

    fun create(
        connectionMethod: ConnectionMethodKey,
        displaySize: DisplaySize,
        microphoneEnabled: Boolean,
        microphoneGainPercent: Int = com.geekplay.configuration.ProjectionAudioSettings.DEFAULT_MICROPHONE_GAIN_PERCENT,
        navigationAudioPolicy: NavigationAudioPolicy,
        mainMediaAudioBufferDurationMs: Int,
        audioOutputs: com.geekplay.vehicle.audio.AudioOutputSettings = com.geekplay.vehicle.audio.AudioOutputSettings(),
        carBluetoothAudioEnabled: Boolean = false,
        targetVideoFrameRate: Int,
        videoScaleTenths: Int = com.geekplay.protocol.carlife.settings.CarLifeSettings.DEFAULT_VIDEO_SCALE_TENTHS,
        locationReportingEnabled: Boolean = false,
        locationSource: VehicleLocationSource? = null,
        appearance: HostAppearance = HostAppearance.AUTO,
        networkSettings: ProjectionNetworkSettings,
        selectedCandidateId: String?,
        discovery: ConnectionDiscoverySnapshot?,
        hudEnabled: Boolean = true,
        trace: (String) -> Unit = {},
    ): CarLifeLaunchRequest? {
        require(
            connectionMethod == CarLifeConnectionMethods.WIFI_DIRECT ||
                connectionMethod == CarLifeConnectionMethods.HOTSPOT,
        ) {
            "CarLife wireless request cannot use ${connectionMethod.method.value}"
        }
        // CarLife no longer supports the local-only hotspot; a stored choice falls back to the
        // manual head-unit hotspot so an upgraded installation keeps a valid launch plan.
        val effectiveNetworkSettings =
            if (networkSettings.wirelessHotspotMode == WirelessHotspotMode.LOCAL_ONLY_HOTSPOT) {
                networkSettings.copy(wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT)
            } else {
                networkSettings
            }
        val network = networkPolicy.request(effectiveNetworkSettings) ?: return null
        val mode = if (network.mode == HeadUnitNetworkMode.WIFI_DIRECT) {
            CarLifeTransportMode.WIFI_DIRECT
        } else {
            CarLifeTransportMode.WIFI_HOTSPOT
        }
        require(
            connectionMethod == CarLifeConnectionMethods.WIFI_DIRECT &&
                mode == CarLifeTransportMode.WIFI_DIRECT ||
                connectionMethod == CarLifeConnectionMethods.HOTSPOT &&
                mode == CarLifeTransportMode.WIFI_HOTSPOT,
        ) {
            "CarLife method ${connectionMethod.method.value} does not match $mode"
        }
        val records = rememberedDevices.records()
        val selectedRecord = selectedCandidateId
            ?.let { selectedId ->
                discovery
                    ?.toCarLifeWirelessRecords(records)
                    ?.firstOrNull { it.id == selectedId }
            }
            ?: records.firstOrNull { it.id == rememberedDevices.selectedId() }
        val selectedCandidate =
            if (mode == CarLifeTransportMode.WIFI_DIRECT) {
                selectedRecord ?: return null
            } else {
                selectedRecord
            }
        val endpointProvider = AndroidCarLifeWirelessEndpointProvider(
            context = appContext,
            transportMode = mode,
            network = network,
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
            microphoneGainPercent = microphoneGainPercent,
            navigationAudioPolicy = navigationAudioPolicy,
            audioOutputs = audioOutputs,
            carBluetoothAudioEnabled = carBluetoothAudioEnabled,
            mainMediaAudioBufferDurationMs = mainMediaAudioBufferDurationMs,
            targetVideoFrameRate = targetVideoFrameRate,
            videoScaleTenths = videoScaleTenths,
            locationReportingEnabled = locationReportingEnabled,
            locationSource = locationSource,
            appearance = appearance,
            hudEnabled = hudEnabled,
            wirelessEndpointProvider = endpointProvider,
            trace = trace,
        )
    }
}
