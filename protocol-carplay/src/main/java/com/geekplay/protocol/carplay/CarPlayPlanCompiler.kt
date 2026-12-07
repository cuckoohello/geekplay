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
import com.geekplay.configuration.ProductIdentity
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.protocol.carplay.settings.CarPlayDock
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.protocol.carplay.settings.PhysicalSizeBasis
import com.geekplay.orchestration.CarPlayRuntimeConfig
import com.geekplay.orchestration.CarPlayTransport
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.transport.Iap2IdentificationConfig
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.VehicleProfile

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
    val microphoneGainPercent: Int,
    val audioPacketCaptureEnabled: Boolean,
    val audioOutputs: com.geekplay.vehicle.audio.AudioOutputSettings = com.geekplay.vehicle.audio.AudioOutputSettings(),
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
        network: HeadUnitNetworkRequest = HeadUnitNetworkRequest(HeadUnitNetworkMode.WIFI_DIRECT),
        connectionMethod: ConnectionMethodKey = CarPlayConnectionMethods.WIRELESS,
        capabilities: CarPlayPlatformCapabilities,
        display: CarPlayDisplayFacts,
        mainMediaAudioBufferDurationMs: Int =
            com.geekplay.media.MainMediaAudioBuffer.DEFAULT_DURATION_MS,
        targetVideoFrameRate: Int = AirPlayDisplaySettings.DEFAULT_FPS,
        audioOutputs: com.geekplay.vehicle.audio.AudioOutputSettings = com.geekplay.vehicle.audio.AudioOutputSettings(),
        microphoneGainPercent: Int = com.geekplay.configuration.ProjectionAudioSettings.DEFAULT_MICROPHONE_GAIN_PERCENT,
        locationReportingEnabled: Boolean = false,
        vehicleProfile: VehicleProfile? = null,
        diagnosticLoggingEnabled: Boolean = false,
        preferredWirelessDeviceAddress: String? = null,
    ): CarPlayEffectivePlan {
        val carPlay = settings.normalized()
        val mainDisplay = compileDisplay(carPlay, display, targetVideoFrameRate)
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
                locationInformationEnabled = locationReportingEnabled,
                vehicleProfile = vehicleProfile,
            ),
            transport =
                if (connectionMethod == CarPlayConnectionMethods.USB) {
                    CarPlayTransport.WIRED
                } else {
                    CarPlayTransport.WIRELESS
                },
            networkRequest = network,
            locationReportingEnabled = locationReportingEnabled,
            diagnosticLoggingEnabled = diagnosticLoggingEnabled,
            preferredWirelessDeviceAddress = preferredWirelessDeviceAddress,
        )
        val airPlayConfig = AirPlayConfig(
            deviceName = productIdentity.displayName,
            deviceId = DEVICE_ID,
            btMac = BLUETOOTH_MAC,
            sourceVersion = SOURCE_VERSION,
            port = AIRPLAY_PORT,
            main = mainDisplay,
            rightHandDrive = carPlay.rightHandDrive,
            hevc = carPlay.hevcEnabled,
            disableAudioOutput = carPlay.carBluetoothAudioEnabled,
            microphone = capabilities.microphoneAvailable && !carPlay.carBluetoothAudioEnabled,
            manufacturer = carPlay.manufacturer,
            model = carPlay.model,
            oemLabel = carPlay.oemLabel,
            icons = listOf(display.icon),
            diagnosticLoggingEnabled = diagnosticLoggingEnabled,
        )
        val media = CarPlayMediaPlan(
            microphoneEnabled = capabilities.microphoneAvailable && !carPlay.carBluetoothAudioEnabled,
            preferSoftwareHevcDecoder =
                carPlay.hevcEnabled &&
                    carPlay.hevcSoftwareDecoderEnabled &&
                    capabilities.apiLevel >= SOFTWARE_HEVC_API_LEVEL,
            advancedAudioChannelMapping =
                carPlay.advancedAudioChannelMapping &&
                    capabilities.advancedAudioChannelMappingSupported &&
                    !carPlay.carBluetoothAudioEnabled,
            mainMediaAudioBufferDurationMs = mainMediaAudioBufferDurationMs,
            microphoneGainPercent = microphoneGainPercent,
            audioPacketCaptureEnabled = carPlay.audioPacketCaptureEnabled && !carPlay.carBluetoothAudioEnabled,
            audioOutputs = if (carPlay.carBluetoothAudioEnabled) com.geekplay.vehicle.audio.AudioOutputSettings() else audioOutputs,
        )
        return CarPlayEffectivePlan(runtimeConfig, airPlayConfig, media)
    }

    internal fun compileDisplay(
        carPlay: CarPlaySettings,
        display: CarPlayDisplayFacts,
        targetVideoFrameRate: Int,
    ): AirPlayDisplayConfig {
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
        return when {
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
    }

    private const val DEVICE_ID = "02:00:00:00:00:02"
    private const val BLUETOOTH_MAC = "02:00:00:00:00:01"
    // MTK head units can reserve TCP 7000 for the system GPS service.
    private const val AIRPLAY_PORT = 7749
    private const val SOURCE_VERSION = "950.7.1"
    private const val FIRMWARE_VERSION = "1.0.0"
    private const val HARDWARE_VERSION = "1.0"
    private const val CARPLAY_USB_INTERFACE_NUMBER = 3
    private const val SOFTWARE_HEVC_API_LEVEL = 29
}
