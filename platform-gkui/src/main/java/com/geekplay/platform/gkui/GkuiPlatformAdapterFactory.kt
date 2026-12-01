package com.geekplay.platform.gkui

import android.content.Context
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.platform.android.audio.NavigationAudioAdapter
import com.geekplay.platform.android.navigation.AmapStandardBroadcastNavigationGuidanceSink
import com.geekplay.platform.android.network.HeadUnitNetworkAdapterFactory
import com.geekplay.platform.gkui.input.E01CenterKeyInputSource
import com.geekplay.platform.gkui.input.GeelyVoiceInputSource
import com.geekplay.recovery.ProjectionControllerMaintenanceBackend
import com.geekplay.recovery.ProjectionRecoveryBackend
import com.geekplay.recovery.ProjectionRecoveryProtocolSupportCatalog
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import com.geekplay.vehicle.diagnostics.HeadUnitDiagnosticsProvider
import com.geekplay.vehicle.input.VehicleInputSource
import com.geekplay.vehicle.lighting.DaytimeRunningLightController
import com.geekplay.vehicle.navigation.NavigationGuidanceSink
import com.geekplay.vehicle.status.VehicleStatusProfile
import com.geekplay.vehicle.status.VehicleStatusSourceFactory

/**
 * Explicit GKUI platform composition. Vendor implementations stay inside this module; callers
 * receive only public semantic interfaces.
 */
data class GkuiPlatformAdapters(
    val wirelessBluetoothFactory: WirelessBluetoothAdapterFactory?,
    val networkFactory: HeadUnitNetworkAdapterFactory?,
    val navigationAudioAdapter: NavigationAudioAdapter?,
    val navigationGuidanceSink: NavigationGuidanceSink?,
    val diagnosticsProvider: HeadUnitDiagnosticsProvider?,
    val vehicleStatusProfile: VehicleStatusProfile?,
    val vehicleStatusSourceFactory: VehicleStatusSourceFactory?,
    val daytimeRunningLightController: DaytimeRunningLightController?,
    val recoveryBackend: ProjectionRecoveryBackend?,
    val projectionControllerMaintenanceBackend: ProjectionControllerMaintenanceBackend?,
    val vehicleInputSources: List<VehicleInputSource>,
)

object GkuiPlatformAdapterFactory {
    fun create(
        context: Context,
        resolved: ResolvedHeadUnitProfile,
        enabledCapabilities: Set<HeadUnitCapability>,
        recoverySupports: ProjectionRecoveryProtocolSupportCatalog =
            ProjectionRecoveryProtocolSupportCatalog.EMPTY,
    ): GkuiPlatformAdapters {
        val profile = resolved.profile
        require(GkuiHeadUnitProfiles.owns(profile)) {
            "GKUI adapters cannot materialize ${profile.id.value}"
        }
        require(enabledCapabilities.all(profile.declaredCapabilities::contains)) {
            "GKUI adapter plan contains undeclared capabilities"
        }

        val recovery = if (
            HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_RECOVERY in enabledCapabilities
        ) {
            E01GocRecoveryBackendFactory.create(
                context = context,
                protocolSupports = recoverySupports,
            )
        } else {
            null
        }
        return GkuiPlatformAdapters(
            wirelessBluetoothFactory =
                GkuiWirelessBluetoothAdapterFactory.takeIf {
                    HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH in enabledCapabilities
                },
            networkFactory =
                GkuiHeadUnitNetworkAdapterFactory.takeIf {
                    HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL in enabledCapabilities
                },
            navigationAudioAdapter =
                if (HeadUnitCapability.OEM_NAVIGATION_MIXING in enabledCapabilities) {
                    GkuiNavigationAudioAdapter(context)
                } else {
                    null
                },
            navigationGuidanceSink =
                AmapStandardBroadcastNavigationGuidanceSink(context),
            diagnosticsProvider =
                E01ReadOnlyDiagnosticsProvider.takeIf {
                    HeadUnitCapability.READ_ONLY_PLATFORM_DIAGNOSTICS in
                        enabledCapabilities
                },
            vehicleStatusProfile =
                profile.vehicleStatus.takeIf {
                    HeadUnitCapability.VEHICLE_STATUS in enabledCapabilities
                },
            vehicleStatusSourceFactory =
                E01VehicleStatusSourceFactory.takeIf {
                    HeadUnitCapability.VEHICLE_STATUS in enabledCapabilities
                },
            daytimeRunningLightController =
                if (
                    HeadUnitCapability.DAYTIME_RUNNING_LIGHT_CONTROL in
                    enabledCapabilities
                ) {
                    E01DaytimeRunningLightController()
                } else {
                    null
                },
            recoveryBackend = recovery?.recoveryBackend,
            projectionControllerMaintenanceBackend = recovery?.maintenanceBackend,
            vehicleInputSources = buildList {
                if (
                    HeadUnitCapability.CENTER_CONSOLE_MEDIA_INPUT in
                    enabledCapabilities
                ) {
                    add(E01CenterKeyInputSource(context))
                }
                if (HeadUnitCapability.OEM_VOICE_INPUT in enabledCapabilities) {
                    add(GeelyVoiceInputSource(context))
                }
            },
        )
    }
}
