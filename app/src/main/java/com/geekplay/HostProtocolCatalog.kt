package com.geekplay

import android.content.Context
import com.geekplay.application.ConnectionDiscoveryProvider
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.configuration.ProtocolSettingsRegistration
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.network.WirelessBluetoothEndpoint
import com.geekplay.platform.android.network.RetainedHeadUnitNetworkOwner
import com.geekplay.platform.host.HeadUnitPlatformComposition
import com.geekplay.projection.ConnectionMethodDescriptor
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolCatalog
import com.geekplay.projection.ProtocolDescriptor
import com.geekplay.projection.ProtocolId
import com.geekplay.ui.host.HostConnectionCapability
import com.geekplay.ui.host.HostConnectionSetupAction
import com.geekplay.ui.host.HostWiredConnectionSettings
import com.geekplay.ui.host.HostProtocolSettingsContribution
import com.geekplay.ui.host.HostProtocolSettingsContributionCatalog
import com.geekplay.ui.host.R as HostUiR
import com.geekplay.projection.runtime.ProjectionRuntimeCatalog
import com.geekplay.projection.runtime.ProjectionRuntimeRegistration
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.maintenance.ProjectionControllerProtocolSupport
import com.geekplay.maintenance.ProjectionControllerProtocolSupportCatalog
import com.geekplay.vehicle.HeadUnitProfile
import java.util.Collections

internal data class HostMethodAvailability(
    val available: Boolean,
    val reason: String? = null,
) {
    init {
        require(
            if (available) {
                reason == null
            } else {
                !reason.isNullOrBlank()
            },
        ) {
            "Available methods must not have a reason; unavailable methods require one"
        }
    }
}

internal data class HostConnectionPreferences(
    val projection: ProjectionSettings,
    val network: ProjectionNetworkSettings,
)

internal data class HostUsbInterfaceIdentity(
    val classCode: Int,
    val subclassCode: Int = 0,
    val protocolCode: Int = 0,
)

internal data class HostUsbDeviceIdentity(
    val vendorId: Int,
    val productId: Int,
    val interfaces: List<HostUsbInterfaceIdentity>,
)

internal interface HostWirelessAutoStartPolicy {
    val protocolId: ProtocolId
    val method: ConnectionMethodKey
    val bluetoothEndpoint: WirelessBluetoothEndpoint
    val startOnHostOpen: Boolean get() = false

    fun selectDevice(context: Context, bluetoothAddress: String)
    fun selectedAddress(context: Context): String?
    fun deviceListDescription(context: Context): String =
        context.getString(HostUiR.string.host_settings_auto_devices_description)
    fun emptyListDescription(context: Context): String =
        context.getString(HostUiR.string.host_settings_auto_devices_empty_description)
}

internal data class HostProtocolRuntimeEnvironment(
    val context: Context,
    val platform: HeadUnitPlatformComposition,
    val retainedNetworkOwner: RetainedHeadUnitNetworkOwner,
    val locationSource: com.geekplay.vehicle.location.VehicleLocationSource? = null,
    val locationReportingObserver: (() -> com.geekplay.vehicle.location.LocationReportingObserver)? = null,
    val onWirelessSessionEstablished: (ConnectionMethodKey, String, String?) -> Unit = { _, _, _ -> },
)

/**
 * One protocol-owned process runtime registration factory.
 *
 * The application supplies composed platform ports and the shared physical-network owner. The
 * protocol vertical remains responsible for constructing its typed session registration.
 */
internal interface HostProtocolRuntimeFactory {
    val protocolId: ProtocolId

    fun createRegistration(
        environment: HostProtocolRuntimeEnvironment,
    ): ProjectionRuntimeRegistration
}

internal interface HostProtocolMaintenanceSupportFactory {
    val protocolId: ProtocolId

    fun create(context: Context): ProjectionControllerProtocolSupport
}

internal interface HostProtocolRegistration {
    val protocolId: ProtocolId
        get() = descriptor.id
    val descriptor: ProtocolDescriptor

    fun createCoordinator(activity: ProjectionHostActivity): HostProtocolCoordinator

    fun createDiscoveryProviders(
        context: Context,
        bluetoothFactory: WirelessBluetoothAdapterFactory,
    ): List<ConnectionDiscoveryProvider> = emptyList()

    fun usbMethod(device: HostUsbDeviceIdentity): ConnectionMethodId? = null

    fun protocolDisplayName(context: Context): String = descriptor.id.value.toDisplayName()

    fun methodDisplayName(context: Context, method: ConnectionMethodId): String =
        method.value.toDisplayName()

