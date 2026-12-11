package com.geekplay

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Handler
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.geekplay.application.ConnectionDiscoverySnapshot
import com.geekplay.application.ConnectionTargetOrigin
import com.geekplay.application.ProjectionPhase
import com.geekplay.application.ProjectionApplication
import com.geekplay.configuration.SteeringWheelSettings
import com.geekplay.media.host.HostProtocolPresentationCatalog
import com.geekplay.media.host.HostProtocolPresentationMountController
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkAdapterFactory
import com.geekplay.platform.android.network.ProjectionNetworkEvidence
import com.geekplay.media.ProjectionMediaEvidence
import com.geekplay.platform.android.input.AndroidVehicleInputAdapter
import com.geekplay.platform.android.audio.AndroidMediaMuteState
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.platform.android.network.HeadUnitNetworkBackend
import com.geekplay.usage.PendingUsageAttempt
import com.geekplay.usage.UsageAttemptTracker
import com.geekplay.usage.UsageBackend
import com.geekplay.usage.UsageNetworkMode
import com.geekplay.usage.UsageTrigger
import com.geekplay.ui.host.HostConnectionCapability
import com.geekplay.ui.host.HostConnectionCommand
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostDisplayRecoveryStage
import com.geekplay.ui.host.HostOriginalHotspot
import com.geekplay.ui.host.HostHomeStyle
import com.geekplay.ui.host.HostProtocolSettingsUiState
import com.geekplay.ui.host.HostSettingsCommand
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.allowsSettingsChange
import com.geekplay.ui.host.HostUiCallbacks
import com.geekplay.ui.geekplay.GeekPlayUiMountController
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostUiState
import com.geekplay.ui.host.HostMaintenanceCommand
import com.geekplay.ui.host.HostVehicleCommand
import com.geekplay.ui.host.HostVideoOutput
import com.geekplay.vehicle.input.VehicleInputCommand
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.isVoiceActivation
import com.geekplay.vehicle.HeadUnitDisplayProfile
import com.geekplay.vehicle.HeadUnitOrientation
import com.geekplay.vehicle.HeadUnitProfiles
import java.io.Closeable

internal fun WirelessHotspotMode.toUsageNetworkMode(): UsageNetworkMode = when (this) {
    WirelessHotspotMode.WIFI_P2P -> UsageNetworkMode.WIFI_DIRECT
    WirelessHotspotMode.LOCAL_ONLY_HOTSPOT -> UsageNetworkMode.LOCAL_ONLY_HOTSPOT
    WirelessHotspotMode.HEAD_UNIT_HOTSPOT -> UsageNetworkMode.HEAD_UNIT_HOTSPOT
}

internal fun HeadUnitNetworkBackend.toUsageBackend(): UsageBackend = when (this) {
    HeadUnitNetworkBackend.WIFI_DIRECT -> UsageBackend.WIFI_DIRECT
    HeadUnitNetworkBackend.LOCAL_ONLY_HOTSPOT -> UsageBackend.LOCAL_ONLY_HOTSPOT
    HeadUnitNetworkBackend.MANUAL_HOTSPOT -> UsageBackend.MANUAL_HOTSPOT
    HeadUnitNetworkBackend.OEM_PRIVATE_SOFT_AP -> UsageBackend.OEM_PRIVATE_SOFT_AP
}

/** Protocol-owned lifecycle delegate mounted by the one canonical Android host. */
internal interface HostProtocolCoordinator : Closeable {
    val protocolId: ProtocolId
    val usesHostAudioOutput: Boolean get() = true
    val targetVideoFrameRate: Int get() = com.geekplay.configuration.VideoFrameRate.DEFAULT
    fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?)

    fun onCreate(intent: Intent)
    fun onNewIntent(intent: Intent) = Unit
    fun onResume() = Unit
    fun onStop() = Unit
    fun onConfigurationChanged(configuration: Configuration) = Unit
    fun onWindowFocusChanged(hasFocus: Boolean) = Unit
    fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = false
    fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = false
    fun onMediaMuteStateChanged() = Unit
    fun onUserDisconnected() = Unit
    val connectionPending: Boolean get() = false
    val projectionScreenActive: Boolean get() = false
    fun onSteeringWheelLearningCompleted(keyCode: Int, command: VehicleInputCommand) = Unit
    fun mediaEvidence(): ProjectionMediaEvidence? = null
    fun networkEvidence(): ProjectionNetworkEvidence? = null
    val canOptimizeSmoothness: Boolean get() = false
    fun confirmSmoothnessOptimization(onStart: () -> Unit) = Unit
    fun usbAccessoryFailure(problem: ProjectionProblem): HeadUnitUsbAccessoryFailure? = null
    fun canExitApplication(): Boolean
    fun exitApplication()
}

/**
 * Protocol-neutral product store and Android lifecycle entry point.
 *
 * It owns every cross-protocol host resource exactly once. Protocol delegates retain their typed
 * state machines and presentation behavior, but cannot construct a second product store, settings
 * transaction, presentation owner, UI mount owner or vehicle-input adapter.
 */
