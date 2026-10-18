package com.geekplay.platform.host

import android.app.Application
import com.geekplay.network.AndroidWirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.platform.android.audio.NavigationAudioAdapter
import com.geekplay.platform.android.audio.StandardAndroidNavigationAudioAdapter
import com.geekplay.platform.android.network.AndroidHeadUnitNetworkAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkAdapterFactory
import com.geekplay.recovery.ProjectionControllerMaintenanceBackend
import com.geekplay.recovery.ProjectionRecoveryBackend
import com.geekplay.recovery.ProjectionRecoveryProtocolSupportCatalog
import com.geekplay.recovery.UnavailableProjectionRecoveryBackend
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.HeadUnitProfiles
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import com.geekplay.vehicle.diagnostics.HeadUnitDiagnosticsProvider
import com.geekplay.vehicle.input.VehicleInputSource
import com.geekplay.vehicle.lighting.DaytimeRunningLightController
import com.geekplay.vehicle.navigation.NavigationGuidanceSink
import com.geekplay.vehicle.navigation.NoOpNavigationGuidanceSink
import com.geekplay.vehicle.status.VehicleStatusProfile
import com.geekplay.vehicle.status.VehicleStatusSourceFactory
import java.io.Closeable

data class HeadUnitPlatformPlan(
    val resolvedProfile: ResolvedHeadUnitProfile,
    val enabledCapabilities: Set<HeadUnitCapability>,
)

data class ProjectionPlatformPorts(
    val wirelessBluetoothFactory: WirelessBluetoothAdapterFactory,
    val networkFactory: HeadUnitNetworkAdapterFactory,
    val navigationAudioAdapter: NavigationAudioAdapter,
    val navigationGuidanceSink: NavigationGuidanceSink,
    val recoveryBackend: ProjectionRecoveryBackend,
    val controllerMaintenanceBackend: ProjectionControllerMaintenanceBackend?,
)

data class VehiclePlatformPorts(
    val diagnosticsProvider: HeadUnitDiagnosticsProvider?,
    val statusProfile: VehicleStatusProfile?,
    val statusSourceFactory: VehicleStatusSourceFactory?,
    val daytimeRunningLightController: DaytimeRunningLightController?,
    val inputSources: List<VehicleInputSource>,
)

data class HeadUnitPlatformComposition(
    val resolvedProfile: ResolvedHeadUnitProfile,
    val projection: ProjectionPlatformPorts,
    val vehicle: VehiclePlatformPorts,
)

/**
 * One explicitly registered platform family.
 *
 * [routeKeys] are indexed once by [HeadUnitPlatformRouter]. Only the selected registration may
 * perform trusted package/service verification and runtime-capability discovery.
 */
interface HeadUnitPlatformRegistration {
    val id: String
    val routeKeys: Set<HeadUnitPlatformRouteKey>

    fun verifyAndResolve(
        application: Application,
        buildIdentity: HeadUnitBuildIdentity,
    ): ResolvedHeadUnitProfile?

    fun supports(profile: HeadUnitProfile, capability: HeadUnitCapability): Boolean
    fun materialize(
        application: Application,
        plan: HeadUnitPlatformPlan,
        recoverySupports: ProjectionRecoveryProtocolSupportCatalog,
    ): HeadUnitPlatformComposition

    fun observe(
        application: Application,
        profile: HeadUnitProfile,
        onTrustedPhoneConnected: () -> Unit,
    ): Closeable? = null
}

data class ResolvedHeadUnitRegistration(
    val profile: ResolvedHeadUnitProfile,
    val registration: HeadUnitPlatformRegistration?,
)

class HeadUnitPlatformRouter(
    registrations: List<HeadUnitPlatformRegistration>,
) {
    val registrations: List<HeadUnitPlatformRegistration> = registrations.toList()
    private val registrationByRouteKey: Map<
        HeadUnitPlatformRouteKey,
        HeadUnitPlatformRegistration,
        >

    init {
        require(this.registrations.map { it.id }.distinct().size == this.registrations.size) {
            "Duplicate head-unit platform registration"
        }
        val indexed = this.registrations.flatMap { registration ->
            require(registration.routeKeys.isNotEmpty()) {
                "Head-unit platform registration ${registration.id} has no route keys"
            }
            registration.routeKeys.map { key -> key to registration }
        }
        val duplicateKeys = indexed
            .groupingBy { (key, _) -> key }
            .eachCount()
            .filterValues { count -> count > 1 }
            .keys
        require(duplicateKeys.isEmpty()) {
            "Duplicate head-unit platform route keys: $duplicateKeys"
        }
        registrationByRouteKey = indexed.toMap()
    }

    fun resolve(
        application: Application,
        buildIdentity: HeadUnitBuildIdentity = HeadUnitBuildIdentity.read(),
    ): ResolvedHeadUnitRegistration {
        val registration = buildIdentity.routeKey?.let(registrationByRouteKey::get)
            ?: return standardRegistration()
        val resolved = registration.verifyAndResolve(application, buildIdentity)
            ?: return standardRegistration()
        return ResolvedHeadUnitRegistration(
            profile = resolved,
            registration = registration,
        )
    }

    private fun standardRegistration(): ResolvedHeadUnitRegistration =
        ResolvedHeadUnitRegistration(
            ResolvedHeadUnitProfile(HeadUnitProfiles.STANDARD_ANDROID),
            null,
        )
}

fun compileHeadUnitPlatformPlan(
    resolved: ResolvedHeadUnitProfile,
    registration: HeadUnitPlatformRegistration? = null,
): HeadUnitPlatformPlan {
    resolved.requireRuntimeEvidenceDeclared()
    val profile = resolved.profile

    fun requireProvider(capability: HeadUnitCapability) {
        require(
            !resolved.declares(capability) ||
                registration?.supports(profile, capability) == true,
        ) {
            "No platform Adapter is registered for $capability on ${profile.id.value}"
        }
    }

    profile.declaredCapabilities.forEach(::requireProvider)
    require(
        !resolved.declares(HeadUnitCapability.VEHICLE_STATUS) ||
            profile.vehicleStatus != null,
    ) {
        "Vehicle-status capability requires a profile schema on ${profile.id.value}"
    }

    val enabledCapabilities = profile.declaredCapabilities.filterTo(mutableSetOf()) { capability ->
        resolved.isAvailable(capability)
    }

    return HeadUnitPlatformPlan(
        resolvedProfile = resolved,
        enabledCapabilities = enabledCapabilities,
    )
}

fun standardHeadUnitPlatformComposition(
    plan: HeadUnitPlatformPlan,
): HeadUnitPlatformComposition = HeadUnitPlatformComposition(
    resolvedProfile = plan.resolvedProfile,
    projection = ProjectionPlatformPorts(
        wirelessBluetoothFactory = AndroidWirelessBluetoothAdapterFactory,
        networkFactory = AndroidHeadUnitNetworkAdapterFactory,
        navigationAudioAdapter = StandardAndroidNavigationAudioAdapter,
        navigationGuidanceSink = NoOpNavigationGuidanceSink,
        recoveryBackend = UnavailableProjectionRecoveryBackend,
        controllerMaintenanceBackend = null,
    ),
    vehicle = VehiclePlatformPorts(
        diagnosticsProvider = null,
        statusProfile = null,
        statusSourceFactory = null,
        daytimeRunningLightController = null,
        inputSources = emptyList(),
    ),
)