    fun networkModes(method: ConnectionMethodId): Set<WirelessHotspotMode> = emptySet()

    fun setupAction(method: ConnectionMethodId): HostConnectionSetupAction? = null

    fun availability(
        context: Context,
        method: ConnectionMethodDescriptor,
        settings: ProductSettings,
        wiredDisabledReason: String,
        wirelessDisabledReason: String,
        runtimeEvidence: Map<ConnectionMethodKey, HostMethodAvailability>,
        networkPolicy: HostNetworkPolicy,
    ): HostMethodAvailability {
        val key = ConnectionMethodKey(descriptor.id, method.id)
        if (!settings.projection.isProtocolEnabled(descriptor.id)) {
            return HostMethodAvailability(
                available = false,
                reason =
                    if (method.kind == ConnectionMethodKind.USB) {
                        wiredDisabledReason
                    } else {
                        wirelessDisabledReason
                    },
            )
        }
        if (!settings.projection.isMethodEnabled(key)) {
            return HostMethodAvailability(
                available = false,
                reason =
                    if (method.kind == ConnectionMethodKind.USB) {
                        wiredDisabledReason
                    } else {
                        wirelessDisabledReason
                    },
            )
        }
        runtimeEvidence[key]?.let { return it }
        if (method.kind == ConnectionMethodKind.WIRELESS) {
            val error = networkPolicy.validationError(settings.networkFor(key))
            if (error != null) return HostMethodAvailability(false, ManualHotspotErrorPresenter(context).present(error))
        }
        return HostMethodAvailability(available = true)
    }

    fun capabilities(
        context: Context,
        settings: ProductSettings,
        wiredDisabledReason: String,
        wirelessDisabledReason: String,
        runtimeEvidence: Map<ConnectionMethodKey, HostMethodAvailability> = emptyMap(),
        networkPolicy: HostNetworkPolicy = HostNetworkPolicy(),
    ): List<HostConnectionCapability> =
        descriptor.methods.map { method ->
            val key = ConnectionMethodKey(descriptor.id, method.id)
            val runtime = availability(
                context,
                method,
                settings,
                wiredDisabledReason,
                wirelessDisabledReason,
                runtimeEvidence,
                networkPolicy,
            )
            val protocolName = protocolDisplayName(context)
            val methodName = methodDisplayName(context, method.id)
            HostConnectionCapability(
                kind = method.kind,
                available = runtime.available,
                unavailableReason = runtime.reason.takeUnless { runtime.available },
                methodKey = key,
                initiation = method.initiation,
                protocolDisplayName = protocolName,
                methodDisplayName = methodName,
                connectionDisplayName = connectionDisplayName(context, method),
                wiredSettings =
                    if (method.kind == ConnectionMethodKind.USB) {
                        HostWiredConnectionSettings(
                            title = wiredSettingsTitle(context),
                            description = wiredSettingsDescription(context),
                        )
                    } else {
                        null
                    },
                connectionHelp = connectionHelp(context, method),
                networkModes = networkModes(method.id),
                setupAction = setupAction(method.id),
            )
        }

    fun connectionDisplayName(
        context: Context,
        method: ConnectionMethodDescriptor,
    ): String = "${protocolDisplayName(context)} · ${methodDisplayName(context, method.id)}"

    fun wiredSettingsTitle(context: Context): String =
        context.getString(
            HostUiR.string.host_settings_wired_protocol,
            protocolDisplayName(context),
        )

    fun wiredSettingsDescription(context: Context): String =
        context.getString(
            HostUiR.string.host_settings_wired_protocol_description,
            protocolDisplayName(context),
        )

    fun connectionHelp(
        context: Context,
        method: ConnectionMethodDescriptor,
    ): String = context.getString(HostUiR.string.host_ui_connection_help)

    fun selectMethod(
        method: ConnectionMethodId,
        current: HostConnectionPreferences,
        availableHotspotModes: List<WirelessHotspotMode>,
    ): HostConnectionPreferences? =
        current.copy(
            projection = current.projection.withMethod(
                ConnectionMethodKey(descriptor.id, method),
            ),
        )
}

/**
 * One complete host integration for a projection protocol.
 *
 * The aggregate is deliberately explicit. Optional features are named by their product role rather
 * than hidden in a heterogeneous facet bag, so adding a protocol cannot silently omit the host
 * lifecycle owner or accidentally register two implementations of the same role.
 */
