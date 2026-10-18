package com.geekplay.protocol.carplay

import com.geekplay.airplay.AirPlayConfig
import com.geekplay.airplay.AirPlayDisplayConfig
import com.geekplay.airplay.AirPlayDisplaySettings
import com.geekplay.airplay.AirPlayPhysicalSizeBasis
import com.geekplay.airplay.AirPlayIcon
import com.geekplay.airplay.AirPlayInfoPlist
import com.geekplay.airplay.AirPlaySafeArea
import com.geekplay.airplay.AirPlayViewArea
import com.geekplay.airplay.CarPlayDisplayScale
import com.geekplay.configuration.ManualHotspotBand as SettingsManualHotspotBand
import com.geekplay.configuration.ManualHotspotSecurity as SettingsManualHotspotSecurity
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.protocol.carplay.settings.CarPlayDock
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.protocol.carplay.settings.PhysicalSizeBasis
import com.geekplay.configuration.WirelessHotspotMode as SettingsWirelessHotspotMode
import com.geekplay.orchestration.CarPlayRuntimeConfig
import com.geekplay.orchestration.CarPlayTransport
import com.geekplay.orchestration.ManualHotspotBand
import com.geekplay.orchestration.ManualHotspotSecurity
import com.geekplay.orchestration.WirelessHotspotMode
import com.geekplay.transport.Iap2IdentificationConfig
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import com.geekplay.vehicle.status.VehicleStatusProfile

data class CarPlayPlatformCapabilities(
    val apiLevel: Int,
    val microphoneAvailable: Boolean,
    val advancedAudioChannelMappingSupported: Boolean,
) {
    init {
        require(apiLevel >= MIN_SUPPORTED_API_LEVEL)
    }

    private companion object {
        const val MIN_SUPPORTED_API_LEVEL = 21
    }
}

data class CarPlayDisplayFacts(
    val displaySize: DisplaySize,
    val maximumWidthPixels: Int,
    val maximumHeightPixels: Int,
    val safeArea: DisplayArea?,
    val icon: AirPlayIcon,
    val rotationLayout: CarPlayRotationLayout? = null,
) {
    init {
        require(maximumWidthPixels >= 0 && maximumHeightPixels >= 0)
    }
}

data class CarPlayMediaPlan(
    val microphoneEnabled: Boolean,
    val preferSoftwareHevcDecoder: Boolean,
    val advancedAudioChannelMapping: Boolean,
    val mainMediaAudioBufferDurationMs: Int,
    val navigationAudioPolicy: NavigationAudioPolicy,
    val microphoneGainPercent: Int,
    val audioPacketCaptureEnabled: Boolean,
)

data class CarPlayEffectivePlan(
    val runtimeConfig: CarPlayRuntimeConfig,
    val airPlayConfig: AirPlayConfig,
    val media: CarPlayMediaPlan,
)

