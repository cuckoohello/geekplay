package com.geekplay

import android.app.Application
import android.os.Handler
import android.os.Looper
import com.geekplay.application.ConnectionDiscoveryController
import com.geekplay.application.ProjectionApplication
import com.geekplay.configuration.HostUiId
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.ProductSettings
import com.geekplay.media.host.HostProtocolPresentationCatalog
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkAdapterFactory
import com.geekplay.platform.android.network.RetainedHeadUnitNetworkOwner
import com.geekplay.platform.byd.BydHeadUnitPlatformRegistration
import com.geekplay.platform.gkui.GkuiHeadUnitPlatformRegistration
import com.geekplay.platform.host.HeadUnitPlatformComposition
import com.geekplay.platform.host.HeadUnitPlatformRouter
import com.geekplay.platform.host.ResolvedHeadUnitRegistration
import com.geekplay.platform.host.compileHeadUnitPlatformPlan
import com.geekplay.platform.host.standardHeadUnitPlatformComposition
import com.geekplay.ui.xcertplay.XcertPlayHostUiProvider
import com.geekplay.ui.geekplay.GeekPlayHostUiProvider
import com.geekplay.ui.host.HostUiCatalog
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import com.geekplay.vehicle.diagnostics.HeadUnitDiagnosticsProvider
import com.geekplay.vehicle.input.VehicleInputSource
import java.util.concurrent.Executor
import java.util.concurrent.Executors

class ProjectionHostApplication : Application() {
    internal val protocolRegistrations = HostProtocolCatalog.registrations
    internal val protocolCatalog = HostProtocolCatalog.catalog
    internal val productIdentity = ProductIdentity(
        displayName = "GeekPlay",
        hostName = "geekplay",
    )
    private val headUnitPlatformRouter = HeadUnitPlatformRouter(
        listOf(
            BydHeadUnitPlatformRegistration,
            GkuiHeadUnitPlatformRegistration,
        ),
    )
    private val activeVehicleInputSources = mutableListOf<VehicleInputSource>()
    private var platformConnectionObservation: java.io.Closeable? = null
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val resolvedHeadUnitRegistration: ResolvedHeadUnitRegistration by lazy {
        headUnitPlatformRouter.resolve(this)
    }
    internal val resolvedHeadUnitProfile: ResolvedHeadUnitProfile by lazy {
        resolvedHeadUnitRegistration.profile
    }
    internal val productSettingsDefaults: ProductSettings by lazy {
        compileHeadUnitProductSettingsDefaults(
            profile = resolvedHeadUnitProfile.profile,
            projection = protocolRegistrations.freshInstallProjection(),
            hostUi = hostUiCatalog.freshInstallId,
        )
    }
    internal val productSettingsStore: ProductSettingsPersistence by lazy {
        AndroidProductSettingsStore(
            context = this,
            defaults = productSettingsDefaults,
            accepts = { settings ->
                isRegisteredProductSettings(
                    settings = settings,
                    protocols = protocolCatalog,
                    hostUis = hostUiCatalog,
                )
            },
        )
    }
    internal val protocolSettingsDefaults by lazy {
        protocolRegistrations.freshInstallProtocolSettings(
            profile = resolvedHeadUnitProfile.profile,
            productIdentity = productIdentity,
        )
    }
    internal val protocolSettingsStore: ProtocolSettingsPersistence by lazy {
        AndroidProtocolSettingsStore(
            context = this,
            registrations = protocolRegistrations.settingsRegistrations,
        )
    }
    private val protocolRecoverySupports by lazy {
        protocolRegistrations.recoverySupportCatalog(applicationContext)
    }
    private val headUnitPlatform: HeadUnitPlatformComposition by lazy {
        resolvedHeadUnitRegistration.registration?.materialize(
            this,
            compileHeadUnitPlatformPlan(
                resolvedHeadUnitProfile,
                resolvedHeadUnitRegistration.registration,
            ),
            protocolRecoverySupports,
        ) ?: standardHeadUnitPlatformComposition(
            compileHeadUnitPlatformPlan(resolvedHeadUnitProfile),
        )
    }
    internal val wirelessBluetoothFactory: WirelessBluetoothAdapterFactory by lazy {
        headUnitPlatform.projection.wirelessBluetoothFactory
    }
    internal val headUnitNetworkFactory: HeadUnitNetworkAdapterFactory by lazy {
        headUnitPlatform.projection.networkFactory
    }
    internal val headUnitDiagnosticsProvider: HeadUnitDiagnosticsProvider?
        get() = headUnitPlatform.vehicle.diagnosticsProvider
    internal val projectionControllerMaintenanceCoordinator by lazy {
        ProjectionControllerMaintenanceCoordinator(
            backend = headUnitPlatform.projection.controllerMaintenanceBackend,
            worker = Executors.newSingleThreadExecutor { task ->
                Thread(task, "projection-controller-maintenance").apply { isDaemon = true }
            },
            callbackExecutor = { task -> mainHandler.post(task) },
        )
    }
    internal val headUnitDiagnosticsCoordinator by lazy {
        HeadUnitDiagnosticsCoordinator(
            provider = headUnitDiagnosticsProvider,
            worker = Executors.newSingleThreadExecutor { task ->
                Thread(task, "head-unit-diagnostics").apply { isDaemon = true }
            },
            callbackExecutor = { task -> mainHandler.post(task) },
        )
    }
    private val daytimeRunningLightCoordinatorDelegate = lazy {
        DaytimeRunningLightCoordinator.create(
            controller = headUnitPlatform.vehicle.daytimeRunningLightController,
            callbackExecutor = { task -> mainHandler.post(task) },
        )
    }
    internal val daytimeRunningLightCoordinator: DaytimeRunningLightCoordinator
        get() = daytimeRunningLightCoordinatorDelegate.value
    private val connectionDiscoveryWorkerDelegate = lazy {
        Executors.newSingleThreadExecutor { task ->
            Thread(task, "projection-device-discovery").apply { isDaemon = true }
        }
    }
    private val connectionDiscoveryControllerDelegate = lazy {
        ConnectionDiscoveryController(
            providers = protocolRegistrations.createDiscoveryProviders(
                context = this,
                bluetoothFactory = wirelessBluetoothFactory,
            ),
            worker = connectionDiscoveryWorkerDelegate.value,
            callbackExecutor = Executor { task -> mainHandler.post(task) },
        )
    }
    internal val connectionDiscoveryController: ConnectionDiscoveryController
        get() = connectionDiscoveryControllerDelegate.value
    internal val hostConnectionCommandController by lazy {
        HostConnectionCommandController(
            discovery = connectionDiscoveryController,
            registrations = protocolRegistrations,
            availableNetworkModes = protocolRegistrations::availableNetworkModes,
        )
    }
    internal val hostSettingsCommandController by lazy {
        HostSettingsCommandController(
            registrations = protocolRegistrations,
            availableNetworkModes = protocolRegistrations::availableNetworkModes,
        )
    }
    internal val hostProtocolPresentationCatalog = HostProtocolPresentationCatalog(
        protocolRegistrations.integrations.map { it.protocolId },
    )
    internal val hostUiCatalog = HostUiCatalog(
        providers = listOf(
            GeekPlayHostUiProvider,
            XcertPlayHostUiProvider,
        ),
    )
    internal val wirelessProjectionAutoStartCoordinator by lazy {
        WirelessProjectionAutoStartCoordinator(
            context = this,
            projectionApplication = projectionApplication,
            settings = productSettingsStore::load,
            registrations = protocolRegistrations,
            bluetoothFactory = wirelessBluetoothFactory,
            worker = Executors.newSingleThreadExecutor { task ->
                Thread(task, "projection-auto-start").apply { isDaemon = true }
            },
        )
    }

