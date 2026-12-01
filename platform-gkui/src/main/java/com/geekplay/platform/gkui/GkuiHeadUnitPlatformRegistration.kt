package com.geekplay.platform.gkui

import android.app.Application
import com.geekplay.network.AndroidWirelessBluetoothAdapterFactory
import com.geekplay.platform.android.audio.StandardAndroidNavigationAudioAdapter
import com.geekplay.platform.android.network.AndroidHeadUnitNetworkAdapterFactory
import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.platform.host.HeadUnitPlatformComposition
import com.geekplay.platform.host.HeadUnitPlatformPlan
import com.geekplay.platform.host.HeadUnitPlatformRegistration
import com.geekplay.platform.host.HeadUnitPlatformRouteKey
import com.geekplay.platform.host.ProjectionPlatformPorts
import com.geekplay.platform.host.VehiclePlatformPorts
import com.geekplay.recovery.UnavailableProjectionRecoveryBackend
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import com.geekplay.vehicle.navigation.NoOpNavigationGuidanceSink
import java.io.Closeable

object GkuiHeadUnitPlatformRegistration : HeadUnitPlatformRegistration {
    override val id: String = "gkui"
    override val routeKeys: Set<HeadUnitPlatformRouteKey> = setOf(
        HeadUnitPlatformRouteKey.require(
            brand = "NEUSOFT",
            fingerprintNamespace = "NEUSOFT",
        ),
    )

    override fun verifyAndResolve(
        application: Application,
        buildIdentity: HeadUnitBuildIdentity,
    ): ResolvedHeadUnitProfile? =
        GkuiHeadUnitResolver.verifyAndResolve(application, buildIdentity)

    override fun supports(
        profile: HeadUnitProfile,
        capability: HeadUnitCapability,
    ): Boolean {
        if (!GkuiHeadUnitProfiles.owns(profile)) return false
        val shared = GkuiHeadUnitProfiles.supportsSharedGkuiAdapters(profile)
        val ge13 = GkuiHeadUnitProfiles.supportsGe13Adapters(profile)
        val e01 = profile == GkuiHeadUnitProfiles.GEELY_E01
        return when (capability) {
            HeadUnitCapability.OEM_VOICE_INPUT -> true
            HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
            HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL,
            -> shared
            HeadUnitCapability.OEM_NAVIGATION_MIXING,
            -> ge13
            HeadUnitCapability.READ_ONLY_PLATFORM_DIAGNOSTICS,
            HeadUnitCapability.CENTER_CONSOLE_MEDIA_INPUT,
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
                wirelessBluetoothFactory =
                    adapters.wirelessBluetoothFactory
                        ?: AndroidWirelessBluetoothAdapterFactory,
                networkFactory =
                    adapters.networkFactory
                        ?: AndroidHeadUnitNetworkAdapterFactory,
                navigationAudioAdapter =
                    adapters.navigationAudioAdapter
                        ?: StandardAndroidNavigationAudioAdapter,
                navigationGuidanceSink =
                    adapters.navigationGuidanceSink
                        ?: NoOpNavigationGuidanceSink,
                recoveryBackend =
                    adapters.recoveryBackend ?: UnavailableProjectionRecoveryBackend,
                controllerMaintenanceBackend =
                    adapters.projectionControllerMaintenanceBackend,
            ),
            vehicle = VehiclePlatformPorts(
                diagnosticsProvider = adapters.diagnosticsProvider,
                statusProfile = adapters.vehicleStatusProfile,
                statusSourceFactory = adapters.vehicleStatusSourceFactory,
                daytimeRunningLightController = adapters.daytimeRunningLightController,
                inputSources = adapters.vehicleInputSources,
            ),
        )
    }

    override fun observe(
        application: Application,
        profile: HeadUnitProfile,
        onTrustedPhoneConnected: () -> Unit,
    ): Closeable? =
        if (supports(profile, HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH)) {
            GkuiBluetoothConnectionEventSource(application, onTrustedPhoneConnected)
        } else {
            null
        }
}
