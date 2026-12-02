package com.geekplay

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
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
import com.geekplay.platform.android.input.AndroidVehicleInputAdapter
import com.geekplay.platform.android.audio.AndroidMediaMuteState
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.ui.host.HostConnectionCapability
import com.geekplay.ui.host.HostConnectionUiState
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
import java.io.Closeable

/** Protocol-owned lifecycle delegate mounted by the one canonical Android host. */
internal interface HostProtocolCoordinator : Closeable {
    val protocolId: ProtocolId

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
    val projectionApplication: ProjectionApplication = composition.projectionApplication
    val settings by lazy {
        HostSettingsController(
            persistence = composition.settingsStore,
        )
    }
    private val settingsSupportControllerDelegate = lazy {
        HostSettingsSupportController(
            context = activity,
            daytimeRunningLight = composition.daytimeRunningLightCoordinator,
            maintenance = composition.projectionControllerMaintenanceCoordinator,
            projectionPhase = projectionApplication::phase,
        )
    }
    private val settingsSupportController: HostSettingsSupportController
        get() = settingsSupportControllerDelegate.value
    private val projectionControllerConfirmationDelegate = lazy {
        ProjectionControllerRestoreConfirmationController(
            context = activity,
            settingsSupport = settingsSupportController,
            sourceMethod = {
                settings.draftProduct.projection.methodKeyFor(
                    settings.draftProduct.projection.selectedProtocol,
                )
            },
        )
    }
    private val projectionControllerConfirmation: ProjectionControllerRestoreConfirmationController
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
    private val hudSupported = composition.hudSupported

    fun beginSettingsEdit() = settings.beginEdit(navigationAudioAdapter.readPolicy())

    fun acceptsProjectionVoice(): Boolean =
        settings.currentProduct.host.voiceKeyTakeoverEnabled &&
            activity.hasWindowFocus() && !settings.isEditing && delegate?.projectionScreenActive == true &&
            projectionApplication.activeMethod?.protocol == delegate?.protocolId