    internal fun hostComposition(): HostComposition = HostComposition(
        productIdentity = productIdentity,
        projectionApplication = projectionApplication,
        productSettingsStore = productSettingsStore,
        protocolSettingsStore = protocolSettingsStore,
        protocolSettingsDefaults = protocolSettingsDefaults,
        connectionDiscoveryController = connectionDiscoveryController,
        hostProtocolPresentationCatalog = hostProtocolPresentationCatalog,
        hostUiCatalog = hostUiCatalog,
        protocolRegistrations = protocolRegistrations,
        protocolCatalog = protocolCatalog,
        daytimeRunningLightCoordinator = daytimeRunningLightCoordinator,
        projectionControllerMaintenanceCoordinator =
            projectionControllerMaintenanceCoordinator,
        headUnitDiagnosticsCoordinator = headUnitDiagnosticsCoordinator,
        connectionCommandController = hostConnectionCommandController,
        settingsCommandController = hostSettingsCommandController,
        headUnitNetworkFactory = headUnitNetworkFactory,
        wirelessBluetoothFactory = wirelessBluetoothFactory,
    )

    val projectionApplication: ProjectionApplication by lazy {
        val networkOwner = RetainedHeadUnitNetworkOwner(
            headUnitNetworkFactory.create(this),
        )
        val runtimeCatalog = protocolRegistrations.runtimeCatalog(
            HostProtocolRuntimeEnvironment(
                context = applicationContext,
                platform = headUnitPlatform,
                retainedNetworkOwner = networkOwner,
            ),
        )
        ProjectionApplication(
            runtimeCatalog = runtimeCatalog,
            recoveryBackend = headUnitPlatform.projection.recoveryBackend,
            releaseIdleProjectionResources = networkOwner::releaseRetained,
        ).also { application ->
            application.resumePendingRecovery()
        }
    }

    override fun onCreate() {
        super.onCreate()
        platformConnectionObservation =
            resolvedHeadUnitRegistration.registration?.observe(
                this,
                resolvedHeadUnitProfile.profile,
                wirelessProjectionAutoStartCoordinator::onTrustedBluetoothConnected,
            )
        headUnitPlatform.vehicle.inputSources.forEach { source ->
            if (source.start(projectionApplication)) {
                activeVehicleInputSources += source
            } else {
                source.close()
            }
        }
    }

    override fun onTerminate() {
        platformConnectionObservation?.close()
        platformConnectionObservation = null
        if (daytimeRunningLightCoordinatorDelegate.isInitialized()) {
            daytimeRunningLightCoordinator.close()
        }
        activeVehicleInputSources.forEach(VehicleInputSource::close)
        activeVehicleInputSources.clear()
        if (connectionDiscoveryControllerDelegate.isInitialized()) {
            connectionDiscoveryController.close()
        }
        if (connectionDiscoveryWorkerDelegate.isInitialized()) {
            connectionDiscoveryWorkerDelegate.value.shutdownNow()
        }
        super.onTerminate()
    }
}