internal class HostProtocolIntegration(
    val host: HostProtocolRegistration,
    val runtime: HostProtocolRuntimeFactory,
    val freshInstallMethod: ConnectionMethodId =
        requireNotNull(host.descriptor.methods.singleOrNull()?.id) {
            "Protocols with multiple methods must declare a fresh-install method"
        },
    val freshInstallDefault: Boolean = false,
    val autoStart: HostWirelessAutoStartPolicy? = null,
    val maintenance: HostProtocolMaintenanceSupportFactory? = null,
    val settings: ProtocolSettingsRegistration<*>? = null,
    val settingsUi: HostProtocolSettingsContribution? = null,
) {
    val protocolId: ProtocolId
        get() = host.protocolId
    val descriptor: ProtocolDescriptor
        get() = host.descriptor

    init {
        listOfNotNull(
            runtime.protocolId,
            autoStart?.protocolId,
            maintenance?.protocolId,
            settings?.protocolId,
            settingsUi?.protocolId,
        ).forEach { owner ->
            require(owner == protocolId) {
                "Protocol integration component does not match ${protocolId.value}"
            }
        }
        require(settingsUi == null || settings != null) {
            "A protocol settings UI requires one typed settings owner"
        }
        require(descriptor.methods.any { it.id == freshInstallMethod }) {
            "Fresh-install method is not registered by ${protocolId.value}"
        }
        require(autoStart == null || descriptor.methods.any { method ->
            ConnectionMethodKey(protocolId, method.id) == autoStart.method
        }) {
            "Auto-start method is not registered by ${protocolId.value}"
        }
    }
}

private fun String.toDisplayName(): String =
    split('-').joinToString(" ") { token ->
        token.replaceFirstChar { character -> character.uppercase() }
    }