    fun submitVehicleInput(input: VehicleInput): Boolean =
        (!input.isVoiceActivation() || acceptsProjectionVoice()) && projectionApplication.submit(input)
    val wirelessBluetoothFactory = composition.wirelessBluetoothFactory
    private val protocolRegistrations = composition.protocolRegistrations
    private val protocolCatalog = composition.protocolCatalog
    private val connectionDiscoveryPresenterDelegate = lazy {
        HostConnectionDiscoveryPresenter(
            controller = composition.connectionDiscoveryController,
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
        GeekPlayUiMountController(activity)
    }
    private val uiMountController: GeekPlayUiMountController
        get() = uiMountControllerDelegate.value
    val mountedHostUi: HostUiShell?
        get() = uiMountController.current

    fun mountHostUi(
        settingsState: HostSettingsUiState,
        videoOutput: HostVideoOutput,
        callbacks: HostUiCallbacks,
        settingsNavigationDestination: String? = null,
    ): HostUiShell =
        uiMountController.mount(
            settingsState = settingsState,
            videoOutput = videoOutput,
            callbacks = callbacks,
            settingsNavigationDestination = settingsNavigationDestination,
        )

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

    fun protocolRegistration(protocolId: ProtocolId): HostProtocolRegistration? =
        protocolRegistrations.registration(protocolId)

    fun mount(delegate: HostProtocolCoordinator) {
        check(this.delegate == null) { "HostStore already has a protocol delegate" }
        this.delegate = delegate
    }

    fun onCreate(intent: Intent) {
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
    fun onNewIntent(intent: Intent) = requireDelegate().onNewIntent(intent)
    fun onResume() {
        if (settingsSupportControllerDelegate.isInitialized()) {
            settingsSupportController.refreshDaytimeRunningLight()
        }
        mediaMuteState.observe {
            if (!activity.isFinishing && !activity.isDestroyed) {
                delegate?.onMediaMuteStateChanged()
            }
        }
        requireDelegate().onResume()
    }
    fun onStop() {
        mediaMuteState.stopObserving()
        requireDelegate().onStop()
    }
    fun onConfigurationChanged(configuration: Configuration) =
        requireDelegate().onConfigurationChanged(configuration)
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
            manualHotspotError = manualHotspotError,
            daytimeRunningLight = support.daytimeRunningLight,
            projectionControllerMaintenance = support.projectionControllerMaintenance,
            steeringWheelLearningCommand = steeringWheelLearningCommand,
            appVersionName = appVersionName,
            canExitApplication = true,
            connection = connection,
            canEnableMicrophone = android.os.Build.VERSION.SDK_INT >= 23 &&
                !wirelessPermissions.granted(listOf(android.Manifest.permission.RECORD_AUDIO)),
            canEnableNotificationControls = android.os.Build.VERSION.SDK_INT >= 33 &&
                !wirelessPermissions.granted(listOf(android.Manifest.permission.POST_NOTIFICATIONS)),
        )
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
        return snapshot.copy(stopInProgress = snapshot.stopInProgress || projectionApplication.userDisconnectInProgress)
            .toUiState(
                capabilities = capabilities,
                discovery = connectionDiscoveryPresenter.state.copy(
                    permissionRequiredMethods = capabilities.filter { capability ->
                        capability.initiation == com.geekplay.projection.ConnectionInitiation.SELECT_DEVICE &&
                            !wirelessPermissions.granted(permissionsFor(capability.methodKey, discoveryOnly = true))
                    }.mapTo(linkedSetOf()) { it.methodKey },
                ),
            )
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

    private var appliedSystemBars: Pair<HostSystemBarsVisibility, Boolean>? = null
    var projectionWindowPreparing: Boolean = false
        private set

    fun prepareProjectionWindow(): Boolean {
        val target = systemBarsVisibility(connectionActive = true)
        if (appliedSystemBars?.first == target) return false
        projectionWindowPreparing = true
        applySystemBars(force = false)
        return true
    }

    fun finishProjectionWindowPreparation(start: () -> Unit) {
        try {
            start()
        } finally {
            projectionWindowPreparing = false
            applySystemBars(force = false)
        }
    }

    fun renderHostUi(state: () -> HostUiState) {
        val shell = mountedHostUi ?: return
        val snapshot = state()
        if (!snapshot.connection.connectEnabled) cancelSteeringWheelLearning()
        shell.render(snapshot)
        applySystemBars(force = false)
    }

    /** Focus and configuration events can require reapplying identical window flags. */
    fun applySystemBars() = applySystemBars(force = true)

    private fun systemBarsVisibility(connectionActive: Boolean): HostSystemBarsVisibility {
        val host = settings.draftProduct.host
        return resolveHostSystemBarsVisibility(
            settingsOpen = settings.isEditing,
            configuredHideTopBar = host.hideTopBar,
            configuredHideBottomBar = host.hideBottomBar,
            connectionActive = settings.isEditing || connectionActive,
        )
    }

    private fun applySystemBars(force: Boolean) {
        val host = settings.draftProduct.host
        val visibility = systemBarsVisibility(
            connectionActive = projectionWindowPreparing ||
                projectionApplication.phase != ProjectionPhase.IDLE,
        )
        val darkBackground = host.appearance.resolveDark(
            isDarkMode(activity.resources.configuration.uiMode),
        )
        val presentation = visibility to darkBackground
        if (!force && appliedSystemBars == presentation) return
        HostSystemBars.apply(
            window = activity.window,
            hideTopBar = visibility.hideTopBar,
            hideBottomBar = visibility.hideBottomBar,
            darkBackground = darkBackground,
        )
        appliedSystemBars = presentation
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

    fun saveSettingsDraft(): HostSettingsCommit {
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
                if (command.value == draft.audio) return true
                val policy = command.value.navigationAudioPolicy
                val applied = runCatching {
                    if (projectionApplication.phase == ProjectionPhase.RUNNING) {
                        projectionApplication.updateNavigationAudioPolicy(policy)
                    } else {
                        navigationAudioAdapter.apply(policy)
                        true
                    }
                }.onFailure { android.util.Log.w("GeekPlayAudio", "Could not apply navigation audio policy", it) }
                    .getOrDefault(false)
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
            is HostSettingsCommand.ChangeLocation -> settings.editProduct { it.copy(location = command.value) }
            is HostSettingsCommand.ChangePerformance ->
                settings.editProduct { it.copy(performance = command.value.normalized()) }
            is HostSettingsCommand.ChangeProtocolSettings ->
                settings.editProtocol { it.applying(command.change) }
            HostSettingsCommand.Persist -> persistSettingsDraft()
            HostSettingsCommand.Save, HostSettingsCommand.Cancel -> Unit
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
            selectedMethod = settings.draftProduct.projection.methodKeyFor(
                settings.draftProduct.projection.selectedProtocol,
            ),
            onRepairRequested = {
                projectionControllerConfirmation.showRepair(onUnavailable)
            },
            onRestoreRequested = {
                projectionControllerConfirmation.show(onUnavailable)
            },
            onExitRequested = applicationExitConfirmation::show,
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
        settings.currentProduct.steeringWheel.toAndroidBindings()

    private fun SteeringWheelSettings.toAndroidBindings():
        com.geekplay.platform.android.input.AndroidVehicleKeyBindings =
        com.geekplay.platform.android.input.AndroidVehicleKeyBindings(keyMappings)

    private fun captureSteeringWheelKey(keyCode: Int): Boolean {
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
        disconnectObservation?.close()
        mediaMuteState.stopObserving()
        if (applicationExitConfirmationDelegate.isInitialized()) {
            applicationExitConfirmation.close()
        }
        protocolObservations.forEach(Closeable::close)
        protocolObservations.clear()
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
)
