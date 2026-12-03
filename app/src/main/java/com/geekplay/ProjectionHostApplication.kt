package com.geekplay

import android.app.Application
import android.os.Handler
import android.os.Looper
import com.geekplay.application.ConnectionDiscoveryController
import com.geekplay.application.ProjectionApplication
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
import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.platform.host.ResolvedHeadUnitRegistration
import com.geekplay.platform.host.compileHeadUnitPlatformPlan
import com.geekplay.platform.host.standardHeadUnitPlatformComposition
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import com.geekplay.vehicle.input.VehicleInputSink
import com.geekplay.vehicle.input.VehicleInputSource
import com.geekplay.vehicle.input.isVoiceActivation
import com.geekplay.vehicle.profiles.ShippedHeadUnitProfiles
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
        registrations = listOf(
            BydHeadUnitPlatformRegistration,
            GkuiHeadUnitPlatformRegistration,
        ),
        profileFor = ShippedHeadUnitProfiles::profileFor,
    )
    internal var foregroundHost: ProjectionHostActivity? = null
    private val activeVehicleInputSources = mutableListOf<VehicleInputSource>()
    private var platformConnectionObservation: java.io.Closeable? = null
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val resolvedHeadUnitRegistration: ResolvedHeadUnitRegistration by lazy {
        headUnitPlatformRouter.resolve(this, headUnitBuildIdentity)
    }
    internal val headUnitBuildIdentity by lazy { HeadUnitBuildIdentity.read() }
    internal val vehicleLocationSource by lazy { com.geekplay.platform.android.location.AndroidVehicleLocationSource(this) }
    internal val locationSharing = LocationSharingState()
    internal val resolvedHeadUnitProfile: ResolvedHeadUnitProfile by lazy {
        resolvedHeadUnitRegistration.profile
    }
    internal val productSettingsDefaults: ProductSettings by lazy {
        compileHeadUnitProductSettingsDefaults(
            profile = resolvedHeadUnitProfile.profile,
            projection = protocolRegistrations.freshInstallProjection(),
        )
    }
    internal val protocolSettingsDefaults by lazy {
        protocolRegistrations.freshInstallProtocolSettings(
            profile = resolvedHeadUnitProfile.profile,
            productIdentity = productIdentity,
        )
    }
    internal val settingsStore by lazy {
        AndroidSettingsStore(
            this,
            com.geekplay.configuration.SettingsDocument(productSettingsDefaults, protocolSettingsDefaults),
            protocolRegistrations.settingsRegistrations,
        ) { document ->
            document.copy(product = repairRegisteredProductSettings(
                document.product, productSettingsDefaults, protocolCatalog,
            ))
        }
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
    private val networkPolicy by lazy { HostNetworkPolicy(headUnitPlatform.projection.headUnitHotspotMode) }
    internal val headUnitNetworkFactory: HeadUnitNetworkAdapterFactory by lazy {
        headUnitPlatform.projection.networkFactory
    }
    internal val projectionControllerMaintenanceCoordinator by lazy {
        ProjectionControllerMaintenanceCoordinator(
            backend = headUnitPlatform.projection.controllerMaintenanceBackend,
            worker = Executors.newSingleThreadExecutor { task ->
                Thread(task, "projection-controller-maintenance").apply { isDaemon = true }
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
            availableNetworkModes = { networkPolicy.availableModes },
        )
    }
    internal val hostSettingsCommandController by lazy {
        HostSettingsCommandController(
            registrations = protocolRegistrations,
            availableNetworkModes = { networkPolicy.availableModes },
        )
    }
    internal val hostProtocolPresentationCatalog = HostProtocolPresentationCatalog(
        protocolRegistrations.integrations.map { it.protocolId },
    )
    internal val wirelessProjectionAutoStartCoordinator by lazy {
        WirelessProjectionAutoStartCoordinator(
            context = this,
            projectionApplication = projectionApplication,
            settings = { settingsStore.load().product },
            registrations = protocolRegistrations,
            bluetoothFactory = wirelessBluetoothFactory,
            devices = wirelessAutoConnectDevices,
            callbackExecutor = Executor { mainHandler.post(it) },
            reloadDiscovery = { method -> connectionDiscoveryController.reloadCached(method) },
            worker = Executors.newSingleThreadExecutor { task ->
                Thread(task, "projection-auto-start").apply { isDaemon = true }
            },
        )
    }

    internal val wirelessAutoConnectDevices by lazy { WirelessAutoConnectDeviceStore(settingsStore) }

    private val appUpdateWorker by lazy {
        Executors.newSingleThreadExecutor { task -> Thread(task, "app-updates").apply { isDaemon = true } }
    }
    internal val appUpdateController by lazy {
        com.geekplay.update.AppUpdateController(
            this, com.geekplay.update.AppUpdateManager(this), appUpdateWorker,
            Executor { mainHandler.post(it) },
        )
    }

    private fun rememberWirelessSession(method: com.geekplay.projection.ConnectionMethodKey, address: String, name: String?) {
        try {
            wirelessAutoConnectDevices.rememberEstablishedSession(method, address, name)
        } catch (error: Exception) {
            android.util.Log.w("ProjectionAutoStart", "Could not save established wireless device", error)
            mainHandler.post {
                android.widget.Toast.makeText(this, com.geekplay.ui.host.R.string.host_settings_auto_devices_save_failed, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    internal fun hostComposition(): HostComposition = HostComposition(
        productIdentity = productIdentity,
        projectionApplication = projectionApplication,
        settingsStore = settingsStore,
        connectionDiscoveryController = connectionDiscoveryController,
        hostProtocolPresentationCatalog = hostProtocolPresentationCatalog,
        protocolRegistrations = protocolRegistrations,
        protocolCatalog = protocolCatalog,
        daytimeRunningLightCoordinator = daytimeRunningLightCoordinator,
        projectionControllerMaintenanceCoordinator =
            projectionControllerMaintenanceCoordinator,
        connectionCommandController = hostConnectionCommandController,
        settingsCommandController = hostSettingsCommandController,
        headUnitNetworkFactory = headUnitNetworkFactory,
        networkPolicy = networkPolicy,
        navigationAudioAdapter = headUnitPlatform.projection.navigationAudioAdapter,
        hudSupported = headUnitPlatform.projection.navigationGuidanceSink != null,
        wirelessBluetoothFactory = wirelessBluetoothFactory,
        displayProfile = resolvedHeadUnitProfile.profile.display,
        headUnitBuildIdentity = headUnitBuildIdentity,
        headUnitProfile = resolvedHeadUnitProfile.profile,
        locationSource = vehicleLocationSource,
        locationReporting = locationSharing,
        wirelessAutoConnectDevices = wirelessAutoConnectDevices,
        appUpdateController = appUpdateController,
        audioChannelDefaults = com.geekplay.vehicle.audio.AudioOutputChannels(
            media = android.media.AudioManager.STREAM_MUSIC,
            navigation = resolvedHeadUnitProfile.profile.audio.navigation?.streamType?.takeIf { it in 1..20 }
                ?: android.media.AudioManager.STREAM_MUSIC,
            assistant = resolvedHeadUnitProfile.profile.audio.assistantStreamType?.takeIf { it in 1..20 },
            phone = resolvedHeadUnitProfile.profile.audio.phoneStreamType?.takeIf { it in 1..20 },
        ),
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
                locationSource = vehicleLocationSource,
                locationReportingObserver = locationSharing::newObserver,
                onWirelessSessionEstablished = ::rememberWirelessSession,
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
                { connected ->
                    if (connected) wirelessProjectionAutoStartCoordinator.onTrustedBluetoothConnected()
                    else wirelessProjectionAutoStartCoordinator.onTrustedBluetoothDisconnected()
                },
            )
        projectionApplication.observeUserDisconnect(wirelessProjectionAutoStartCoordinator::onUserDisconnected)
        wirelessProjectionAutoStartCoordinator.onTrustedBluetoothConnected()
        val vehicleInput = VehicleInputSink { input ->
            val store = foregroundHost?.hostStore
            if (store != null) {
                store.submitVehicleInput(input)
            } else {
                !input.isVoiceActivation() && projectionApplication.submit(input)
            }
        }
        headUnitPlatform.vehicle.inputSources.forEach { source ->
            if (source.start(vehicleInput)) {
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
