package com.geekplay.platform.gkui

import android.app.Application
import com.geekplay.network.AndroidWirelessBluetoothAdapterFactory
import com.geekplay.platform.android.audio.SpeechAudioRoutes
import com.geekplay.platform.android.audio.StandardAndroidNavigationAudioAdapter
import com.geekplay.platform.android.network.AndroidHeadUnitNetworkAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.host.HeadUnitPlatformComposition
import com.geekplay.platform.host.HeadUnitPlatformPlan
import com.geekplay.platform.host.HeadUnitPlatformRegistration
import com.geekplay.platform.host.HeadUnitPlatformRouteKey
import com.geekplay.platform.host.ProjectionPlatformPorts
import com.geekplay.platform.host.VehiclePlatformPorts
import com.geekplay.recovery.UnavailableProjectionRecoveryBackend
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.HeadUnitRuntimeEvidence
import java.io.Closeable

object GkuiHeadUnitPlatformRegistration : HeadUnitPlatformRegistration {
    override val id: String = "gkui"
    override val routeKeys: Set<HeadUnitPlatformRouteKey> = setOf(
        HeadUnitPlatformRouteKey.require(
            brand = "NEUSOFT",
            fingerprintNamespace = "NEUSOFT",
        ),
    )

    override fun verifyRuntime(
        application: Application,
        profile: HeadUnitProfile,
    ): HeadUnitRuntimeEvidence? =
        GkuiRuntimeVerifier.verifyRuntime(application, profile)

    override fun supports(
        profile: HeadUnitProfile,
        capability: HeadUnitCapability,
    ): Boolean {
        if (!GkuiAdapterSupport.owns(profile)) return false
        val ge13 = GkuiAdapterSupport.supportsGe13Adapters(profile)
        val e01 = GkuiAdapterSupport.supportsE01Adapters(profile)
        return when (capability) {
            HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE, HeadUnitCapability.HUD_NAVIGATION -> true
            HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
            HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL,
            -> true
            HeadUnitCapability.OEM_NAVIGATION_MIXING,
            -> ge13
            HeadUnitCapability.PLATFORM_MEDIA_INPUT_SOURCE,
            HeadUnitCapability.VEHICLE_STATUS,
            HeadUnitCapability.DAYTIME_RUNNING_LIGHT_CONTROL,
            HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_RECOVERY,
            -> e01
        }
    }

    override fun materialize(
        application: Application,
        plan: HeadUnitPlatformPlan,
        recoverySupports: com.geekplay.recovery.ProjectionRecoveryProtocolSupportCatalog,
    ): HeadUnitPlatformComposition {
        val adapters = GkuiPlatformAdapterFactory.create(
            context = application,
            resolved = plan.resolvedProfile,
            enabledCapabilities = plan.enabledCapabilities,
            recoverySupports = recoverySupports,
        )
        return HeadUnitPlatformComposition(
            resolvedProfile = plan.resolvedProfile,
            projection = ProjectionPlatformPorts(
                speechAudioRoutes = plan.resolvedProfile.profile.audio.let { audio ->
                    SpeechAudioRoutes(assistant = audio.assistantStreamType, phone = audio.phoneStreamType)
                },
                wirelessBluetoothFactory =
                    adapters.wirelessBluetoothFactory
                        ?: AndroidWirelessBluetoothAdapterFactory,
                headUnitHotspotMode = if (adapters.networkFactory != null) HeadUnitNetworkMode.SYSTEM_HOTSPOT
                    else HeadUnitNetworkMode.MANUAL_HOTSPOT,
                networkFactory =
                    adapters.networkFactory
                        ?: AndroidHeadUnitNetworkAdapterFactory,
                navigationAudioAdapter =
                    adapters.navigationAudioAdapter
                        ?: StandardAndroidNavigationAudioAdapter,
                navigationGuidanceSink = adapters.navigationGuidanceSink,
                recoveryBackend =
                    adapters.recoveryBackend ?: UnavailableProjectionRecoveryBackend,
                controllerMaintenanceBackend =
                    adapters.projectionControllerMaintenanceBackend,
            ),
            vehicle = VehiclePlatformPorts(
                vehicleProfile = adapters.vehicleProfile,
                statusSourceFactory = adapters.vehicleStatusSourceFactory,
                daytimeRunningLightController = adapters.daytimeRunningLightController,
                inputSources = adapters.vehicleInputSources,
            ),
        )
    }

    override fun observe(
        application: Application,
        profile: HeadUnitProfile,
        onTrustedPhoneConnectionChanged: (Boolean) -> Unit,
    ): Closeable? =
        if (supports(profile, HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH)) {
            GkuiBluetoothConnectionEventSource(application, onTrustedPhoneConnectionChanged)
        } else {
            null
        }
}
