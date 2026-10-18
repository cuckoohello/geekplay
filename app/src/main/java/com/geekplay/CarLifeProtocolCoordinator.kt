package com.geekplay

import com.geekplay.protocol.carlife.CARLIFE_PROTOCOL_ID
import com.geekplay.ui.host.HostSettingsCommand
import com.geekplay.ui.host.HostConnectionCommand
import com.geekplay.ui.host.HostProtocolCommand
import com.geekplay.ui.host.HostVehicleCommand
import com.geekplay.ui.host.HostMaintenanceCommand
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.hardware.usb.UsbDevice
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import androidx.activity.OnBackPressedCallback
import com.geekplay.protocol.carlife.AndroidCarLifeStartupPrerequisiteController
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.protocol.carlife.CarLifeStartupPrerequisiteEvent
import com.geekplay.application.ProjectionPhase
import com.geekplay.configuration.HostUiId
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProjectionAudioSettings
import com.geekplay.configuration.ProjectionPerformanceSettings
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProjectionProblem
import com.geekplay.media.host.AndroidHostPointerFrameMapper
import com.geekplay.media.host.HostPointerAction
import com.geekplay.media.host.HostProtocolPresentationMountController
import com.geekplay.protocol.carlife.CarLifeFailure
import com.geekplay.protocol.carlife.CarLifeLaunchRequest
import com.geekplay.protocol.carlife.CarLifeStatus
import com.geekplay.recovery.ProjectionRecoveryState
import com.geekplay.recovery.sourceMethodOrNull
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostCommandCallbacks
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostUiCallbacks
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostUiState
import com.geekplay.ui.host.HostVideoOutput
import com.geekplay.ui.host.HostVideoSurfaceListener
import com.geekplay.vehicle.DisplaySize
import java.io.Closeable
import java.util.concurrent.Executors