object CarPlayPlanCompiler {
    fun compile(
        productIdentity: ProductIdentity,
        settings: CarPlaySettings,
        network: ProjectionNetworkSettings = ProjectionNetworkSettings(),
        connectionMethod: ConnectionMethodKey = CarPlayConnectionMethods.WIRELESS,
        capabilities: CarPlayPlatformCapabilities,
        display: CarPlayDisplayFacts,
        navigationAudioPolicy: NavigationAudioPolicy = NavigationAudioPolicy.MIX,
        mainMediaAudioBufferDurationMs: Int = 100,
        targetVideoFrameRate: Int = 60,
        vehicleStatusProfile: VehicleStatusProfile? = null,
        diagnosticLoggingEnabled: Boolean = false,
        preferredWirelessDeviceAddress: String? = null,
    ): CarPlayEffectivePlan {
        val carPlay = settings.normalized()
        val maximumWidth = maxOf(display.maximumWidthPixels, display.displaySize.widthPixels)
        val maximumHeight = maxOf(display.maximumHeightPixels, display.displaySize.heightPixels)
        val physical = AirPlayDisplaySettings.resolvePhysicalSizeMm(
            currentWidthPixels = display.displaySize.widthPixels,
            currentHeightPixels = display.displaySize.heightPixels,
            maximumWidthPixels = maximumWidth,
            maximumHeightPixels = maximumHeight,
            referenceMillimeters = carPlay.widthPhysicalMm,
            basis = when (carPlay.physicalSizeBasis) {
                PhysicalSizeBasis.WIDTH -> AirPlayPhysicalSizeBasis.WIDTH
                PhysicalSizeBasis.HEIGHT -> AirPlayPhysicalSizeBasis.HEIGHT
            },
        )
        val scaledDisplay = CarPlayDisplayScale.apply(
            AirPlayDisplayConfig(
                widthPixels = display.displaySize.widthPixels,
                heightPixels = display.displaySize.heightPixels,
                widthPhysicalMm = physical.widthMm,
                heightPhysicalMm = physical.heightMm,
                fps = targetVideoFrameRate,
            ),
            carPlay.displayScaleTenths,
        )
        val airPlayDisplay = scaledDisplay.copy(
            safeArea = AirPlaySafeArea.toInsets(
                mapping = display.safeArea,
                activitySize = display.displaySize,
                displaySize = DisplaySize(
                    scaledDisplay.widthPixels,
                    scaledDisplay.heightPixels,
                ),
            ),
            safeAreaDrawOutside = carPlay.safeAreaDrawOutside,
        )
        val rotationLayout = display.rotationLayout?.takeIf {
            carPlay.dock == CarPlayDock.AUTOMATIC && display.safeArea == null
        }
        // Physical dimensions describe the whole encoded canvas, not the visible window.
        // Keeping portrait millimeters on a square makes iOS render non-square pixels.
        val canvasPhysicalMm = rotationLayout?.let {
            val landscape = scaledDisplay.widthPixels >= scaledDisplay.heightPixels
            val pixels = if (landscape) scaledDisplay.widthPixels else scaledDisplay.heightPixels
            val millimeters = if (landscape) physical.widthMm else physical.heightMm
            Math.round(millimeters.toDouble() * it.canvasSide / pixels).toInt()
        }
        val mainDisplay = when {
            rotationLayout != null -> airPlayDisplay.copy(
                widthPixels = rotationLayout.canvasSide,
                heightPixels = rotationLayout.canvasSide,
                widthPhysicalMm = canvasPhysicalMm,
                heightPhysicalMm = canvasPhysicalMm,
                safeArea = null,
                viewAreas = listOf(
                    AirPlayViewArea(
                        width = rotationLayout.landscapeArea.widthPixels,
                        height = rotationLayout.landscapeArea.heightPixels,
                    ),
                    AirPlayViewArea(
                        width = rotationLayout.portraitArea.widthPixels,
                        height = rotationLayout.portraitArea.heightPixels,
                    ),
                ),
                initialViewArea = rotationLayout.initialViewArea,
            )
            carPlay.dock == CarPlayDock.AUTOMATIC -> airPlayDisplay
            else -> airPlayDisplay.copy(
                viewAreas = listOf(
                    AirPlayViewArea(
                        width = airPlayDisplay.widthPixels,
                        height = airPlayDisplay.heightPixels,
                        dockEdge = AirPlayInfoPlist.DOCK_EDGE_DRIVER_SIDE,
                    ),
                    AirPlayViewArea(
                        width = airPlayDisplay.widthPixels,
                        height = airPlayDisplay.heightPixels,
                        dockEdge = AirPlayInfoPlist.DOCK_EDGE_BOTTOM,
                    ),
                ),
                initialViewArea =
                    if (carPlay.dock == CarPlayDock.DRIVER_SIDE) 0 else 1,
            )
        }
        val hotspotMode =
            if (
                capabilities.apiLevel < LOCAL_ONLY_HOTSPOT_API_LEVEL &&
                network.wirelessHotspotMode ==
                SettingsWirelessHotspotMode.LOCAL_ONLY_HOTSPOT
            ) {
                WirelessHotspotMode.WIFI_P2P
            } else {
                when (network.wirelessHotspotMode) {
                    SettingsWirelessHotspotMode.WIFI_P2P -> WirelessHotspotMode.WIFI_P2P
                    SettingsWirelessHotspotMode.LOCAL_ONLY_HOTSPOT ->
                        WirelessHotspotMode.LOCAL_ONLY_HOTSPOT
                    SettingsWirelessHotspotMode.MANUAL -> WirelessHotspotMode.MANUAL
                }
            }
        val runtimeConfig = CarPlayRuntimeConfig(
            label = productIdentity.displayName,
            hostName = productIdentity.hostName,
            identification = Iap2IdentificationConfig(
                name = productIdentity.displayName,
                modelIdentifier = carPlay.model,
                manufacturer = carPlay.manufacturer,
                serialNumber = productIdentity.displayName,
                firmwareVersion = FIRMWARE_VERSION,
                hardwareVersion = HARDWARE_VERSION,
                carPlayUsbInterfaceNumber = CARPLAY_USB_INTERFACE_NUMBER,
                locationInformationEnabled = carPlay.locationReportingEnabled,
                vehicleStatusProfile = vehicleStatusProfile,
            ),
            transport =
                if (connectionMethod == CarPlayConnectionMethods.USB) {
                    CarPlayTransport.WIRED
                } else {
                    CarPlayTransport.WIRELESS
                },
            wirelessHotspotMode = hotspotMode,
            manualHotspotSsid = network.manualHotspotSsid,
            manualHotspotPassphrase = network.manualHotspotPassphrase,
            manualHotspotBand = when (network.manualHotspotBand) {
                SettingsManualHotspotBand.AUTO -> ManualHotspotBand.AUTO
                SettingsManualHotspotBand.GHZ_2_4 -> ManualHotspotBand.GHZ_2_4
                SettingsManualHotspotBand.GHZ_5 -> ManualHotspotBand.GHZ_5
            },
            manualHotspotChannel = network.manualHotspotChannel,
            manualHotspotSecurity = when (network.manualHotspotSecurity) {
                SettingsManualHotspotSecurity.OPEN -> ManualHotspotSecurity.OPEN
                SettingsManualHotspotSecurity.WPA2 -> ManualHotspotSecurity.WPA2
                SettingsManualHotspotSecurity.WPA3_TRANSITION ->
                    ManualHotspotSecurity.WPA3_TRANSITION
                SettingsManualHotspotSecurity.WPA3 -> ManualHotspotSecurity.WPA3
            },
            locationReportingEnabled = carPlay.locationReportingEnabled,
            diagnosticLoggingEnabled = diagnosticLoggingEnabled,
            preferredWirelessDeviceAddress = preferredWirelessDeviceAddress,
        )
        val airPlayConfig = AirPlayConfig(
            deviceName = productIdentity.displayName,
            deviceId = DEVICE_ID,
            btMac = BLUETOOTH_MAC,
            sourceVersion = SOURCE_VERSION,
            main = mainDisplay,
            rightHandDrive = carPlay.rightHandDrive,
            hevc = carPlay.hevcEnabled,
            microphone = capabilities.microphoneAvailable,
            manufacturer = carPlay.manufacturer,
            model = carPlay.model,
            oemLabel = carPlay.oemLabel,
            icons = listOf(display.icon),
            diagnosticLoggingEnabled = diagnosticLoggingEnabled,
        )
        val media = CarPlayMediaPlan(
            microphoneEnabled = capabilities.microphoneAvailable,
            preferSoftwareHevcDecoder =
                carPlay.hevcEnabled &&
                    carPlay.hevcSoftwareDecoderEnabled &&
                    capabilities.apiLevel >= SOFTWARE_HEVC_API_LEVEL,
            advancedAudioChannelMapping =
                carPlay.advancedAudioChannelMapping &&
                    capabilities.advancedAudioChannelMappingSupported,
            mainMediaAudioBufferDurationMs = mainMediaAudioBufferDurationMs,
            navigationAudioPolicy = navigationAudioPolicy,
            microphoneGainPercent = carPlay.microphoneGainPercent,
            audioPacketCaptureEnabled = carPlay.audioPacketCaptureEnabled,
        )
        return CarPlayEffectivePlan(runtimeConfig, airPlayConfig, media)
    }

    private const val DEVICE_ID = "02:00:00:00:00:02"
    private const val BLUETOOTH_MAC = "02:00:00:00:00:01"
    private const val SOURCE_VERSION = "950.7.1"
    private const val FIRMWARE_VERSION = "1.0.0"
    private const val HARDWARE_VERSION = "1.0"
    private const val CARPLAY_USB_INTERFACE_NUMBER = 3
    private const val LOCAL_ONLY_HOTSPOT_API_LEVEL = 26
    private const val SOFTWARE_HEVC_API_LEVEL = 29
}