internal class HostProtocolRegistrationCatalog(
    integrations: List<HostProtocolIntegration>,
) {
    val integrations: List<HostProtocolIntegration> =
        Collections.unmodifiableList(ArrayList(integrations))
    private val integrationsById = this.integrations.associateBy(HostProtocolIntegration::protocolId)
    val registrations: List<HostProtocolRegistration> =
        Collections.unmodifiableList(
            this.integrations.map(HostProtocolIntegration::host),
        )
    val catalog = ProtocolCatalog(this.integrations.map(HostProtocolIntegration::descriptor))
    val settingsContributions = HostProtocolSettingsContributionCatalog(
        this.integrations.mapNotNull(HostProtocolIntegration::settingsUi),
    )
    val settingsRegistrations =
        Collections.unmodifiableList(
            this.integrations.mapNotNull(HostProtocolIntegration::settings),
        )

    private val freshInstallProtocolId: ProtocolId?

    init {
        require(integrationsById.size == this.integrations.size) {
            "Duplicate host protocol integration"
        }
        require(
            settingsRegistrations.map { it.protocolId }.distinct().size ==
                settingsRegistrations.size,
        ) {
            "A protocol can own only one settings registration"
        }
        val freshInstallDefaults =
            this.integrations.filter(HostProtocolIntegration::freshInstallDefault)
        require(freshInstallDefaults.size <= 1) {
            "Multiple protocols are marked as the fresh-install default"
        }
        freshInstallProtocolId = freshInstallDefaults.singleOrNull()?.protocolId
    }

    fun capabilities(
        context: Context,
        settings: ProductSettings,
        wiredDisabledReason: String,
        wirelessDisabledReason: String,
        runtimeEvidence: Map<ConnectionMethodKey, HostMethodAvailability> = emptyMap(),
        networkPolicy: HostNetworkPolicy = HostNetworkPolicy(),
    ): List<HostConnectionCapability> =
        registrations.flatMap {
            it.capabilities(
                context = context,
                settings = settings,
                wiredDisabledReason = wiredDisabledReason,
                wirelessDisabledReason = wirelessDisabledReason,
                runtimeEvidence = runtimeEvidence,
                networkPolicy = networkPolicy,
            )
        }

    fun createDiscoveryProviders(
        context: Context,
        bluetoothFactory: WirelessBluetoothAdapterFactory,
    ): List<ConnectionDiscoveryProvider> =
        registrations.flatMap { registration ->
            registration.createDiscoveryProviders(context, bluetoothFactory).also { providers ->
                require(providers.all { provider ->
                    provider.method.protocol == registration.protocolId &&
                        registration.descriptor.methods.any {
                            it.id == provider.method.method
                        }
                }) {
                    "Discovery provider is not declared by ${registration.protocolId.value}"
                }
            }
        }.also { providers ->
            require(providers.map(ConnectionDiscoveryProvider::method).distinct().size ==
                providers.size) {
                "Duplicate connection discovery provider"
            }
        }

    fun registration(protocolId: ProtocolId): HostProtocolRegistration? =
        integrationsById[protocolId]?.host

    fun runtimeCatalog(
        environment: HostProtocolRuntimeEnvironment,
    ): ProjectionRuntimeCatalog =
        ProjectionRuntimeCatalog(
            integrations.map { integration ->
                integration.runtime.createRegistration(environment).also { registration ->
                    require(registration.protocolId == integration.protocolId) {
                        "Runtime registration does not match ${integration.protocolId.value}"
                    }
                }
            },
        )

    fun maintenanceSupportCatalog(
        context: Context,
    ): ProjectionControllerProtocolSupportCatalog =
        ProjectionControllerProtocolSupportCatalog(
            integrations.mapNotNull { integration ->
                integration.maintenance?.create(context)?.also { support ->
                    require(support.protocolId == integration.protocolId) {
                        "Maintenance support does not match ${integration.protocolId.value}"
                    }
                }
            },
        )

    fun freshInstallProjection(): ProjectionSettings {
        val selectedProtocol = requireNotNull(freshInstallProtocolId) {
            "A protocol catalog requires exactly one fresh-install default"
        }
        return ProjectionSettings(
            selectedProtocol = selectedProtocol,
            selectedMethodByProtocol = integrations.associate { integration ->
                integration.protocolId to integration.freshInstallMethod
            },
        )
    }

    fun freshInstallProtocolSettings(
        profile: HeadUnitProfile,
        productIdentity: ProductIdentity,
    ): ProtocolSettingsSnapshot =
        settingsRegistrations.fold(ProtocolSettingsSnapshot.EMPTY) { snapshot, registration ->
            registration.addFreshInstallDefaults(
                profile = profile,
                productIdentity = productIdentity,
                snapshot = snapshot,
            )
        }

    fun methodKind(
        projection: ProjectionSettings,
        protocol: ProtocolId,
    ): ConnectionMethodKind =
        requireNotNull(catalog.method(projection.methodKeyFor(protocol))) {
            "Configured method is not registered for ${protocol.value}"
        }.kind

    fun launchTarget(
        protocol: ProtocolId,
        projection: ProjectionSettings,
        trigger: ProjectionLaunchTrigger,
    ): ProjectionLaunchTarget? {
        val methodKey = projection.methodKeyOrNull(protocol) ?: return null
        if (
            catalog.method(methodKey) == null ||
            (!projection.isMethodEnabled(methodKey) && trigger != ProjectionLaunchTrigger.USER_OPEN)
        ) {
            return null
        }
        return ProjectionLaunchTarget(methodKey = methodKey, trigger = trigger)
    }

    fun usbTarget(
        projection: ProjectionSettings,
        device: HostUsbDeviceIdentity,
    ): ProjectionLaunchTarget? {
        val registration = integrationsById[projection.selectedProtocol]?.host ?: return null
        val method = registration.usbMethod(device) ?: return null
        val key = ConnectionMethodKey(registration.protocolId, method)
        if (
            registration.descriptor.methods.none { it.id == method } ||
            !projection.isMethodEnabled(key)
        ) {
            return null
        }
        return ProjectionLaunchTarget(key, ProjectionLaunchTrigger.USB_ATTACH)
    }

    fun wirelessAutoStartPolicy(
        method: ConnectionMethodKey,
    ): HostWirelessAutoStartPolicy? =
        integrationsById[method.protocol]?.autoStart
            ?.takeIf { it.method == method }

    fun wirelessAutoStartPolicies(): List<HostWirelessAutoStartPolicy> =
        integrationsById.values.mapNotNull { it.autoStart }

    fun selectMethod(
        method: ConnectionMethodKey,
        current: HostConnectionPreferences,
        availableHotspotModes: List<WirelessHotspotMode>,
    ): HostConnectionPreferences? {
        val registration = registrations.firstOrNull {
            it.descriptor.id == method.protocol
        } ?: return null
        if (registration.descriptor.methods.none { it.id == method.method }) return null
        return registration.selectMethod(
            method = method.method,
            current = current,
            availableHotspotModes = availableHotspotModes,
        )
    }
}

internal object HostProtocolCatalog {
    val integrations: List<HostProtocolIntegration> = Collections.unmodifiableList(
        listOf(
            carPlayHostProtocolIntegration(),
            carLifeHostProtocolIntegration(),
        ),
    )
    val registrations = HostProtocolRegistrationCatalog(integrations)
    val catalog: ProtocolCatalog
        get() = registrations.catalog
}