internal class HostStore(
    private val activity: ComponentActivity,
    composition: HostComposition,
) : Closeable {
    val applicationContext: android.content.Context = activity.applicationContext
    val productIdentity = composition.productIdentity
    private val displayProfile = composition.displayProfile
    private val appUpdates = composition.appUpdateController
    private val headUnitCheck = HeadUnitCheckController(activity, ::buildHeadUnitCheckReport) {
        SessionLogEnvironment(appVersionName, headUnitProfile?.id?.value, android.os.Build.VERSION.SDK_INT)
    }
    private val headUnitSetup = lazy {
        HeadUnitSetupController(
            activity, settings, ::canCalibrateHeadUnit,
            oemVoiceKey = headUnitProfile?.declaredCapabilities?.contains(com.geekplay.vehicle.HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE) == true,
            requestMicrophone = { result -> wirelessPermissions.request(listOf(android.Manifest.permission.RECORD_AUDIO), result) },
            saved = { updateSteeringWheelBindings(currentSteeringWheelSettings()); delegate?.onMediaMuteStateChanged(); headUnitCheck.refresh() },
        )
    }
    val headUnitCheckOpen: Boolean get() = headUnitCheck.isOpen
    private var foreground = false
    private val buildIdentity = composition.headUnitBuildIdentity
    private val headUnitProfile = composition.headUnitProfile
    private val usageStatistics = composition.usageStatistics
    val vehicleLocationSource = composition.locationSource ?: com.geekplay.platform.android.location.AndroidVehicleLocationSource(activity)
    val projectionApplication: ProjectionApplication = composition.projectionApplication
    val settings by lazy {
        HostSettingsController(
            persistence = composition.settingsStore,
        )
    }
    private val wirelessAutoConnectDevices = composition.wirelessAutoConnectDevices
        ?: WirelessAutoConnectDeviceStore(composition.settingsStore)
    internal val projectionControllerMaintenance =
        composition.projectionControllerMaintenanceCoordinator
    private val settingsSupportControllerDelegate = lazy {
        HostSettingsSupportController(
            context = activity,
            daytimeRunningLight = composition.daytimeRunningLightCoordinator,
            maintenance = projectionControllerMaintenance,
            projectionPhase = projectionApplication::phase,
            locationSource = vehicleLocationSource,
            locationReporting = composition.locationReporting,
        )
    }
    private val settingsSupportController: HostSettingsSupportController
        get() = settingsSupportControllerDelegate.value
    private var microphoneTestRequested = false
    private val microphoneTestDelegate = lazy {
        HostMicrophoneTest(
            context = activity,
            gainPercent = { settings.draftProduct.audio.microphoneGainPercent },
            isActive = { foreground && canEditIdleSettings() && !activity.isDestroyed },
            onChanged = { activity.runOnUiThread { delegate?.onMediaMuteStateChanged() } },
        )
    }

    fun stopMicrophoneTest() {
        microphoneTestRequested = false
        if (microphoneTestDelegate.isInitialized()) microphoneTestDelegate.value.stop()
    }

    private fun toggleMicrophoneTest(usesHostAudioOutput: Boolean) {
        if (microphoneTestDelegate.isInitialized() && microphoneTestDelegate.value.state.running) {
            stopMicrophoneTest()
            return
        }
        if (!foreground || !canEditIdleSettings() || !usesHostAudioOutput) return
        microphoneTestRequested = true
        wirelessPermissions.request(listOf(android.Manifest.permission.RECORD_AUDIO)) { granted ->
            val requested = microphoneTestRequested
            microphoneTestRequested = false
            if (granted && requested && foreground && canEditIdleSettings() && delegate?.usesHostAudioOutput == true && !activity.isDestroyed) {
                microphoneTestDelegate.value.start()
            }
            delegate?.onMediaMuteStateChanged()
        }
    }

    private fun microphoneUiState(usesHostAudioOutput: Boolean): com.geekplay.ui.host.HostMicrophoneTestUiState {
        val test = if (microphoneTestDelegate.isInitialized()) microphoneTestDelegate.value.state else HostMicrophoneTestState()
        return com.geekplay.ui.host.HostMicrophoneTestUiState(
            enabled = canEditIdleSettings() && usesHostAudioOutput,
            running = test.running,
            peakPercent = test.peakPercent,
            status = activity.getString(when {
                microphoneTestRequested || !wirelessPermissions.granted(listOf(android.Manifest.permission.RECORD_AUDIO)) -> com.geekplay.ui.host.R.string.host_settings_microphone_permission_required
                test.failed -> com.geekplay.ui.host.R.string.host_settings_microphone_test_failed
                test.running -> com.geekplay.ui.host.R.string.host_settings_microphone_listening
                else -> com.geekplay.ui.host.R.string.host_settings_microphone_ready
            }),
        )
    }
    private val projectionControllerConfirmationDelegate = lazy {
        ProjectionControllerMaintenanceDialogController(
            context = activity,
            settingsSupport = settingsSupportController,
        )
    }
    private val projectionControllerConfirmation: ProjectionControllerMaintenanceDialogController
        get() = projectionControllerConfirmationDelegate.value
    private val applicationExitConfirmationDelegate = lazy {
        ApplicationExitConfirmationController(
            context = activity,
            canShow = { delegate?.canExitApplication() == true },
            onConfirm = { delegate?.exitApplication() },
        )
    }
    private val applicationExitConfirmation: ApplicationExitConfirmationController
        get() = applicationExitConfirmationDelegate.value

    fun requestApplicationExit() {
        applicationExitConfirmation.show()
    }

    private val manualHotspotErrorPresenterDelegate = lazy {
        ManualHotspotErrorPresenter(activity, networkPolicy)
    }
    private val connectionCommandController = composition.connectionCommandController
    private val settingsCommandController = composition.settingsCommandController
    private val mediaMuteState = AndroidMediaMuteState(activity)
    val headUnitNetworkFactory = composition.headUnitNetworkFactory
    val networkPolicy = composition.networkPolicy
    private val navigationAudioAdapter = composition.navigationAudioAdapter
    private val navigationHardwareDuckingSupported =
        headUnitProfile?.declaredCapabilities?.contains(
            com.geekplay.vehicle.HeadUnitCapability.OEM_NAVIGATION_MIXING,
        ) == true && navigationAudioAdapter.supportsPolicyReadback
    private val hudSupported = composition.hudSupported

    private var navigationMixingReadback: com.geekplay.ui.host.HostNavigationMixingReadback? = null

    fun beginSettingsEdit() {
        refreshNavigationMixingReadback()
        settings.beginEdit()
    }

    private fun refreshNavigationMixingReadback() {
        navigationMixingReadback = if (navigationAudioAdapter.supportsPolicyReadback) {
            com.geekplay.ui.host.HostNavigationMixingReadback(navigationAudioAdapter.readPolicy())
        } else null
    }

    fun acceptsProjectionVoice(): Boolean =
        settings.currentProduct.host.voiceKeyTakeoverEnabled &&
            activity.hasWindowFocus() && !settings.isEditing && !connectionStatusOpen && !headUnitCheckOpen &&
            delegate?.projectionScreenActive == true &&
            projectionApplication.activeMethod?.protocol == delegate?.protocolId

    fun submitVehicleInput(input: VehicleInput): Boolean =
        (!input.isVoiceActivation() || acceptsProjectionVoice()) && projectionApplication.submit(input)
    val wirelessBluetoothFactory = composition.wirelessBluetoothFactory
    private val protocolRegistrations = composition.protocolRegistrations
    private val protocolCatalog = composition.protocolCatalog
    private val connectionDiscoveryPresenterDelegate = lazy {
        HostConnectionDiscoveryPresenter(
            controller = composition.connectionDiscoveryController,
            successfulDevices = wirelessAutoConnectDevices,
        ) { target ->
            if (target.origin == ConnectionTargetOrigin.REMEMBERED_NETWORK) {
                activity.getString(
                    R.string.host_connection_device_wifi_history,
                    target.endpointHint.orEmpty(),
                )
            } else {
                activity.getString(R.string.host_connection_device_paired)
            }
        }
    }
    private val connectionDiscoveryPresenter: HostConnectionDiscoveryPresenter
        get() = connectionDiscoveryPresenterDelegate.value
    private val vehicleInputAdapterDelegate = lazy {
        AndroidVehicleInputAdapter(
            sink = com.geekplay.vehicle.input.VehicleInputSink(::submitVehicleInput),
            initialBindings = currentSteeringWheelBindings(),
            onLearningKeyDown = ::captureSteeringWheelKey,
        )
    }
    private val vehicleInputAdapter: AndroidVehicleInputAdapter
        get() = vehicleInputAdapterDelegate.value
    private val presentationMountControllerDelegate = lazy {
        HostProtocolPresentationMountController(
            composition.hostProtocolPresentationCatalog,
        )
    }
    val presentationMountController: HostProtocolPresentationMountController
        get() = presentationMountControllerDelegate.value
    private val uiMountControllerDelegate = lazy {
        val vehicle = headUnitProfile?.let { it.id != HeadUnitProfiles.STANDARD_ANDROID.id } == true ||
            activity.packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE) ||
            (activity.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_CAR
        GeekPlayUiMountController(activity, if (vehicle) HostHomeStyle.VEHICLE else HostHomeStyle.HANDHELD)
    }
    private val uiMountController: GeekPlayUiMountController
        get() = uiMountControllerDelegate.value
    val mountedHostUi: HostUiShell?
        get() = uiMountController.current
    private var hostUiCallbacks: HostUiCallbacks? = null
    private var lastConnection = HostConnectionUiState()
    private val pendingUsageAttempts = UsageAttemptTracker()
    private data class AttemptNetwork(
        val method: com.geekplay.projection.ConnectionMethodKey,
        val mode: com.geekplay.configuration.WirelessHotspotMode,
        val evidence: ProjectionNetworkEvidence? = null,
    )
    private data class FailedCheck(val connection: HostConnectionUiState, val network: AttemptNetwork?)
    private var attemptNetwork: AttemptNetwork? = null
    private var lastFailure: FailedCheck? = null
    private val mediaMetricsControllerDelegate = lazy {
        HostMediaMetricsController(
            context = activity,
            shell = { mountedHostUi },
            enabled = { settings.draftProduct.host.mediaMetricsEnabled },
            fpsAxisMax = {
                (delegate?.targetVideoFrameRate
                    ?: com.geekplay.configuration.VideoFrameRate.DEFAULT).toFloat()
            },
            setPresentationMonitor = { delegate?.setMediaMetricsMonitor(it) },
        )
    }

    fun attachMediaMetrics() {
        if (mediaMetricsControllerDelegate.isInitialized()) {
            mediaMetricsControllerDelegate.value.attachPresentation()
        }
    }

    fun mountHostUi(
        settingsState: HostSettingsUiState,
        videoOutput: HostVideoOutput,
        callbacks: HostUiCallbacks,
        settingsNavigationDestination: String? = null,
    ): HostUiShell {
        closeCheckPage()
        hostUiCallbacks = callbacks
        if (mediaMetricsControllerDelegate.isInitialized()) {
            mediaMetricsControllerDelegate.value.prepareForShellReplacement()
        }
        return uiMountController.mount(
            settingsState = settingsState,
            videoOutput = videoOutput,
            callbacks = callbacks.copy(onOpenSoftwareUpdates = {
                (activity as? ProjectionHostActivity)?.openSoftwareUpdates(callbacks.onOpenSettings)
            }, onLayoutSizeChanged = { width, height ->
                if (mediaMetricsControllerDelegate.isInitialized()) {
                    mediaMetricsControllerDelegate.value.updateLayout(width, height)
                }
                callbacks.onLayoutSizeChanged(width, height)
            }),
            settingsNavigationDestination = settingsNavigationDestination,
        )
    }

    private val appVersionName: String by lazy {
        runCatching {
            activity.packageManager
                .getPackageInfo(activity.packageName, 0)
                .versionName
                .orEmpty()
        }.getOrDefault("")
    }
    private var delegate: HostProtocolCoordinator? = null
    private var pendingSteeringWheelCommand: VehicleInputCommand? = null
    private val protocolObservations = mutableListOf<Closeable>()
    private var disconnectObservation: Closeable? = null

    val steeringWheelLearningCommand: VehicleInputCommand?
        get() = pendingSteeringWheelCommand

    val protocolId: ProtocolId
        get() = requireDelegate().protocolId

    val connectionPending: Boolean
        get() = delegate?.connectionPending == true

    fun protocolRegistration(protocolId: ProtocolId): HostProtocolRegistration? =
        protocolRegistrations.registration(protocolId)

    fun mount(delegate: HostProtocolCoordinator) {
        check(this.delegate == null) { "HostStore already has a protocol delegate" }
        this.delegate = delegate
    }

    fun onCreate(intent: Intent) {
        usageStatistics?.setEnabled(settings.currentProduct.host.usageStatisticsEnabled)
        activity.requestedOrientation = when (displayProfile.orientation) {
            HeadUnitOrientation.ADAPTIVE -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            HeadUnitOrientation.FIXED_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            HeadUnitOrientation.FIXED_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        requireDelegate().onCreate(intent)
        disconnectObservation = projectionApplication.observeUserDisconnect {
            activity.runOnUiThread {
                if (!activity.isDestroyed) delegate?.onUserDisconnected()
            }
        }
    }
    fun onNewIntent(intent: Intent) {
        when (intent.projectionLaunchTarget()?.trigger) {
            ProjectionLaunchTrigger.USER_RETURN -> {
                closeCheckPage()
                setConnectionStatusOpen(false)
            }
            ProjectionLaunchTrigger.USB_ATTACH, ProjectionLaunchTrigger.USER_START -> closeCheckPage()
            else -> Unit
        }
        requireDelegate().onNewIntent(intent)
    }
    fun onPause() {
        if (headUnitSetup.isInitialized()) headUnitSetup.value.pause()
        headUnitCheck.closeExport()
    }
    fun onResume() {
        foreground = true
        if (!activity.isFinishing) usageStatistics?.onForeground()
        appUpdates?.refreshInstallPermission()
        if (settingsSupportControllerDelegate.isInitialized()) settingsSupportController.setLocationForeground(true)
        if (settingsSupportControllerDelegate.isInitialized()) {
            settingsSupportController.refreshDaytimeRunningLight()
        }
        mediaMuteState.observe {
            if (!activity.isFinishing && !activity.isDestroyed) {
                delegate?.onMediaMuteStateChanged()
            }
        }
        requireDelegate().onResume()
        headUnitCheck.refresh()
    }
    fun onStop() {
        foreground = false
        stopMicrophoneTest()
        if (settingsSupportControllerDelegate.isInitialized()) settingsSupportController.setLocationForeground(false)
        if (settingsSupportControllerDelegate.isInitialized()) settingsSupportController.stopAudioChannel()
        mediaMuteState.stopObserving()
        requireDelegate().onStop()
    }
    fun onConfigurationChanged(configuration: Configuration) {
        requireDelegate().onConfigurationChanged(configuration)
        if (headUnitSetup.isInitialized()) headUnitSetup.value.configurationChanged()
    }
    fun onWindowFocusChanged(hasFocus: Boolean) =
        requireDelegate().onWindowFocusChanged(hasFocus)

    fun isMediaMuted(): Boolean = mediaMuteState.isMuted()

    fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        vehicleInputAdapter.onKeyEvent(event) || requireDelegate().onKeyDown(keyCode, event)

    fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        vehicleInputAdapter.onKeyEvent(event) || requireDelegate().onKeyUp(keyCode, event)

    fun refreshHostUiAfterVolumeKey(keyCode: Int) {
        if (
            keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
        ) {
            activity.window.decorView.post {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    requireDelegate().onMediaMuteStateChanged()
                }
            }
        }
    }

    /**
     * Binds product-owned presenters to one mounted protocol's redraw and resume callbacks.
     *
     * Discovery and support objects outlive an individual protocol coordinator, while these
     * callbacks do not. Keeping their observation lifetime here prevents every new protocol from
     * reimplementing the same close bookkeeping.
     */
    fun observeProductState(
        onConnectionDiscoveryChanged: () -> Unit,
        onSettingsSupportChanged: () -> Unit,
    ) {
        check(protocolObservations.isEmpty()) {
            "Product-state observers are already bound to the mounted protocol"
        }
        protocolObservations += connectionDiscoveryPresenter.observe(
            onConnectionDiscoveryChanged,
        )
        protocolObservations += settingsSupportController.observe(
            onSettingsSupportChanged,
        )
        protocolObservations += wirelessAutoConnectDevices.observe {
            activity.runOnUiThread(onSettingsSupportChanged)
        }
        appUpdates?.let { updates ->
            protocolObservations += updates.observe {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    onSettingsSupportChanged()
                    delegate?.onMediaMuteStateChanged()
                }
            }
        }
    }

    fun beginSteeringWheelLearning(command: VehicleInputCommand) {
        pendingSteeringWheelCommand = command
    }

    fun cancelSteeringWheelLearning() {
        pendingSteeringWheelCommand = null
    }

    fun updateSteeringWheelBindings(settings: SteeringWheelSettings) {
        vehicleInputAdapter.updateBindings(settings.toAndroidBindings())
    }

    /**
     * Builds the product-owned envelope around one protocol's opaque settings presentation.
     *
     * Protocol coordinators still own protocol-specific editors, summaries and connection state.
     * This host boundary owns only facts that are identical for every registered protocol.
     */
    fun buildSettingsUiState(
        protocolUiState: HostProtocolSettingsUiState,
        hotspotSummary: String,
        manualHotspotError: String?,
        connection: HostConnectionUiState,
    ): HostSettingsUiState {
        val support = settingsSupportController.uiState()
        return HostSettingsUiState(
            productIdentity = productIdentity,
            draft = settings.draftProduct,
            protocolSettings = settings.draftProtocol,
            protocolSettingsContributions = protocolRegistrations.settingsContributions,
            availableHotspotModes = networkPolicy.availableModes,
            headUnitHotspotNeedsCredentials = networkPolicy.headUnitHotspotMode ==
                com.geekplay.platform.android.network.HeadUnitNetworkMode.MANUAL_HOTSPOT,
            hudSupported = hudSupported,
            protocolUiState = protocolUiState,
            settingsProtocol = protocolId,
            hotspotSummary = hotspotSummary,
            navigationMixingReadback = navigationMixingReadback,
            navigationHardwareDuckingSupported = navigationHardwareDuckingSupported,
            audioChannelSample = support.audioChannelSample,
            microphone = microphoneUiState(protocolUiState.usesHostAudioOutput),
            location = settingsSupportController.locationUiState(settings.draftProduct.location.reportingEnabled,
                connection.phase == com.geekplay.ui.host.HostConnectionPhase.CONNECTED && protocolUiState.reportsLocationSharingStatus)
                .copy(sharingSupported = protocolUiState.reportsLocationSharingStatus),
            manualHotspotError = manualHotspotError,
            daytimeRunningLight = support.daytimeRunningLight,
            projectionControllerMaintenance = support.projectionControllerMaintenance,
            steeringWheelLearningCommand = steeringWheelLearningCommand,
            appVersionName = appVersionName,
            appUpdate = appUpdateUiState(),
            canExitApplication = true,
            connection = connection,
            autoConnectDevices = wirelessAutoConnectDevices.devices(),
            autoConnectDescriptions = protocolRegistrations.wirelessAutoStartPolicies()
                .associate { it.protocolId to it.deviceListDescription(activity) },
            autoConnectEmptyDescriptions = protocolRegistrations.wirelessAutoStartPolicies()
                .associate { it.protocolId to it.emptyListDescription(activity) },
            autoConnectHint = autoConnectHint(),
            activeAutoConnectDeviceAddress = connection.activeMethod
                ?.takeIf { connection.phase == com.geekplay.ui.host.HostConnectionPhase.CONNECTED }
                ?.let(protocolRegistrations::wirelessAutoStartPolicy)?.selectedAddress(activity),
            canEnableMicrophone = android.os.Build.VERSION.SDK_INT >= 23 &&
                !wirelessPermissions.granted(listOf(android.Manifest.permission.RECORD_AUDIO)),
            canEnableNotificationControls = android.os.Build.VERSION.SDK_INT >= 33 &&
                !wirelessPermissions.granted(listOf(android.Manifest.permission.POST_NOTIFICATIONS)),
        )
    }

    private fun autoConnectHint(): String? {
        if (projectionApplication.userDisconnected) {
            return activity.getString(com.geekplay.ui.host.R.string.host_settings_auto_devices_paused)
        }
        val devices = wirelessAutoConnectDevices.devices().filter { it.method.protocol == protocolId }
        if (devices.isEmpty()) return null
        if (devices.none { settings.draftProduct.projection.isMethodEnabled(it.method) }) {
            return activity.getString(com.geekplay.ui.host.R.string.host_settings_auto_devices_wireless_disabled)
        }
        return null
    }

    /**
     * Builds the product-owned connection envelope around one protocol's runtime snapshot.
     *
     * The protocol contributes only session facts. Registered capabilities and device discovery
     * stay product-scoped so additional protocol coordinators cannot drift into parallel copies of
     * the same host presentation assembly.
     */
    fun buildConnectionUiState(snapshot: HostProtocolConnectionSnapshot): HostConnectionUiState {
        val capabilities = protocolRegistrations.capabilities(
            context = activity,
            settings = settings.draftProduct,
            wiredDisabledReason = activity.getString(R.string.projection_wired_disabled_charge_only),
            wirelessDisabledReason = activity.getString(R.string.projection_wireless_disabled),
            networkPolicy = networkPolicy,
        )
        val hotspotMethods = if (snapshot.applicationPhase != ProjectionPhase.IDLE) emptyList() else capabilities.filter {
            it.available && it.kind == com.geekplay.projection.ConnectionMethodKind.WIRELESS &&
                settings.draftProduct.networkFor(it.methodKey).wirelessHotspotMode == com.geekplay.configuration.WirelessHotspotMode.HEAD_UNIT_HOTSPOT
        }
        val hotspot = if (hotspotMethods.isEmpty()) emptyMap() else {
            val status = when {
                networkPolicy.headUnitHotspotMode == com.geekplay.platform.android.network.HeadUnitNetworkMode.SYSTEM_HOTSPOT ->
                    HostOriginalHotspot.STARTS_ON_CONNECT
                com.geekplay.platform.android.network.hasObservableOriginalHotspot() -> HostOriginalHotspot.OBSERVED_RUNNING
                else -> HostOriginalHotspot.MANUAL
            }
            hotspotMethods.associate { it.methodKey to status }
        }
        return snapshot.copy(stopInProgress = snapshot.stopInProgress || projectionApplication.userDisconnectInProgress)
            .toUiState(
                capabilities = capabilities,
                discovery = connectionDiscoveryPresenter.state.copy(
                    permissionRequiredMethods = capabilities.filter { capability ->
                        capability.initiation == com.geekplay.projection.ConnectionInitiation.SELECT_DEVICE &&
                            !wirelessPermissions.granted(permissionsFor(capability.methodKey, discoveryOnly = true))
                    }.mapTo(linkedSetOf()) { it.methodKey },
                ),
            ).copy(originalHotspot = hotspot)
    }

    private val wirelessPermissions = HostWirelessPermissions(activity)

    private fun permissionsFor(
        method: com.geekplay.projection.ConnectionMethodKey,
        discoveryOnly: Boolean = false,
    ): List<String> {
        val descriptor = protocolCatalog.method(method) ?: return emptyList()
        return wirelessPermissions(
            android.os.Build.VERSION.SDK_INT,
            descriptor.initiation,
            if (discoveryOnly) null else settings.draftProduct.networkFor(method).wirelessHotspotMode,
        )
    }

    fun connectionPermissionsGranted(method: com.geekplay.projection.ConnectionMethodKey): Boolean =
        wirelessPermissions.granted(permissionsFor(method))

    fun requestConnectionPermissions(method: com.geekplay.projection.ConnectionMethodKey, result: (Boolean) -> Unit) =
        wirelessPermissions.request(permissionsFor(method), result)

    fun refreshCandidatesFromUser(method: com.geekplay.projection.ConnectionMethodKey, onComplete: () -> Unit) {
        wirelessPermissions.request(permissionsFor(method, discoveryOnly = true)) { granted ->
            if (granted) refreshConnectionCandidates(method)
            onComplete()
        }
    }

    private var appliedSystemBars: HostSystemBarsVisibility? = null
    private var projectionVisible = false
    val projectionOnScreen: Boolean get() = foreground && projectionVisible && !headUnitCheckOpen
    private var connectionStatusOpen = false
    private val displayRecovery = HostDisplayRecovery()
    private val displayRecoveryHandler = Handler(activity.mainLooper)
    private var displayRecoveryRender: (() -> Unit)? = null
    private var displayRecoveryStreamReady: (() -> Boolean)? = null
    private val refreshDisplayRecovery = Runnable { displayRecoveryRender?.invoke() }

    val displayRecoveryFailed: Boolean get() = displayRecovery.stage == HostDisplayRecoveryStage.FAILED

    fun beginDisplayRecovery(render: () -> Unit, startedAtNanos: Long = System.nanoTime(), streamReady: () -> Boolean) {
        if ((!projectionVisible || headUnitCheckOpen) && displayRecovery.stage == null) return
        displayRecoveryHandler.removeCallbacks(refreshDisplayRecovery)
        displayRecoveryRender = render
        displayRecoveryStreamReady = streamReady
        displayRecovery.start(startedAtNanos)
    }

    fun retryDisplayRecovery() = displayRecovery.start()

    fun clearDisplayRecovery() {
        displayRecovery.clear()
        displayRecoveryHandler.removeCallbacks(refreshDisplayRecovery)
        displayRecoveryRender = null
        displayRecoveryStreamReady = null
    }

    private fun withDisplayRecovery(connection: HostConnectionUiState): HostConnectionUiState {
        if (displayRecovery.stage == null) return connection
        if (projectionApplication.userDisconnected || connection.requiredSetupAction != null) {
            clearDisplayRecovery()
            return connection
        }
        val streamReady = connection.phase == HostConnectionPhase.CONNECTED &&
            displayRecoveryStreamReady?.invoke() == true
        val firstFrame = if (streamReady && !displayRecoveryFailed) delegate?.mediaEvidence()?.firstFrameRenderedAtNanos else null
        displayRecovery.observe(connection.phase == HostConnectionPhase.FAILED, streamReady, firstFrame)
        val recoveryStage = displayRecovery.stage ?: run {
            clearDisplayRecovery()
            return connection
        }
        displayRecoveryHandler.removeCallbacks(refreshDisplayRecovery)
        if (!displayRecoveryFailed) {
            // Only sample decoder evidence while a restarted stream is waiting for its first frame.
            displayRecoveryHandler.postDelayed(refreshDisplayRecovery, if (streamReady) 100L else 1_000L)
        }
        val failureDetail = when (displayRecovery.failure) {
            HostDisplayRecovery.Failure.CONNECTION -> connection.status.takeIf { it.isNotBlank() }
            HostDisplayRecovery.Failure.CONNECTION_TIMEOUT -> activity.getString(com.geekplay.ui.host.R.string.host_display_reconnect_timeout)
            HostDisplayRecovery.Failure.FRAME_TIMEOUT -> activity.getString(com.geekplay.ui.host.R.string.host_display_frame_timeout)
            null -> null
        }
        return connection.copy(
            phase = if (displayRecoveryFailed) HostConnectionPhase.FAILED else HostConnectionPhase.CONNECTING,
            failedMethod = if (displayRecoveryFailed) {
                connection.failedMethod ?: connection.activeMethod ?: settings.draftProduct.projection.methodKeyFor(protocolId)
            } else null,
            status = failureDetail ?: connection.status,
            detail = failureDetail.orEmpty(),
            retryAvailable = displayRecoveryFailed && connection.phase != HostConnectionPhase.STOPPING,
            connectEnabled = connection.connectEnabled && displayRecoveryFailed,
            disconnectEnabled = true,
            step = null,
            returnToProjectionEnabled = false,
            displayRecovery = recoveryStage,
        )
    }

    fun setConnectionStatusOpen(open: Boolean): Boolean {
        if (connectionStatusOpen == open || (open && (!projectionVisible || settings.isEditing))) return false
        connectionStatusOpen = open
        return true
    }

    fun projectionDisplaySize(
        width: Int = mountedHostUi?.videoView?.width ?: 0,
        height: Int = mountedHostUi?.videoView?.height ?: 0,
    ): com.geekplay.vehicle.DisplaySize? {
        if (width <= 0 || height <= 0) return null
        val measured = com.geekplay.vehicle.DisplaySize(width, height)
        val host = settings.draftProduct.host
        return HostSystemBars.projectionDisplaySize(
            activity = activity,
            measured = measured,
            bars = HostSystemBarsVisibility(host.hideTopBar, host.hideBottomBar),
        )
    }

    fun renderHostUi(state: () -> HostUiState) {
        if (mountedHostUi == null) return
        val current = state()
        if (current.connection.connectEnabled) connectionStatusOpen = false
        val snapshot = current.copy(
            appUpdate = appUpdateUiState(),
            connectionStatusOpen = connectionStatusOpen,
        )
        if (!canCalibrateHeadUnit() && headUnitSetup.isInitialized()) headUnitSetup.value.dismiss()
        val displayState = snapshot.copy(connection = withDisplayRecovery(snapshot.connection))
        observeConnectionForCheck(displayState.connection)
        projectionVisible = displayState.showsProjection
        if (!snapshot.connection.connectEnabled) cancelSteeringWheelLearning()
        uiMountController.render(displayState, settings.draftProduct.host.appearance)
        mediaMetricsControllerDelegate.value.update(!snapshot.settingsOpen && displayRecovery.stage == null)
        applySystemBars(force = false)
        if (foreground && !headUnitCheckOpen && !snapshot.settingsOpen && displayState.connection.phase == HostConnectionPhase.IDLE &&
            projectionApplication.phase == ProjectionPhase.IDLE && delegate?.connectionPending != true
        ) {
            @Suppress("DEPRECATION")
            val connected = (activity.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager)
                .activeNetworkInfo?.isConnected == true
            if (connected) appUpdates?.onIdleHome(settings.currentProduct.host.automaticUpdateCheckEnabled, updateLanguage())
        }
    }

    private fun observeConnectionForCheck(connection: HostConnectionUiState) {
        val previous = lastConnection
        lastConnection = connection
        if (previous.phase != connection.phase) {
            when (connection.phase) {
                HostConnectionPhase.CONNECTED -> {
                    val activeMethod = connection.activeMethod
                    val attempt = pendingUsageAttempts.complete(
                        protocol = activeMethod?.protocol?.value,
                        method = activeMethod?.let { connection.capability(it)?.kind },
                    )
                    if (attempt != null) {
                        usageStatistics?.onConnectionSuccess(
                            attempt.protocol,
                            attempt.method,
                            attempt.trigger,
                            attempt.networkMode,
                        )
                    }
                }
                HostConnectionPhase.FAILED -> {
                    if (connection.displayRecovery == null) {
                        val failedMethod = connection.failedMethod ?: connection.activeMethod
                        val attempt = pendingUsageAttempts.complete(
                            protocol = failedMethod?.protocol?.value,
                            method = failedMethod?.let { connection.capability(it)?.kind },
                        )
                        if (attempt != null) {
                            usageStatistics?.onConnectionFailure(
                                attempt.protocol,
                                attempt.method,
                                attempt.trigger,
                                attempt.networkMode,
                                attemptNetwork?.evidence?.backend?.toUsageBackend()
                                    ?: UsageBackend.UNSPECIFIED,
                                connection.problem?.let { "${it.protocolId.value}.${it.diagnosticCode}" }
                                    ?: "${attempt.protocol}.unknown",
                            )
                        }
                    }
                }
                HostConnectionPhase.STOPPING -> {
                    // An idle render clears activeMethod; use the method that was active before the
                    // transition so one protocol's teardown cannot cancel every pending attempt.
                    val stoppingMethod = connection.activeMethod ?: connection.failedMethod
                        ?: previous.activeMethod ?: previous.failedMethod
                    val protocol = stoppingMethod?.protocol?.value
                    if (protocol != null) {
                        pendingUsageAttempts.cancel(
                            protocol = protocol,
                            method = stoppingMethod?.let {
                                connection.capability(it)?.kind ?: previous.capability(it)?.kind
                            },
                        ).forEach { attempt ->
                            usageStatistics?.onConnectionCanceled(
                                attempt.protocol,
                                attempt.method,
                                attempt.trigger,
                                attempt.networkMode,
                            )
                        }
                    }
                }
                // A transient idle render during startup must not drop the attempt; the next
                // attempt supersedes it and an explicit stop is handled by STOPPING.
                HostConnectionPhase.IDLE -> Unit
                HostConnectionPhase.CONNECTING -> Unit
            }
        }
        if (connection.phase == HostConnectionPhase.CONNECTING &&
            (previous.phase != connection.phase || previous.activeMethod != connection.activeMethod)
        ) {
            attemptNetwork = connection.activeMethod
                ?.takeIf { connection.capability(it)?.kind == com.geekplay.projection.ConnectionMethodKind.WIRELESS }
                ?.let { AttemptNetwork(it, settings.currentProduct.networkFor(it).wirelessHotspotMode) }
        }
        val stateChanged = previous.phase != connection.phase || previous.step != connection.step ||
            previous.problem != connection.problem || previous.failedMethod != connection.failedMethod
        if (stateChanged && connection.phase in setOf(HostConnectionPhase.CONNECTING, HostConnectionPhase.CONNECTED)) {
            attemptNetwork = attemptNetwork?.let { attempt ->
                val evidence = delegate?.networkEvidence()
                if (evidence != null) attempt.copy(evidence = evidence) else attempt
            }
        }
        if (stateChanged && connection.phase == HostConnectionPhase.FAILED) {
            lastFailure = FailedCheck(connection.copy(step = connection.step ?: previous.step.takeIf {
                previous.activeMethod == connection.failedMethod
            }), attemptNetwork?.takeIf { it.method == connection.failedMethod })
        }
        if (stateChanged && connection.phase == HostConnectionPhase.IDLE) attemptNetwork = null
        if (stateChanged && headUnitCheckOpen) {
            headUnitCheck.refresh()
        }
    }

    private fun buildHeadUnitCheckReport(): HeadUnitCheckReport {
        val selected = settings.draftProduct.projection.methodKeyFor(protocolId)
        val failure = lastFailure.takeIf { lastConnection.phase in setOf(HostConnectionPhase.FAILED, HostConnectionPhase.IDLE) }
        val connection = failure?.connection ?: lastConnection
        val liveNetwork = delegate?.networkEvidence()
        val method = connection.activeMethod ?: connection.failedMethod ?: selected
        val readPermissions = permissionsFor(method).takeIf { it.isNotEmpty() }
        val attempt = if (connection.phase == HostConnectionPhase.FAILED) failure?.network else attemptNetwork
        val reportNetwork = if (connection.phase == HostConnectionPhase.FAILED) attempt?.evidence else liveNetwork
        return headUnitCheckReport(
            activity = activity,
            version = appVersionName,
            device = buildIdentity?.let { headUnitInformation(activity, it, headUnitProfile) },
            selectedMethod = selected,
            connection = connection,
            network = reportNetwork,
            downloadAddress = liveNetwork?.ipv4,
            networkMode = attempt?.mode,
            accessoryFailure = connection.problem?.let { delegate?.usbAccessoryFailure(it) },
            media = if (connection.phase == HostConnectionPhase.CONNECTED) delegate?.mediaEvidence() else null,
            wirelessPermissionsGranted = readPermissions?.let(wirelessPermissions::granted),
            mixingSupported = navigationHardwareDuckingSupported,
            mixing = if (navigationHardwareDuckingSupported && connection.phase == HostConnectionPhase.CONNECTED) {
                runCatching { navigationAudioAdapter.readPolicy() }.getOrNull()
            } else null,
            canOptimizeSmoothness = delegate?.canOptimizeSmoothness == true,
        )
    }

    private fun openHeadUnitCheck() {
        val shell = mountedHostUi ?: return
        val callbacks = hostUiCallbacks ?: return
        val palette = com.geekplay.ui.geekplay.geekPlayHostPalette(activity, settings.draftProduct.host.appearance)
        headUnitCheck.open(
            root = shell.root,
            palette = palette,
            fromConnectionStatus = !settings.isEditing && (connectionStatusOpen || lastConnection.phase == HostConnectionPhase.FAILED),
            returnToProjection = { callbacks.commands.connection(HostConnectionCommand.ReturnToProjection) },
            openConnectionSettings = {
                if (!settings.isEditing) callbacks.onOpenSettings()
                mountedHostUi?.restoreSettingsNavigationDestination("CONNECTION#connection-status")
            },
            configure = {
                if (canCalibrateHeadUnit()) {
                    stopMicrophoneTest()
                    if (settingsSupportControllerDelegate.isInitialized()) settingsSupportController.stopAudioChannel()
                    cancelSteeringWheelLearning()
                    headUnitSetup.value.open(shell.root, palette)
                }
            },
            optimizeSmoothness = { delegate?.confirmSmoothnessOptimization(::closeCheckPage) },
        )
    }

    private fun exportSessionLog() {
        val palette = com.geekplay.ui.geekplay.geekPlayHostPalette(
            activity,
            settings.draftProduct.host.appearance,
        )
        headUnitCheck.exportSessionLog(palette)
    }

    private fun closeCheckPage() {
        if (headUnitSetup.isInitialized()) headUnitSetup.value.dismiss()
        headUnitCheck.closePage()
    }

    private fun canCalibrateHeadUnit() = projectionApplication.phase == ProjectionPhase.IDLE &&
        !projectionApplication.userDisconnectInProgress && delegate?.connectionPending != true

    private fun appUpdateUiState(): com.geekplay.ui.host.HostAppUpdateUiState =
        (appUpdates?.state ?: com.geekplay.ui.host.HostAppUpdateUiState()).copy(canInstall = canInstallAppUpdate())

    private fun canInstallAppUpdate(): Boolean = foreground && settings.isEditing && !activity.isFinishing && !activity.isDestroyed &&
        activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
        projectionApplication.phase == ProjectionPhase.IDLE && !projectionApplication.userDisconnectInProgress

    @Suppress("DEPRECATION")
    private fun updateLanguage(): String = activity.resources.configuration.locale.language

    /** Focus and configuration events can require reapplying identical window flags. */
    fun applySystemBars() = applySystemBars(force = true)

    private fun applySystemBars(force: Boolean) {
        val host = settings.draftProduct.host
        val visibility = resolveHostSystemBarsVisibility(
            projectionVisible = (projectionVisible || displayRecovery.stage != null) &&
                !settings.isEditing && !connectionStatusOpen,
            configuredHideTopBar = host.hideTopBar,
            configuredHideBottomBar = host.hideBottomBar,
        )
        if (!force && appliedSystemBars == visibility) return
        HostSystemBars.apply(
            window = activity.window,
            hideTopBar = visibility.hideTopBar,
            hideBottomBar = visibility.hideBottomBar,
        )
        appliedSystemBars = visibility
    }

    fun manualHotspotError(): String? =
        manualHotspotErrorPresenterDelegate.value.present(
            product = settings.draftProduct,
            catalog = protocolCatalog,
        )

    fun persistSettingsDraft(): Boolean {
        if (!settings.isEditing) return false
        settings.persistDraft()
        return true
    }

    fun recordProjectionAttempt(
        protocol: ProtocolId,
        method: ConnectionMethodKind,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
    ) {
        val attempt = PendingUsageAttempt(protocol.value, method, trigger, networkMode)
        pendingUsageAttempts.begin(attempt).forEach { superseded ->
            usageStatistics?.onConnectionCanceled(
                superseded.protocol,
                superseded.method,
                superseded.trigger,
                superseded.networkMode,
            )
        }
        usageStatistics?.onConnectionAttempt(protocol.value, method, trigger, networkMode)
    }

    fun saveSettingsDraft(): HostSettingsCommit {
        stopMicrophoneTest()
        settingsSupportController.setLocationPageVisible(false, false)
        val draftHotspot = settings.draftProduct.manualHotspot
        return settings.saveDraft().also { commit ->
            if (draftHotspot != commit.current.manualHotspot) {
                Toast.makeText(activity, R.string.projection_settings_hotspot_draft_not_saved, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Applies shared edits; protocol coordinators own their presentation and session effects. */
    fun applySettingsCommand(
        command: HostSettingsCommand,
        state: HostConnectionUiState,
        onRejected: (HostSettingsCommandRejection) -> Unit,
    ): Boolean {
        val draft = settings.draftProduct
        if (!settings.isEditing || !state.allowsSettingsChange(command, draft.host)) return false

        when (command) {
            HostSettingsCommand.ToggleMicrophoneTest -> toggleMicrophoneTest(
                delegate?.usesHostAudioOutput == true,
            )
            is HostSettingsCommand.ChangeAutomaticUpdateCheck -> settings.editProduct {
                it.copy(host = it.host.copy(automaticUpdateCheckEnabled = command.enabled))
            }
            is HostSettingsCommand.SetUsageStatisticsEnabled -> {
                settings.editProduct { it.copy(host = it.host.copy(usageStatisticsEnabled = command.enabled)) }
                persistSettingsDraft()
                usageStatistics?.setEnabled(command.enabled)
                if (command.enabled && foreground) usageStatistics?.onForeground()
            }
            is HostSettingsCommand.ForgetAutoConnectDevice -> {
                try {
                    wirelessAutoConnectDevices.forget(command.protocolId, command.bluetoothAddress)
                } catch (error: Exception) {
                    Toast.makeText(activity, com.geekplay.ui.host.R.string.host_settings_auto_devices_forget_failed, Toast.LENGTH_LONG).show()
                    return false
                }
            }
            is HostSettingsCommand.ObserveLocationPage -> settingsSupportController.setLocationPageVisible(command.visible, draft.location.reportingEnabled)
            is HostSettingsCommand.SelectAudioChannel -> {
                if (!canEditIdleSettings()) return false
                if (settingsSupportController.playAudioChannel(command.channel)) {
                    settings.editProduct { it.copy(audio = it.audio.copy(outputs = it.audio.outputs.with(command.role, command.channel))) }
                }
            }
            HostSettingsCommand.StopAudioChannelSample -> settingsSupportController.stopAudioChannel()
            is HostSettingsCommand.SetProtocolEnabled -> return applyPreparedSettings(
                settingsCommandController.prepare(command, state, draft, editing = true),
                onRejected,
            )
            is HostSettingsCommand.SetConnectionKindEnabled -> return applyPreparedSettings(
                settingsCommandController.prepare(command, state, draft, editing = true),
                onRejected,
            )
            is HostSettingsCommand.ChangeConnectionPreferences -> return applyPreparedSettings(
                settingsCommandController.prepare(command, state, draft, editing = true),
                onRejected,
            )
            is HostSettingsCommand.ChangeHost -> settings.editProduct { it.copy(host = command.value) }
            is HostSettingsCommand.ChangeAudio -> {
                if (command.value.microphoneGainPercent != draft.audio.microphoneGainPercent && !canEditIdleSettings()) return false
                if (command.value.outputs.hasSameChannels(draft.audio.outputs).not() && !canEditIdleSettings()) return false
                if (command.value == draft.audio) return true
                val policy = command.value.navigationAudioPolicy
                val applied = runCatching {
                    val policyApplied = if (policy == draft.audio.navigationAudioPolicy) {
                        true
                    } else if (projectionApplication.phase == ProjectionPhase.RUNNING) {
                        projectionApplication.updateNavigationAudioPolicy(policy)
                    } else {
                        navigationAudioAdapter.apply(policy)
                        true
                    }
                    policyApplied && (projectionApplication.phase != ProjectionPhase.RUNNING ||
                        command.value.outputs == draft.audio.outputs ||
                        projectionApplication.updateAudioOutputs(command.value.outputs))
                }.onFailure { android.util.Log.w("GeekPlayAudio", "Could not apply navigation audio policy", it) }
                    .getOrDefault(false)
                refreshNavigationMixingReadback()
                if (!applied) {
                    Toast.makeText(
                        activity,
                        com.geekplay.ui.host.R.string.host_settings_audio_apply_failed,
                        Toast.LENGTH_SHORT,
                    ).show()
                    return false
                }
                settings.editProduct { it.copy(audio = command.value) }
            }
            is HostSettingsCommand.ChangeLocation -> {
                settings.editProduct { it.copy(location = command.value) }
                settingsSupportController.updateLocationEnabled(command.value.reportingEnabled)
            }
            is HostSettingsCommand.ChangePerformance ->
                settings.editProduct { it.copy(performance = command.value.normalized()) }
            is HostSettingsCommand.ChangeProtocolSettings -> {
                settings.editProtocol { it.applying(command.change) }
                if (delegate?.usesHostAudioOutput != true) stopMicrophoneTest()
            }
            HostSettingsCommand.Persist -> persistSettingsDraft()
            HostSettingsCommand.Save, HostSettingsCommand.Cancel -> {
                stopMicrophoneTest()
                settingsSupportController.setLocationPageVisible(false, false)
            }
            HostSettingsCommand.EndTransientInteraction -> {
                stopMicrophoneTest()
                cancelSteeringWheelLearning()
                settingsSupportController.stopAudioChannel()
                settingsSupportController.setLocationPageVisible(false, false)
            }
        }
        return true
    }

    private fun applyPreparedSettings(
        result: PrepareHostSettingsResult,
        onRejected: (HostSettingsCommandRejection) -> Unit,
    ): Boolean =
        when (result) {
            is PrepareHostSettingsResult.Ready -> {
                settings.setDraft(product = result.settings)
                true
            }
            is PrepareHostSettingsResult.Rejected -> {
                onRejected(result.reason)
                false
            }
        }

    /** Validates, applies and optionally persists one protocol choice atomically. */
    fun selectProtocol(
        protocolId: ProtocolId,
        state: HostConnectionUiState,
        persistWhenIdle: Boolean,
    ): HostConnectionCapability? {
        val ready = applyPreparedConnection(
            connectionCommandController.prepareProtocolSelection(
                protocolId = protocolId,
                state = state,
                settings = settings.draftProduct,
            ),
        ) ?: return null
        if (persistWhenIdle) {
            settings.commitProduct(settings.draftProduct.normalized())
        }
        return ready.capability
    }

    private fun applyPreparedConnection(
        result: PrepareHostConnectionResult,
    ): PrepareHostConnectionResult.Ready? {
        val ready = result as? PrepareHostConnectionResult.Ready ?: return null
        settings.setDraft(product = ready.settings)
        return ready
    }

    /**
     * Validates and applies one explicit start command as a single product-owned transaction.
     *
     * The protocol coordinator decides when its session may start and consumes the typed result;
     * it does not repeat capability lookup, target persistence or product-draft mutation.
     */
    fun prepareConnectionStart(
        intent: com.geekplay.ui.host.HostConnectionCommand.Start,
        state: HostConnectionUiState,
    ): PrepareHostConnectionResult.Ready? {
        stopMicrophoneTest()
        val ready = applyPreparedConnection(
            connectionCommandController.prepareStart(
                intent = intent,
                state = state,
                settings = settings.draftProduct,
            ),
        ) ?: return null
        if (!projectionApplication.allowExplicitConnection()) return null
        return ready
    }

    fun resolveConnectionDestination(
        currentProtocol: ProtocolId,
        activeMethod: com.geekplay.projection.ConnectionMethodKey?,
        projection: com.geekplay.configuration.ProjectionSettings,
        trigger: ProjectionLaunchTrigger,
    ): HostConnectionDestinationDecision =
        connectionCommandController.resolveDestination(
            currentProtocol = currentProtocol,
            activeMethod = activeMethod,
            projection = projection,
            trigger = trigger,
        )

    fun connectionMethodKind(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): com.geekplay.projection.ConnectionMethodKind =
        requireNotNull(protocolCatalog.method(method)) {
            "Unregistered connection method: ${method.protocol.value}/${method.method.value}"
        }.kind

    fun selectConnectionCandidate(
        method: com.geekplay.projection.ConnectionMethodKey,
        candidateId: String,
        onRejected: (com.geekplay.application.ConnectionTargetSelectionResult) -> Unit,
    ): com.geekplay.application.ConnectionTargetSelectionResult =
        connectionDiscoveryPresenter.selectCandidate(
            method = method,
            candidateId = candidateId,
            onRejected = onRejected,
        )

    fun connectionDiscoverySnapshot(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): ConnectionDiscoverySnapshot? = connectionDiscoveryPresenter.snapshot(method)

    fun selectedConnectionCandidateId(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): String? = connectionDiscoverySnapshot(method)?.selectedTarget?.value

    fun reloadCachedConnectionCandidates(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): Boolean = connectionDiscoveryPresenter.reloadCached(method)

    fun refreshConnectionCandidates(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): Boolean = connectionDiscoveryPresenter.refreshCandidates(method)

    fun refreshSelectedConnectionCandidates(state: HostConnectionUiState) {
        val method = com.geekplay.ui.host.HostConnectionHomeResolver.preferredMethod(settings.draftProduct.projection, state)
            ?.takeIf { settings.draftProduct.projection.isMethodEnabled(it.methodKey) &&
                it.initiation == com.geekplay.projection.ConnectionInitiation.SELECT_DEVICE }
            ?.methodKey ?: return
        if (wirelessPermissions.granted(permissionsFor(method, discoveryOnly = true))) refreshConnectionCandidates(method)
    }

    /**
     * Routes product maintenance commands through the one product owner.
     *
     * Protocol coordinators supply only their redraw/log callbacks. The selected source method,
     * confirmation lifetime and system-settings routing remain protocol neutral.
     */
    fun submitMaintenanceCommand(
        command: HostMaintenanceCommand,
        onUnavailable: () -> Unit,
        onExternalActivityFailure: (Throwable) -> Unit,
        onPermissionsChanged: () -> Unit = {},
    ) {
        when (command) {
            HostMaintenanceCommand.OpenHeadUnitCheck -> { openHeadUnitCheck(); return }
            HostMaintenanceCommand.ExportSessionLog -> { exportSessionLog(); return }
            HostMaintenanceCommand.CheckAppUpdate -> { appUpdates?.check(updateLanguage()); return }
            HostMaintenanceCommand.DownloadAppUpdate -> { appUpdates?.download(); return }
            HostMaintenanceCommand.InstallAppUpdate -> {
                appUpdates?.install(::canInstallAppUpdate) { activity.startActivity(it) }
                return
            }
            else -> Unit
        }
        val permission = when (command) {
            HostMaintenanceCommand.EnableMicrophone -> android.Manifest.permission.RECORD_AUDIO
            HostMaintenanceCommand.EnableNotificationControls -> android.Manifest.permission.POST_NOTIFICATIONS
            else -> null
        }
        if (permission != null) {
            if (!canEditIdleSettings()) return
            wirelessPermissions.request(listOf(permission)) { onPermissionsChanged() }
            return
        }
        settingsSupportController.submitMaintenance(
            command = command,
            onRepairRequested = {
                projectionControllerConfirmation.showRepair(onUnavailable)
            },
            onRestoreRequested = {
                projectionControllerConfirmation.show(onUnavailable)
            },
            onExitRequested = {
                if (settings.isEditing && delegate?.canExitApplication() == true) delegate?.exitApplication()
                else applicationExitConfirmation.show()
            },
            onExternalActivityFailure = onExternalActivityFailure,
        )
    }

    /**
     * Applies product-owned vehicle settings commands without hiding protocol presentation work.
     *
     * The return value is true only when the mounted protocol UI must redraw immediately. Daytime
     * running-light updates publish through [HostSettingsSupportController]'s observer instead.
     */
    fun submitVehicleCommand(command: HostVehicleCommand): Boolean =
        when (command) {
            is HostVehicleCommand.SetDaytimeRunningLight -> {
                settingsSupportController.setDaytimeRunningLightEnabled(command.enabled)
                false
            }
            is HostVehicleCommand.LearnSteeringWheelCommand -> if (canEditIdleSettings()) {
                beginSteeringWheelLearning(command.command)
                true
            } else false
            HostVehicleCommand.ResetSteeringWheelMappings -> if (canEditIdleSettings()) {
                replaceSteeringWheelSettings(SteeringWheelSettings.defaults())
                true
            } else false
            HostVehicleCommand.CancelSteeringWheelLearning -> {
                cancelSteeringWheelLearning()
                true
            }
        }

    private fun currentSteeringWheelBindings():
        com.geekplay.platform.android.input.AndroidVehicleKeyBindings =
        currentSteeringWheelSettings().toAndroidBindings()

    private fun currentSteeringWheelSettings() = settings.currentProduct.steeringWheel

    private fun SteeringWheelSettings.toAndroidBindings():
        com.geekplay.platform.android.input.AndroidVehicleKeyBindings =
        com.geekplay.platform.android.input.AndroidVehicleKeyBindings(keyMappings)

    private fun captureSteeringWheelKey(keyCode: Int): Boolean {
        if (headUnitSetup.isInitialized() && headUnitSetup.value.captureKey(keyCode)) return true
        val command = pendingSteeringWheelCommand ?: return false
        if (!canEditIdleSettings()) {
            cancelSteeringWheelLearning()
            return false
        }
        val updated = settings.draftProduct.steeringWheel.learn(keyCode, command)
        settings.editProduct { it.copy(steeringWheel = updated) }
        updateSteeringWheelBindings(updated)
        pendingSteeringWheelCommand = null
        delegate?.onSteeringWheelLearningCompleted(keyCode, command)
        return true
    }

    private fun canEditIdleSettings(): Boolean = settings.isEditing &&
        projectionApplication.phase == ProjectionPhase.IDLE &&
        !projectionApplication.userDisconnectInProgress && delegate?.connectionPending != true

    private fun replaceSteeringWheelSettings(updated: SteeringWheelSettings) {
        settings.editProduct { it.copy(steeringWheel = updated) }
        settings.persistDraft()
        updateSteeringWheelBindings(updated)
        cancelSteeringWheelLearning()
    }

    override fun close() {
        clearDisplayRecovery()
        if (headUnitSetup.isInitialized()) headUnitSetup.value.close()
        headUnitCheck.close()
        stopMicrophoneTest()
        disconnectObservation?.close()
        mediaMuteState.stopObserving()
        if (applicationExitConfirmationDelegate.isInitialized()) {
            applicationExitConfirmation.close()
        }
        protocolObservations.forEach(Closeable::close)
        protocolObservations.clear()
        if (mediaMetricsControllerDelegate.isInitialized()) mediaMetricsControllerDelegate.value.close()
        delegate?.close()
        delegate = null
        pendingSteeringWheelCommand = null
        settings.discardDraftIfEditing()
        if (connectionDiscoveryPresenterDelegate.isInitialized()) {
            connectionDiscoveryPresenter.close()
        }
        if (vehicleInputAdapterDelegate.isInitialized()) vehicleInputAdapter.reset()
        if (settingsSupportControllerDelegate.isInitialized()) {
            settingsSupportController.close()
        }
        if (projectionControllerConfirmationDelegate.isInitialized()) {
            projectionControllerConfirmation.close()
        }
        if (presentationMountControllerDelegate.isInitialized()) {
            presentationMountController.close()
        }
        if (uiMountControllerDelegate.isInitialized()) uiMountController.close()
    }

    private fun requireDelegate(): HostProtocolCoordinator =
        checkNotNull(delegate) { "HostStore protocol delegate is not mounted" }
}

internal data class HostComposition(
    val productIdentity: com.geekplay.configuration.ProductIdentity,
    val projectionApplication: ProjectionApplication,
    val settingsStore: SettingsPersistence,
    val connectionDiscoveryController:
        com.geekplay.application.ConnectionDiscoveryController,
    val hostProtocolPresentationCatalog: HostProtocolPresentationCatalog,
    val protocolRegistrations: HostProtocolRegistrationCatalog,
    val protocolCatalog: com.geekplay.projection.ProtocolCatalog,
    val daytimeRunningLightCoordinator: DaytimeRunningLightCoordinator,
    val projectionControllerMaintenanceCoordinator:
        ProjectionControllerMaintenanceCoordinator,
    val connectionCommandController: HostConnectionCommandController,
    val settingsCommandController: HostSettingsCommandController,
    val headUnitNetworkFactory: HeadUnitNetworkAdapterFactory,
    val networkPolicy: HostNetworkPolicy,
    val navigationAudioAdapter: com.geekplay.platform.android.audio.NavigationAudioAdapter,
    val hudSupported: Boolean,
    val wirelessBluetoothFactory: WirelessBluetoothAdapterFactory,
    val displayProfile: HeadUnitDisplayProfile,
    val headUnitBuildIdentity: com.geekplay.platform.host.HeadUnitBuildIdentity? = null,
    val headUnitProfile: com.geekplay.vehicle.HeadUnitProfile? = null,
    val locationSource: com.geekplay.platform.android.location.AndroidVehicleLocationSource? = null,
    val locationReporting: LocationSharingState? = null,
    val wirelessAutoConnectDevices: WirelessAutoConnectDeviceStore? = null,
    val appUpdateController: com.geekplay.update.AppUpdateController? = null,
    val usageStatistics: com.geekplay.usage.UsageStatistics? = null,
)