internal class CarLifeProtocolCoordinator(
    private val activity: ProjectionHostActivity,
) : ContextWrapper(activity), HostProtocolCoordinator {
    override val protocolId: ProtocolId = CARLIFE_PROTOCOL_ID
    private val window
        get() = activity.window
    private val isDestroyed: Boolean
        get() = activity.isDestroyed
    private val isFinishing: Boolean
        get() = activity.isFinishing
    private val onBackPressedDispatcher
        get() = activity.onBackPressedDispatcher

    private fun setContentView(view: View) = activity.setContentView(view)
    private fun runOnUiThread(action: () -> Unit) = activity.runOnUiThread(action)
    private fun finish() = activity.finish()
    private fun finishAndRemoveTask() = activity.finishAndRemoveTask()
    private val settingsController
        get() = activity.hostStore.settings
    private val projectionApplication
        get() = activity.hostStore.projectionApplication
    private val connectionDiscoveryPresenter
        get() = activity.hostStore.connectionDiscoveryPresenter
    private val settingsSupportController
        get() = activity.hostStore.settingsSupportController
    private val presentationMountController
        get() = activity.hostStore.presentationMountController
    private val statusPresenter = CarLifeStatusPresenter(this)
    private val failurePresenter = CarLifeFailurePresenter(this)
    private val connectionPresenter = CarLifeConnectionPresenter()
    private val manualHotspotErrorPresenter = ManualHotspotErrorPresenter(this)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "carlife-host-io").apply { isDaemon = true }
    }
    private val hostLoggerDelegate = lazy {
        HostSessionLogger(
            context = this,
            mainHandler = mainHandler,
            shell = { hostUi },
            visible = { hostSettings.debugLogsEnabled && !settingsOpen },
            fileName = "carlife.log",
        )
    }
    private val hostLogger: HostSessionLogger
        get() = hostLoggerDelegate.value

    private val productSettings
        get() = settingsController.draftProduct
    private val protocolSettings
        get() = settingsController.draftProtocol
    private val projectionSettings
        get() = productSettings.projection
    private val hostSettings
        get() = productSettings.host
    private val audioSettings
        get() = productSettings.audio
    private val performanceSettings
        get() = productSettings.performance
    private val networkSettings
        get() = productSettings.networkFor(effectiveCarLifeMethod())
    private val uiMode: HostUiId
        get() = hostSettings.uiMode
    private val mountedSettingsPersistImmediately: Boolean
        get() =
            activity.hostStore.hostUiCatalog
                .require(activity.hostStore.uiMountController.mountedProviderId ?: uiMode)
                .settingsPersistImmediately
    private val settingsOpen: Boolean
        get() = settingsController.isEditing
    private var systemDarkMode = false
    private val connectionStart = ProtocolConnectionStartState(
        protocolId = protocolId,
        usbMethod = CarLifeConnectionMethods.USB,
    )
    private val uiMountController
        get() = activity.hostStore.uiMountController
    private val hostUi: HostUiShell?
        get() = uiMountController.current
    private val hostObservations = mutableListOf<Closeable>()
    private val sessionControllerDelegate = lazy {
        CarLifeSessionController(
            application = projectionApplication,
            presentations = presentationMountController,
            mainHandler = mainHandler,
            worker = ioExecutor,
            warningTimeoutMillis = SESSION_CLOSE_TIMEOUT_MILLIS,
            observer = object : CarLifeSessionControllerObserver {
                override fun onSessionAttached(displaySize: DisplaySize) {
                    connectionStart.markStartConsumed()
                    displayController.attach(displaySize)
                }

                override fun onSessionEnded(disposition: CarLifeSessionEndDisposition) {
                    when (disposition) {
                        CarLifeSessionEndDisposition.RECOVERY_HANDOFF -> render()
                        CarLifeSessionEndDisposition.STOPPED -> {
                            if (!isDestroyed && !switchingProtocol) {
                                setStage(
                                    getString(R.string.carlife_status_session_ended),
                                    attention = true,
                                )
                            }
                        }
                    }
                }

                override fun onTransportError(error: CarLifeFailure) {
                    showFailure(error)
                }

                override fun onDebugLog(message: String) {
                    appendLog(message)
                }

                override fun onStatus(status: CarLifeStatus) {
                    if (status is CarLifeStatus.Failed) {
                        showFailure(status.error)
                        return
                    }
                    val presentation = statusPresenter.present(status) ?: return
                    presentation.wirelessNetworkSummary?.let {
                        connectionPresenter.updateWirelessNetworkSummary(it)
                    }
                    presentation.videoGeometry?.let { hostUi?.setVideoGeometry(it) }
                    presentation.stage?.let(::setStage)
                }

                override fun onScreenStreamChanged(active: Boolean) {
                    render()
                }
            },
        )
    }
    private val sessionController: CarLifeSessionController
        get() = sessionControllerDelegate.value
    private val stopTransactionController =
        CarLifeStopTransactionController(
            canStart = {
                !isDestroyed &&
                    !sessionController.stopInProgress
            },
            stopSession = { callback -> sessionController.stop(callback) },
            onStarting = ::onStopTransactionStarting,
            onCompleted = ::onStopTransactionCompleted,
        )
    private val switchingProtocol: Boolean
        get() = stopTransactionController.switchingProtocol
    private val recoveryUiController =
        ProjectionRecoveryUiController(
            context = this,
            acceptsMethod = { method ->
                method == CarLifeConnectionMethods.WIFI_DIRECT
            },
            application = projectionApplication,
            warningTimeoutMillis = SESSION_CLOSE_TIMEOUT_MILLIS,
            confirmationTitleResource = R.string.carlife_recovery_confirm_title,
            confirmationMessageResource = R.string.carlife_recovery_confirm_message,
            confirmationActionResource = R.string.projection_recovery_confirm_action,
            confirmationCancelResource = R.string.settings_cancel,
            stoppingMessageResource = R.string.carlife_recovery_stopping,
            reconnectingMessageResource = R.string.carlife_recovery_reconnecting,
            postToUi = ::runOnUiThread,
            canPresent = { !isFinishing && !isDestroyed },
            onStage = { message, attention ->
                setStage(message, attention = attention)
            },
            onReconnect = { recovery ->
                recovery?.let(::maybeStartRecoveryReconnect)
            },
        )
    private val controllerRestoreConfirmation =
        ProjectionControllerRestoreConfirmationController(
            context = this,
            settingsSupport = settingsSupportController,
            onUnavailable = ::render,
        )
    private val exitConfirmation =
        ApplicationExitConfirmationController(
            context = this,
            canShow = {
                !switchingProtocol && !sessionController.stopInProgress
            },
            onConfirm = ::exitApplication,
        )
    private val touchController = CarLifeTouchController()
    private val displayController = CarLifeDisplayController(
        settingsOpen = { settingsOpen },
        activeSessionSize = { sessionController.displaySize },
        onChanged = { change ->
            if (change.shouldRestartSession) {
                restartCarLifeForDisplayChange()
            } else {
                maybePrepareCurrentDevice()
            }
        },
    )
    private val wirelessLaunchRequestFactory by lazy {
        CarLifeWirelessLaunchRequestFactory(
            context = this,
            productDisplayName = activity.hostStore.productIdentity.displayName,
            networkAdapterFactory = activity.hostStore.headUnitNetworkFactory,
            bluetoothAdapterFactory = activity.hostStore.wirelessBluetoothFactory,
            onRememberedDeviceChanged = {
                mainHandler.post {
                    if (!isDestroyed) {
                        connectionDiscoveryPresenter.reloadCached(
                            CarLifeConnectionMethods.WIFI_DIRECT,
                        )
                    }
                }
            },
        )
    }
    private val usbHost = CarLifeUsbHostController(
        context = this,
        mainHandler = mainHandler,
        worker = ioExecutor,
        observer = object : CarLifeUsbHostObserver {
            override fun onDeviceReady(device: UsbDevice) = startSession(device)

            override fun onPermissionRequested() {
                setStage(getString(R.string.carlife_status_requesting_usb_permission))
            }

            override fun onPermissionDenied() {
                setStage(
                    getString(R.string.carlife_status_requesting_usb_permission),
                    attention = true,
                )
            }

            override fun onSwitchingToAccessory() {
                setStage(getString(R.string.carlife_status_switching_aoa))
            }

            override fun onWaitingForAccessory() {
                setStage(getString(R.string.carlife_status_waiting_reenumeration))
            }

            override fun onDetached(transitionExpected: Boolean) {
                if (
                    sessionController.activeMethod
                        ?.let(activity.hostStore.protocolCatalog::method)
                        ?.kind == ConnectionMethodKind.WIRELESS
                ) return
                if (transitionExpected) {
                    setStage(getString(R.string.carlife_status_waiting_reenumeration))
                } else {
                    stopTransactionController.usbDetached()
                }
            }

            override fun onFailure(failure: CarLifeFailure) = showFailure(failure)
        },
        isCancelled = {
            switchingProtocol ||
                settingsOpen ||
                connectionStart.pausedByUser ||
                !projectionSettings.isMethodEnabled(effectiveCarLifeMethod()) ||
                isDestroyed ||
                effectiveCarLifeMethodKind() != ConnectionMethodKind.USB ||
                displayController.size == null ||
                !startupPrerequisites.state.readyToStart
        },
    )

    private val startupPrerequisites =
        AndroidCarLifeStartupPrerequisiteController(
            activity = activity,
            onEvent = ::onStartupPrerequisiteEvent,
        )


    override fun onCreate(intent: Intent) {
        hostLogger.initialize()
        systemDarkMode =
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
        loadSettings()
        hostObservations += connectionDiscoveryPresenter.observe {
            if (isDestroyed) return@observe
            render()
            val carLife = connectionDiscoveryPresenter.snapshot(
                CarLifeConnectionMethods.WIFI_DIRECT,
            )
            if (carLife?.refreshing == false && connectionStart.wirelessStartRequested) {
                maybePrepareCurrentDevice()
            }
        }
        val resumingCarLifeRecovery =
            projectionApplication.phase == ProjectionPhase.RECOVERING &&
                projectionApplication.recoveryState.sourceMethodOrNull() ==
                CarLifeConnectionMethods.WIFI_DIRECT
        val launchTarget = intent.projectionLaunchTargetFor(
            protocolId,
            ProjectionLaunchTrigger.USER_OPEN,
            ProjectionLaunchTrigger.USER_START,
            ProjectionLaunchTrigger.WIRELESS_AUTO_START,
            ProjectionLaunchTrigger.USB_ATTACH,
            ProjectionLaunchTrigger.RECOVERY_RESUME,
            ProjectionLaunchTrigger.USER_RETURN,
        )
        launchTarget?.let(::adoptLaunchTarget)
        if (
            projectionSettings.selectedProtocol != protocolId &&
            !connectionStart.usbLaunch &&
            !resumingCarLifeRecovery
        ) {
            finish()
            return
        }
        connectionStart.configure(
            kind = effectiveCarLifeMethodKind(),
            trigger = launchTarget?.trigger,
        )
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        usbHost.register()
        applySystemBars()
        setContentView(buildContentView())
        hostObservations += settingsSupportController.observe {
            if (!isFinishing && !isDestroyed) render()
        }
        recoveryUiController.start()
        onBackPressedDispatcher.addCallback(
            activity,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (settingsOpen) {
                        if (hostUi?.navigateSettingsBack() == true) {
                            return
                        } else {
                            cancelSettings()
                        }
                    } else {
                        exitConfirmation.show()
                    }
                }
            },
        )

        startupPrerequisites.refresh()
        startupPrerequisites.requestStartupPrerequisites()

        if (!adoptSession()) {
            if (
                effectiveCarLifeMethodKind() ==
                ConnectionMethodKind.WIRELESS
            ) {
                setStage(
                    getString(R.string.carlife_status_waiting_wireless_phone),
                )
                maybePrepareCurrentDevice()
            } else {
                setStage(
                    getString(R.string.carlife_status_waiting_device),
                )
                usbHost.attach(intent.usbDevice())
                usbHost.prepareCurrent()
            }
        }
    }

    private fun onStartupPrerequisiteEvent(
        event: CarLifeStartupPrerequisiteEvent,
    ) {
        when (event) {
            is CarLifeStartupPrerequisiteEvent.MicrophonePermissionResolved -> {
                appendLog(
                    if (event.granted) {
                        "Microphone permission granted"
                    } else {
                        "Microphone permission denied"
                    },
                )
                maybePrepareCurrentDevice()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        val returnTarget = intent.projectionLaunchTargetFor(
            protocolId,
            ProjectionLaunchTrigger.USER_RETURN,
        )
        if (returnTarget != null && projectionApplication.phase != ProjectionPhase.IDLE) {
            if (settingsOpen) finalizeSettingsForActiveReturn()
            remountHostUi()
            render()
            return
        }
        if (projectionApplication.phase != ProjectionPhase.IDLE) return
        val target = when {
            intent.isUsbProjectionLaunch(CarLifeConnectionMethods.USB) ->
                ProjectionLaunchTarget(
                    CarLifeConnectionMethods.USB,
                    ProjectionLaunchTrigger.USB_ATTACH,
                )
            else -> intent.projectionLaunchTargetFor(
                protocolId,
                ProjectionLaunchTrigger.USER_START,
                ProjectionLaunchTrigger.WIRELESS_AUTO_START,
            )
        } ?: return
        adoptLaunchTarget(target)
        connectionStart.configure(
            kind = effectiveCarLifeMethodKind(),
            trigger = target.trigger,
        )
        if (connectionStart.usbLaunch) usbHost.attach(intent.usbDevice())
        maybePrepareCurrentDevice()
        render()
    }

    override fun onResume() {
        settingsSupportController.refreshDaytimeRunningLight()
        startupPrerequisites.refresh()
        if (projectionApplication.phase == ProjectionPhase.IDLE) {
            refreshWirelessCarLifeCandidates()
        }
        maybePrepareCurrentDevice()
    }

    override fun onConfigurationChanged(configuration: Configuration) {
        val previousHostDark = hostSettings.appearance.resolveDark(systemDarkMode)
        systemDarkMode =
            configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
        if (previousHostDark != hostSettings.appearance.resolveDark(systemDarkMode)) {
            remountHostUi()
        }
        applySystemBars()
        hostUi?.setStageMaxWidth((resources.displayMetrics.widthPixels * 0.78f).toInt())
        hostUi?.videoView?.post {
            val view = hostUi?.videoView ?: return@post
            onProjectionLayoutSizeChanged(view.width, view.height)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (hasFocus) applySystemBars()
    }

    override fun close() {
        usbHost.close()
        hostObservations.forEach(Closeable::close)
        hostObservations.clear()
        recoveryUiController.close()
        controllerRestoreConfirmation.close()
        exitConfirmation.close()
        stopTransactionController.close()
        releaseSurface()
        if (sessionControllerDelegate.isInitialized()) sessionController.close()
        if (hostLoggerDelegate.isInitialized()) hostLogger.close()
        ioExecutor.shutdown()
    }

    private fun loadSettings() {
        val settings = settingsController.currentProduct
        settingsController.setDraft(product = settings)
    }

    private fun adoptLaunchTarget(target: ProjectionLaunchTarget) {
        val method = target.methodKey
        require(method.protocol == protocolId) {
            "CarLife cannot adopt ${method.protocol.value}/${method.method.value}"
        }
        settingsController.editProduct { settings ->
            settings.copy(
                projection = settings.projection.applyingLaunchTarget(target),
            )
        }
        connectionStart.adopt(target)
    }

    private fun buildContentView(): View {
        val shell = uiMountController.mount(
            providerId = uiMode,
            settingsState = buildSettingsUiState(),
            videoOutput = HostVideoOutput.DIRECT_SURFACE,
            callbacks = HostUiCallbacks(
                onTouch = ::onHostTouch,
                onOpenSettings = ::openSettings,
                onRetryConnection = ::retryConnection,
                onLayoutSizeChanged = ::onProjectionLayoutSizeChanged,
                commands = hostCommandCallbacks(),
            ),
        )
        shell.setVideoSurfaceListener(
            object : HostVideoSurfaceListener {
                override fun onSurfaceAvailable(surface: Surface, width: Int, height: Int) {
                    presentationMountController.replaceSurface(surface)
                }

                override fun onSurfaceSizeChanged(width: Int, height: Int) = Unit

                override fun onSurfaceDestroyed(surface: Surface) {
                    presentationMountController.detachSurface(surface)
                }
            },
        )
        shell.setStageMaxWidth((resources.displayMetrics.widthPixels * 0.78f).toInt())
        shell.setLogText(hostLogger.renderedText())
        render()
        return shell.root
    }

    private fun remountHostUi() {
        releaseSurface()
        setContentView(buildContentView())
        applySystemBars()
    }

    private fun releaseSurface() {
        hostUi?.setVideoSurfaceListener(null)
        presentationMountController.clearSurface()
    }

    private fun buildSettingsUiState(): HostSettingsUiState {
        val support = settingsSupportController.uiState()
        return HostSettingsUiState(
            productIdentity = activity.hostStore.productIdentity,
            draft = productSettings,
            protocolSettings = protocolSettings,
            protocolSettingsContributions =
                activity.hostStore.protocolRegistrations.settingsContributions,
            availableHotspotModes =
                activity.hostStore.protocolRegistrations.availableNetworkModes(),
            hotspotSummary =
                if (
                    effectiveCarLifeMethodKind() == ConnectionMethodKind.WIRELESS
                ) {
                    connectionPresenter.state.wirelessNetworkSummary.ifBlank {
                        getString(R.string.carlife_status_preparing_wireless_network)
                    }
                } else {
                    getString(R.string.carlife_settings_wired_usb)
                },
            manualHotspotError = manualHotspotError(),
            daytimeRunningLight = support.daytimeRunningLight,
            headUnitDiagnostics = support.headUnitDiagnostics,
            projectionControllerMaintenance = support.projectionControllerMaintenance,
            appVersionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(),
            canExitApplication = true,
            connection = buildConnectionUiState(),
        )
    }

    private fun buildConnectionUiState(): HostConnectionUiState =
        HostConnectionRuntimeSnapshot(
            method = sessionController.activeMethod ?: effectiveCarLifeMethod(),
            applicationPhase = projectionApplication.phase,
            hasSession = sessionController.hasConnection,
            screenStreamActive = sessionController.isScreenStreamActive,
            stopInProgress = sessionController.stopInProgress,
            requiresAttention = connectionPresenter.state.requiresAttention,
            status = connectionPresenter.state.stage.ifBlank {
                getString(R.string.carlife_status_waiting_device)
            },
            problem = connectionPresenter.state.problem,
            retryAvailable = connectionPresenter.state.retryAvailable,
            capabilities = activity.hostStore.protocolRegistrations.capabilities(
                context = this,
                settings = productSettings,
                wiredDisabledReason =
                    getString(R.string.projection_wired_disabled_charge_only),
                wirelessDisabledReason =
                    getString(R.string.projection_wireless_disabled),
            ),
            discovery = connectionDiscoveryPresenter.state,
        ).toUiState()

    private fun onSettingsCommand(command: HostSettingsCommand) {
        when (command) {
            is HostSettingsCommand.SetProtocolEnabled -> {
                applyPreparedSettings(
                    activity.hostStore.settingsCommandController.prepare(
                        command = command,
                        state = buildConnectionUiState(),
                        settings = productSettings,
                        editing = settingsOpen,
                    ),
                )
            }
            is HostSettingsCommand.SetConnectionKindEnabled -> {
                applyPreparedSettings(
                    activity.hostStore.settingsCommandController.prepare(
                        command = command,
                        state = buildConnectionUiState(),
                        settings = productSettings,
                        editing = settingsOpen,
                    ),
                )
            }
            is HostSettingsCommand.ChangeHost -> {
                settingsController.editProduct { it.copy(host = command.value) }
            }
            is HostSettingsCommand.ChangeAudio -> {
                settingsController.editProduct { it.copy(audio = command.value) }
            }
            is HostSettingsCommand.ChangePerformance -> {
                settingsController.editProduct {
                    it.copy(performance = command.value.normalized())
                }
            }
            is HostSettingsCommand.ChangeConnectionPreferences -> {
                if (
                    applyPreparedSettings(
                        activity.hostStore.settingsCommandController.prepare(
                            command = command,
                            state = buildConnectionUiState(),
                            settings = productSettings,
                            editing = settingsOpen,
                        ),
                    )
                ) {
                    render()
                }
            }
            is HostSettingsCommand.ChangeProtocolSettings -> {
                settingsController.setDraft(
                    protocol = protocolSettings.applying(command.change),
                )
            }
            HostSettingsCommand.Persist -> persistSettingsDraft()
            HostSettingsCommand.Save -> saveSettings()
            HostSettingsCommand.Cancel -> cancelSettings()
        }
    }

    private fun applyPreparedSettings(result: PrepareHostSettingsResult): Boolean =
        when (result) {
            is PrepareHostSettingsResult.Ready -> {
                settingsController.setDraft(product = result.settings)
                true
            }
            is PrepareHostSettingsResult.Rejected -> {
                appendLog("Settings command rejected: ${result.reason}")
                false
            }
        }

    private fun onConnectionCommand(command: HostConnectionCommand) {
        when (command) {
            is HostConnectionCommand.SelectProtocol -> {
                val prepared =
                    activity.hostStore.connectionCommandController.prepareProtocolSelection(
                        protocolId = command.protocolId,
                        state = buildConnectionUiState(),
                        settings = productSettings,
                    ) as? PrepareHostConnectionResult.Ready ?: return
                settingsController.setDraft(product = prepared.settings)
                connectionStart.pause()
                if (settingsOpen) {
                    render()
                } else {
                    settingsController.commitProduct(productSettings.normalized())
                    render()
                }
            }
            is HostConnectionCommand.Start -> startProjectionFromHome(command)
            HostConnectionCommand.Disconnect -> disconnectProjectionFromSettings()
            HostConnectionCommand.ReturnToProjection -> returnToProjection()
            is HostConnectionCommand.SelectCandidate -> {
                connectionDiscoveryPresenter.selectCandidate(
                    method = command.methodKey,
                    candidateId = command.candidateId,
                ) {
                    render()
                }
            }
            is HostConnectionCommand.RefreshCandidates ->
                connectionDiscoveryPresenter.refreshCandidates(command.methodKey)
        }
    }

    private fun onVehicleCommand(command: HostVehicleCommand) {
        when (command) {
            is HostVehicleCommand.SetDaytimeRunningLight ->
                settingsSupportController.setDaytimeRunningLightEnabled(command.enabled)
        }
    }

    private fun onMaintenanceCommand(command: HostMaintenanceCommand) {
        settingsSupportController.submitMaintenance(
            command = command,
            onRestoreRequested = ::confirmRestoreOriginalProjectionController,
            onExitRequested = exitConfirmation::show,
            onExternalActivityFailure = { error ->
                appendLog(
                    "System settings are unavailable: " +
                        (error.message ?: error.javaClass.simpleName),
                )
            },
        )
    }

    private fun onProtocolCommand(command: HostProtocolCommand) {
        appendLog(
            "Protocol command for ${command.protocolId.value} is unavailable from CarLife",
        )
    }

    private fun hostCommandCallbacks() = HostCommandCallbacks(
        settings = ::onSettingsCommand,
        connection = ::onConnectionCommand,
        protocol = ::onProtocolCommand,
        vehicle = ::onVehicleCommand,
        maintenance = ::onMaintenanceCommand,
    )

    private fun openSettings() {
        if (settingsOpen || switchingProtocol) return
        settingsController.beginEdit()
        applySystemBars()
        render()
        refreshWirelessCarLifeCandidates()
    }

    private fun refreshWirelessCarLifeCandidates() {
        connectionDiscoveryPresenter.refreshCandidates(
            CarLifeConnectionMethods.WIFI_DIRECT,
        )
    }

    private fun confirmRestoreOriginalProjectionController() {
        controllerRestoreConfirmation.show()
    }

    private fun startProjectionFromHome(intent: HostConnectionCommand.Start) {
        if (
            switchingProtocol ||
            sessionController.stopInProgress ||
            projectionApplication.phase != ProjectionPhase.IDLE
        ) {
            return
        }
        if (settingsOpen && manualHotspotError() != null) {
            render()
            return
        }
        val prepared = activity.hostStore.connectionCommandController.prepareStart(
            intent = intent,
            state = buildConnectionUiState(),
            settings = productSettings,
        ) as? PrepareHostConnectionResult.Ready ?: return
        val nextProjection = prepared.settings.projection
        val kind = prepared.capability.kind
        settingsController.setDraft(product = prepared.settings)
        connectionStart.startFromHome(
            kind = kind,
            startsOwnedProtocol = intent.protocol == protocolId,
        )
        if (settingsOpen) {
            saveSettings()
            return
        }
        settingsController.commitProduct(
            productSettings.normalized(),
        )
        render()
        if (
            switchProtocolIfNeeded(
                projection = nextProjection,
                trigger = ProjectionLaunchTrigger.USER_START,
            )
        ) return
        maybePrepareCurrentDevice()
    }

    private fun returnToProjection() {
        if (!settingsOpen) return
        saveSettings()
    }

    private fun disconnectProjectionFromSettings() {
        stopTransactionController.disconnect()
    }

    private fun manualHotspotError(): String? {
        return manualHotspotErrorPresenter.present(
            product = productSettings,
            catalog = activity.hostStore.protocolCatalog,
        )
    }

    private fun cancelSettings() {
        settingsController.cancelDraft()
        remountHostUi()
        maybePrepareCurrentDevice()
    }

    private fun saveSettings() {
        if (manualHotspotError() != null) {
            render()
            return
        }
        val next = productSettings.normalized()
        val commit = settingsController.saveDraft(next, protocolSettings)
        applySystemBars()
        if (
            switchProtocolIfNeeded(
                projection = next.projection,
                trigger = ProjectionLaunchTrigger.USER_START,
            )
        ) return
        val impact = commit.impact
        if (impact.remountHostUi) remountHostUi() else render()
        if (impact.restartProjection) {
            restartCarLife(clearVideoGeometry = false)
        } else {
            maybePrepareCurrentDevice()
        }
    }

    private fun persistSettingsDraft() {
        if (!settingsOpen || manualHotspotError() != null) return
        settingsController.persistDraft(productSettings.normalized(), protocolSettings)
    }

    private fun finalizeSettingsForActiveReturn() {
        if (!mountedSettingsPersistImmediately) {
            settingsController.cancelDraft()
            return
        }
        val draftIsValid = manualHotspotError() == null
        val next =
            if (draftIsValid) productSettings.normalized()
            else settingsController.currentProduct
        val protocol =
            if (draftIsValid) protocolSettings
            else settingsController.currentProtocol
        val commit = settingsController.saveDraft(next, protocol)
        applySystemBars()
        if (commit.impact.restartProjection) restartCarLife(clearVideoGeometry = false)
    }

    private fun restartCarLifeForDisplayChange() =
        restartCarLife(clearVideoGeometry = true)

    private fun restartCarLife(clearVideoGeometry: Boolean) {
        if (
            projectionSettings.selectedProtocol == protocolId
        ) {
            stopTransactionController.restartSession(clearVideoGeometry)
        }
    }

    private fun onStopTransactionStarting(operation: CarLifeStopOperation) {
        appendLog("Stopping CarLife: ${operation.reason}")
        when (operation) {
            is CarLifeStopOperation.RestartSession -> {
                if (operation.clearVideoGeometry) hostUi?.setVideoGeometry(null)
                setStage(getString(R.string.projection_status_disconnecting))
            }
            CarLifeStopOperation.Disconnect -> {
                connectionStart.pause()
                setStage(getString(R.string.projection_status_disconnecting))
            }
            is CarLifeStopOperation.SwitchProtocol,
            CarLifeStopOperation.UsbDetached,
            CarLifeStopOperation.ExitApplication,
            -> Unit
        }
    }

    private fun onStopTransactionCompleted(completion: CarLifeStopCompletion) {
        appendLog(
            "CarLife stop completed: ${completion.operation.reason}; " +
                "result=${completion.result}",
        )
        if (!completion.clean) {
            when (completion.operation) {
                CarLifeStopOperation.ExitApplication -> {
                    if (!isDestroyed) finishAndRemoveTask()
                }
                else -> {
                    val code = when (completion.operation) {
                        is CarLifeStopOperation.SwitchProtocol -> "CL-900"
                        is CarLifeStopOperation.RestartSession -> "CL-902"
                        CarLifeStopOperation.Disconnect -> "CL-903"
                        CarLifeStopOperation.UsbDetached -> "CL-904"
                        CarLifeStopOperation.ExitApplication -> error("Handled above")
                    }
                    setStage(
                        getString(R.string.carlife_status_failed, code),
                        attention = true,
                    )
                }
            }
            return
        }
        when (val operation = completion.operation) {
            is CarLifeStopOperation.RestartSession -> startCarLifeAfterRestart()
            is CarLifeStopOperation.SwitchProtocol -> {
                if (!isDestroyed) activity.switchProtocol(operation.target)
            }
            CarLifeStopOperation.Disconnect -> {
                connectionPresenter.updateWirelessNetworkSummary(
                    getString(R.string.carlife_status_wireless_network_stopped),
                )
                setStage(getString(R.string.projection_status_disconnected))
            }
            CarLifeStopOperation.UsbDetached ->
                setStage(getString(R.string.carlife_status_waiting_device))
            CarLifeStopOperation.ExitApplication -> {
                if (!isDestroyed) finishAndRemoveTask()
            }
        }
    }

    private fun startCarLifeAfterRestart() {
        if (
            isDestroyed ||
            switchingProtocol ||
            projectionSettings.selectedProtocol != protocolId
        ) {
            return
        }
        when (effectiveCarLifeMethodKind()) {
            ConnectionMethodKind.WIRELESS ->
                createWirelessLaunchRequest()?.let(::startSession)
            ConnectionMethodKind.USB ->
                usbHost.readyDevice()?.let(::startSession) ?: maybePrepareCurrentDevice()
        }
    }

    private fun onProjectionLayoutSizeChanged(width: Int, height: Int) {
        displayController.measure(width, height)
    }

    private fun switchProtocolIfNeeded(
        projection: ProjectionSettings,
        trigger: ProjectionLaunchTrigger,
    ): Boolean =
        when (
            val decision = activity.hostStore.connectionCommandController.resolveDestination(
                currentProtocol = protocolId,
                activeMethod = sessionController.activeMethod,
                projection = projection,
                trigger = trigger,
            )
        ) {
            HostConnectionDestinationDecision.Stay -> false
            is HostConnectionDestinationDecision.Switch -> {
                stopTransactionController.switchProtocol(decision.target)
                true
            }
            is HostConnectionDestinationDecision.Unavailable -> {
                appendLog("Selected protocol is unavailable: ${decision.protocolId.value}")
                setStage(
                    getString(R.string.carlife_status_failed, "CL-901"),
                    attention = true,
                )
                true
            }
        }

    private fun maybePrepareCurrentDevice() {
        if (!projectionSettings.isMethodEnabled(effectiveCarLifeMethod())) return
        val recovery = projectionApplication.recoveryState
        if (
            recovery is ProjectionRecoveryState.Reconnect &&
            recovery.plan.sourceMethod == CarLifeConnectionMethods.WIFI_DIRECT
        ) {
            maybeStartRecoveryReconnect(recovery)
            return
        }
        if (projectionApplication.phase == ProjectionPhase.RECOVERING) return
        if (effectiveCarLifeMethodKind() == ConnectionMethodKind.WIRELESS) {
            if (!connectionStart.wirelessStartRequested) return
            startWirelessSession()
            return
        }
        usbHost.prepareCurrent()
    }

    private fun startSession(device: UsbDevice) {
        startSession(
            CarLifeLaunchRequest(
                usbDevice = device,
                connectionMethod = CarLifeConnectionMethods.USB,
                displaySize = displayController.size ?: return,
                microphoneEnabled =
                    startupPrerequisites.state.microphoneAvailable,
                navigationAudioPolicy = audioSettings.navigationAudioPolicy,
                mainMediaAudioBufferDurationMs =
                    performanceSettings.mainMediaAudioBufferDurationMs,
                targetVideoFrameRate = performanceSettings.targetVideoFrameRate,
            ),
        )
    }

    private fun startWirelessSession() {
        if (
            switchingProtocol ||
            settingsOpen ||
            connectionStart.pausedByUser ||
            !projectionSettings.isMethodEnabled(effectiveCarLifeMethod()) ||
            displayController.size == null ||
            !startupPrerequisites.state.readyToStart ||
            sessionController.hasConnection
        ) {
            return
        }
        connectionPresenter.clearWirelessNetworkSummary()
        val request = createWirelessLaunchRequest() ?: return
        connectionStart.markStartConsumed()
        startSession(request)
    }

    private fun createWirelessLaunchRequest(): CarLifeLaunchRequest? {
        val size = displayController.size ?: return null
        return wirelessLaunchRequestFactory.create(
            connectionMethod = effectiveCarLifeMethod(),
            displaySize = size,
            microphoneEnabled = startupPrerequisites.state.microphoneAvailable,
            navigationAudioPolicy = audioSettings.navigationAudioPolicy,
            mainMediaAudioBufferDurationMs =
                performanceSettings.mainMediaAudioBufferDurationMs,
            targetVideoFrameRate = performanceSettings.targetVideoFrameRate,
            networkSettings = networkSettings,
            selectedCandidateId =
                connectionDiscoveryPresenter.state.selectedCandidateId(
                    CarLifeConnectionMethods.WIFI_DIRECT,
                ),
            discovery =
                connectionDiscoveryPresenter.snapshot(
                    CarLifeConnectionMethods.WIFI_DIRECT,
                ),
        )
    }

    private fun effectiveCarLifeMethod(): com.geekplay.projection.ConnectionMethodKey =
        connectionStart.effectiveMethod(projectionSettings)

    private fun effectiveCarLifeMethodKind(): ConnectionMethodKind =
        requireNotNull(
            activity.hostStore.protocolCatalog.method(
                effectiveCarLifeMethod(),
            ),
        ).kind

    private fun startSession(request: CarLifeLaunchRequest) {
        if (
            !projectionSettings.isMethodEnabled(effectiveCarLifeMethod()) ||
            displayController.size == null ||
            sessionController.hasConnection ||
            sessionController.stopInProgress
        ) {
            request.wirelessEndpointProvider?.close()
            return
        }
        if (projectionApplication.phase == ProjectionPhase.IDLE) {
            setStage(
                getString(R.string.carlife_status_starting),
            )
        }
        when (val outcome = sessionController.start(request)) {
            CarLifeSessionStartOutcome.Attached,
            CarLifeSessionStartOutcome.Unavailable,
            -> Unit
            is CarLifeSessionStartOutcome.Failed -> showFailure(outcome.error)
        }
    }

    private fun adoptSession(): Boolean =
        sessionController.adopt()

    private fun showFailure(error: Throwable) {
        showFailure(failurePresenter.present(error))
    }

    private fun showFailure(failure: CarLifeFailure) {
        showFailure(failurePresenter.present(failure))
    }

    private fun showFailure(presentation: CarLifeFailurePresentation) {
        if (presentation.clearUsbTransitionTimeout) usbHost.clearTransitionTimeout()
        appendLog(presentation.logMessage)
        setStage(
            presentation.stage,
            attention = true,
            retryAvailable = presentation.problem.retryable,
            problem = presentation.problem,
        )
    }

    private fun setStage(
        value: String,
        attention: Boolean = false,
        retryAvailable: Boolean = false,
        problem: ProjectionProblem? = null,
    ) {
        connectionPresenter.updateStage(
            stage = value,
            requiresAttention = attention,
            retryAvailable = retryAvailable,
            problem = problem,
        )
        appendLog(value)
        render()
    }

    private fun maybeStartRecoveryReconnect(
        recovery: ProjectionRecoveryState.Reconnect,
    ) {
        if (
            recovery.plan.sourceMethod != CarLifeConnectionMethods.WIFI_DIRECT ||
            switchingProtocol ||
            settingsOpen ||
            displayController.size == null ||
            !startupPrerequisites.state.readyToStart ||
            sessionController.hasConnection
        ) {
            return
        }
        val request = createWirelessLaunchRequest() ?: return
        when (
            val outcome = sessionController.startRecovery(
                caseId = recovery.caseId,
                request = request,
            )
        ) {
            CarLifeSessionStartOutcome.Attached,
            CarLifeSessionStartOutcome.Unavailable,
            -> Unit
            is CarLifeSessionStartOutcome.Failed -> showFailure(outcome.error)
        }
    }

    private fun retryConnection() {
        if (
            !connectionPresenter.state.retryAvailable ||
            switchingProtocol ||
            settingsOpen ||
            sessionController.stopInProgress
        ) {
            return
        }
        connectionStart.retry(effectiveCarLifeMethodKind())
        setStage(getString(R.string.carlife_status_retrying))
        maybePrepareCurrentDevice()
    }

    private fun render() {
        if (settingsOpen) {
            hostUi?.renderSettings(buildSettingsUiState())
        }
        hostUi?.render(
            HostUiState(
                settingsOpen = settingsOpen,
                safeAreaEditorOpen = false,
                debugLogsEnabled = hostSettings.debugLogsEnabled,
                projection = connectionStart.projectionForDisplay(projectionSettings),
                connection = buildConnectionUiState(),
            ),
        )
    }

    private fun appendLog(message: String) {
        if (message.isBlank()) return
        hostLogger.append(message)
    }

    private fun onHostTouch(view: View, event: MotionEvent): Boolean {
        if (settingsOpen) return true
        val bounds = hostUi?.videoContentBounds
        return when (touchController.onTouch(event, bounds)) {
            CarLifeTouchAction.FORWARD_TO_PROJECTION -> {
                presentationMountController.sendPointerFrame(
                    AndroidHostPointerFrameMapper.map(
                        event = event,
                        viewWidth = view.width,
                        viewHeight = view.height,
                        contentBounds = bounds,
                    ),
                )
                true
            }
            CarLifeTouchAction.CONSUME -> true
            CarLifeTouchAction.CANCEL_PROJECTION_AND_OPEN_SETTINGS -> {
                presentationMountController.sendPointerFrame(
                    AndroidHostPointerFrameMapper.map(
                        event = event,
                        viewWidth = view.width,
                        viewHeight = view.height,
                        contentBounds = bounds,
                        actionOverride = HostPointerAction.CANCEL,
                    ),
                )
                openSettings()
                true
            }
        }
    }

    private fun exitApplication() {
        stopTransactionController.exitApplication()
    }

    private fun applySystemBars() {
        val visibility = resolveHostSystemBarsVisibility(
            settingsKeepSystemBarsVisible =
                activity.hostStore.hostUiCatalog
                    .require(uiMode)
                    .settingsKeepSystemBarsVisible,
            settingsOpen = settingsOpen,
            configuredHideTopBar = hostSettings.hideTopBar,
            configuredHideBottomBar = hostSettings.hideBottomBar,
        )
        HostSystemBars.apply(
            window = window,
            hideTopBar = visibility.hideTopBar,
            hideBottomBar = visibility.hideBottomBar,
            darkBackground = hostSettings.appearance.resolveDark(systemDarkMode),
        )
    }

    private companion object {
        const val TAG = "CarLifeHost"
        const val SESSION_CLOSE_TIMEOUT_MILLIS = 4_000L
    }
}
