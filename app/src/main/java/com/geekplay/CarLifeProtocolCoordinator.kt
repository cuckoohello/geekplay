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
import android.app.AlertDialog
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
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import com.geekplay.protocol.carlife.AndroidCarLifeStartupPrerequisiteController
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.protocol.carlife.CarLifeStartupPrerequisiteEvent
import com.geekplay.application.ProjectionPhase
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProjectionAudioSettings
import com.geekplay.configuration.ProjectionPerformanceSettings
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.projection.ProtocolId
import com.geekplay.usage.UsageNetworkMode
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProjectionProblem
import com.geekplay.media.host.AndroidHostPointerFrameMapper
import com.geekplay.media.host.HostProtocolPresentationMountController
import com.geekplay.protocol.carlife.CarLifeFailure
import com.geekplay.protocol.carlife.CarLifeFailureKind
import com.geekplay.protocol.carlife.CarLifeLaunchRequest
import com.geekplay.protocol.carlife.settings.CarLifeSettings
import com.geekplay.protocol.carlife.CarLifeStatus
import com.geekplay.protocol.carlife.CarLifeVideoTrial
import com.geekplay.protocol.carlife.toProjectionProblem
import com.geekplay.ui.host.HostConnectionStep
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostCommandCallbacks
import com.geekplay.ui.host.EmptyHostProtocolSettingsUiState
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostUiCallbacks
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostUiState
import com.geekplay.ui.host.HostVideoOutput
import com.geekplay.ui.host.HostVideoSurfaceListener
import com.geekplay.ui.host.VideoResolutionLabels
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.input.VehicleInputCommand
import java.util.concurrent.Executors
import kotlin.math.round

internal class CarLifeProtocolCoordinator(
    private val activity: ProjectionHostActivity,
) : ContextWrapper(activity), HostProtocolCoordinator {
    override val projectionScreenActive: Boolean get() = sessionController.isScreenStreamActive
    override val usesHostAudioOutput: Boolean
        get() = !carLifeSettings.carBluetoothAudioEnabled

    override val protocolId: ProtocolId = CARLIFE_PROTOCOL_ID
    override val targetVideoFrameRate: Int get() = carLifeSettings.targetVideoFrameRate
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
    private val presentationMountController
        get() = activity.hostStore.presentationMountController
    private val statusPresenter = CarLifeStatusPresenter(this)
    private val failurePresenter = CarLifeFailurePresenter(this)
    private val connectionPresenter = CarLifeConnectionPresenter()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val smoothnessHint = SmoothnessHint(
        activity,
        mainHandler,
        "carlife_hint_shown",
        R.string.carlife_first_frame_hint,
    )
    private var smoothnessTest: CarLifeSmoothnessTest? = null
    private var smoothnessResult: CarLifeSmoothnessMode? = null
    private val smoothnessPanel = SmoothnessPanel(activity)
    private var smoothnessTrialActive = false
    private var pendingSmoothnessMode: CarLifeSmoothnessMode? = null
    private var pendingSmoothnessTrial: CarLifeVideoTrial? = null
    private var lastUsbDevice: UsbDevice? = null
    private val ioExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "carlife-host-io").apply { isDaemon = true }
    }
    private val hostLoggerDelegate = lazy {
        HostSessionLogger(
            context = this,
            mainHandler = mainHandler,
            shell = { hostUi },
            visible = { hostSettings.debugLogsEnabled && !settingsOpen },
            protocol = SessionLogProtocol.CARLIFE,
        )
    }
    private val hostLogger: HostSessionLogger
        get() = hostLoggerDelegate.value

    private val repairControllerDelegate = lazy {
        ProtocolControllerRepairController(
            context = this,
            maintenance = activity.hostStore.projectionControllerMaintenance,
            runOnUiThread = { task -> runOnUiThread(task) },
            render = ::render,
            log = ::appendLog,
            currentProblem = {
                connectionPresenter.state.problem.takeIf {
                    connectionPresenter.state.requiresAttention
                }
            },
            onRepairOffered = ::onControllerRepairOffered,
            onRepairing = ::onControllerRepairing,
            onRepairFailed = ::onControllerRepairFailed,
            retryConnection = ::retryConnection,
        )
    }
    private val repairController: ProtocolControllerRepairController
        get() = repairControllerDelegate.value


    private val productSettings
        get() = settingsController.draftProduct
    private val protocolSettings
        get() = settingsController.draftProtocol
    private val carLifeSettings
        get() = protocolSettings.require(CarLifeSettings.KEY)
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
    private val settingsOpen: Boolean
        get() = settingsController.isEditing
    private var systemDarkMode = false
    private val connectionStart = ProtocolConnectionStartState(
        protocolId = protocolId,
        usbMethod = CarLifeConnectionMethods.USB,
        onNewAttempt = { kind, trigger ->
            val networkMode = if (kind == ConnectionMethodKind.WIRELESS) {
                productSettings.networkFor(effectiveCarLifeMethod()).wirelessHotspotMode.toUsageNetworkMode()
            } else {
                UsageNetworkMode.USB
            }
            activity.hostStore.recordProjectionAttempt(protocolId, kind, trigger, networkMode)
            hostLogger.beginConnection(effectiveCarLifeMethod(), kind,
                networkSettings.wirelessHotspotMode.takeIf { kind == ConnectionMethodKind.WIRELESS })
        },
    )
    override val connectionPending: Boolean
        get() = connectionStart.startRequested && !projectionApplication.userDisconnected &&
            !connectionPresenter.state.requiresAttention

    private val hostUi: HostUiShell?
        get() = activity.hostStore.mountedHostUi
    private val sessionEventPresenter = CarLifeSessionEventPresenter(
        statusPresenter = statusPresenter,
        connectionPresenter = connectionPresenter,
        onSessionAttachedAccepted = { displaySize ->
            connectionStart.markStartConsumed()
            displayController.attach(displaySize)
            activity.hostStore.attachMediaMetrics()
        },
        shouldPresentStoppedSession = {
            !isDestroyed && !switchingProtocol
        },
        onFailure = ::showFailure,
        log = ::appendLog,
        startActivity = { intent -> activity.startActivity(intent) },
        showVideoGeometry = { geometry -> hostUi?.setVideoGeometry(geometry) },
        showStage = { stage, attention, step ->
            setStage(stage, attention = attention, step = step)
        },
        render = ::render,
    )
    private val sessionControllerDelegate = lazy {
        CarLifeSessionController(
            application = projectionApplication,
            presentations = presentationMountController,
            mainHandler = mainHandler,
            worker = ioExecutor,
            warningTimeoutMillis = SESSION_CLOSE_TIMEOUT_MILLIS,
            observer = sessionEventPresenter,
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
    private val touchController = CarLifeTouchController()
    private val displayController = CarLifeDisplayController(
        settingsOpen = { settingsOpen },
        activeSessionSize = { sessionController.displaySize },
        onChanged = { change ->
            if (change.shouldRestartSession) {
                if (!activity.hostStore.displayRecoveryFailed) restartCarLifeForDisplayChange()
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
            networkPolicy = activity.hostStore.networkPolicy,
            bluetoothAdapterFactory = activity.hostStore.wirelessBluetoothFactory,
            onRememberedDeviceChanged = {
                mainHandler.post {
                    if (!isDestroyed) {
                        activity.hostStore.reloadCachedConnectionCandidates(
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
            override fun onDeviceReady(device: UsbDevice) {
                val mode = pendingSmoothnessMode
                val trial = pendingSmoothnessTrial
                if (mode != null && trial != null) {
                    pendingSmoothnessMode = null
                    pendingSmoothnessTrial = null
                    val request = usbLaunchRequest(device, mode, trial)
                    if (request == null || !startSession(request)) {
                        trial.markConnectionFailed()
                    }
                } else {
                    startSession(device)
                }
            }

            override fun onPermissionRequested() {
                setStage(getString(R.string.carlife_status_requesting_usb_permission))
            }

            override fun onPermissionDenied() {
                showFailure(CarLifeFailure(CarLifeFailureKind.USB_PERMISSION_DENIED, "USB access was denied"))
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
                        ?.let(activity.hostStore::connectionMethodKind) ==
                    ConnectionMethodKind.WIRELESS
                ) return
                if (transitionExpected) {
                    setStage(getString(R.string.carlife_status_waiting_reenumeration))
                } else if (!sessionController.hasConnection) {
                    // Once started, the session owns its detach listener even without this screen.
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
                !connectionStart.startRequested
        },
    )

    private val startupPrerequisites =
        AndroidCarLifeStartupPrerequisiteController(
            activity = activity,
            onEvent = ::onStartupPrerequisiteEvent,
        )


    override fun onCreate(intent: Intent) {
        hostLogger.initialize()
        repairController.observe()
        systemDarkMode =
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
        loadSettings()
        activity.hostStore.observeProductState(
            onConnectionDiscoveryChanged = {
                if (!isDestroyed) {
                    render()
                    val carLife = activity.hostStore.connectionDiscoverySnapshot(
                        CarLifeConnectionMethods.WIFI_DIRECT,
                    )
                    if (
                        carLife?.refreshing == false &&
                        connectionStart.wirelessStartRequested
                    ) {
                        maybePrepareCurrentDevice()
                    }
                }
            },
            onSettingsSupportChanged = {
                if (!isFinishing && !isDestroyed) render()
            },
        )
        val launchTarget = intent.projectionLaunchTargetFor(
            protocolId,
            ProjectionLaunchTrigger.USER_OPEN,
            ProjectionLaunchTrigger.USER_SETTINGS,
            ProjectionLaunchTrigger.USER_START,
            ProjectionLaunchTrigger.WIRELESS_AUTO_START,
            ProjectionLaunchTrigger.USB_ATTACH,
            ProjectionLaunchTrigger.USER_RETURN,
        )
        launchTarget?.let(::adoptLaunchTarget)
        if (
            projectionSettings.selectedProtocol != protocolId &&
            !connectionStart.usbLaunch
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
        activity.hostStore.applySystemBars()
        setContentView(buildContentView())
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
                        activity.hostStore.requestApplicationExit()
                    }
                }
            },
        )

        startupPrerequisites.refresh()
        if (launchTarget?.trigger == ProjectionLaunchTrigger.USER_SETTINGS) {
            openSettings()
            return
        }
        requestStartupPrerequisites()

        if (adoptSession()) {
            ProjectionSessionService.start(applicationContext)
        } else {
            startProjectionSessionServiceIfRequested()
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

    private fun requestStartupPrerequisites() {
        if (projectionApplication.userDisconnected || !connectionStart.startRequested) return
        if (effectiveCarLifeMethodKind() == ConnectionMethodKind.WIRELESS) {
            activity.hostStore.requestConnectionPermissions(effectiveCarLifeMethod()) { granted ->
                if (isDestroyed || projectionApplication.userDisconnected || !connectionStart.startRequested) return@requestConnectionPermissions
                if (granted) {
                    startProjectionSessionServiceIfRequested()
                    maybePrepareCurrentDevice()
                } else {
                    connectionStart.pause()
                    setStage(getString(com.geekplay.ui.host.R.string.host_ui_action_grant_permission), attention = true, retryAvailable = true)
                }
                render()
            }
        } else {
            startProjectionSessionServiceIfRequested()
            maybePrepareCurrentDevice()
        }
    }

    private fun startProjectionSessionServiceIfRequested() {
        if (
            connectionStart.usbLaunch ||
            connectionStart.wirelessStartRequested ||
            projectionApplication.phase != ProjectionPhase.IDLE
        ) {
            ProjectionSessionService.start(applicationContext)
        }
    }

    private fun onStartupPrerequisiteEvent(
        event: CarLifeStartupPrerequisiteEvent,
    ) {
        when (event) {
            is CarLifeStartupPrerequisiteEvent.LocationPermissionResolved -> {
                if (!event.preciseLocationGranted && productSettings.location.reportingEnabled) {
                    settingsController.editProduct {
                        it.copy(location = it.location.copy(reportingEnabled = false))
                    }
                    if (settingsOpen) {
                        settingsController.persistDraft()
                    } else {
                        settingsController.commitProduct(productSettings.normalized())
                    }
                    appendLog(
                        if (event.approximateLocationGranted) {
                            "Precise location permission denied; location reporting disabled"
                        } else {
                            "Location permission denied; location reporting disabled"
                        },
                    )
                }
                render()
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
        startProjectionSessionServiceIfRequested()
        requestStartupPrerequisites()
        maybePrepareCurrentDevice()
        render()
    }

    override fun onResume() {
        startupPrerequisites.refresh()
        requestStartupPrerequisites()
        if (projectionApplication.phase == ProjectionPhase.IDLE) {
            refreshWirelessCarLifeCandidates()
        }
        maybePrepareCurrentDevice()
        render()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (hasFocus) {
            activity.hostStore.applySystemBars()
            render()
        }
    }

    override fun onUserDisconnected() {
        if (!projectionApplication.userDisconnected) return
        connectionStart.pause()
        sessionController.detach()
        if (settingsOpen) cancelSettings()
        projectionApplication.userDisconnectCleanupFailure?.let {
            showFailure(it)
            return
        }
        setStage(getString(if (
            projectionApplication.userDisconnectInProgress || projectionApplication.phase == ProjectionPhase.STOPPING
        ) {
            R.string.projection_status_disconnecting
        } else {
            R.string.projection_status_disconnected
        }))
        render()
    }

    override fun onMediaMuteStateChanged() = render()

    override fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) {
        sessionController.setMediaMetricsMonitor(monitor)
    }

    override fun mediaEvidence() = sessionController.mediaEvidence()
    override fun networkEvidence() = sessionController.networkEvidence()
    override fun usbAccessoryFailure(problem: ProjectionProblem): HeadUnitUsbAccessoryFailure? = when (problem.diagnosticCode) {
        "device.cl-103" -> HeadUnitUsbAccessoryFailure.SWITCH_TIMEOUT
        "protocol.cl-102" -> HeadUnitUsbAccessoryFailure.UNAVAILABLE
        else -> null
    }

    override fun onConfigurationChanged(configuration: Configuration) {
        systemDarkMode =
            configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
        render()
        activity.hostStore.applySystemBars()
        hostUi?.videoView?.post {
            val view = hostUi?.videoView ?: return@post
            onProjectionLayoutSizeChanged(view.width, view.height)
        }
    }

    override fun close() {
        smoothnessTest = null
        smoothnessPanel.hide()
        smoothnessHint.hide()
        if (repairControllerDelegate.isInitialized()) repairController.close()
        usbHost.close()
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
        val shell = activity.hostStore.mountHostUi(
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
        shell.setLogText(hostLogger.renderedText())
        render()
        return shell.root
    }

    private fun remountHostUi() {
        releaseSurface()
        setContentView(buildContentView())
        activity.hostStore.applySystemBars()
    }

    private fun releaseSurface() {
        hostUi?.setVideoSurfaceListener(null)
        presentationMountController.clearSurface()
    }

    private fun buildSettingsUiState(): HostSettingsUiState {
        return activity.hostStore.buildSettingsUiState(
            protocolUiState = CarLifeHostSettingsUiState(
                usesHostAudioOutput = usesHostAudioOutput,
            ),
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
            manualHotspotError = activity.hostStore.manualHotspotError(),
            connection = buildConnectionUiState(),
        )
    }

    private fun buildConnectionUiState(): HostConnectionUiState =
        activity.hostStore.buildConnectionUiState(
            snapshot = HostProtocolConnectionSnapshot(
                method = sessionController.activeMethod ?: effectiveCarLifeMethod(),
                applicationPhase = projectionApplication.phase,
                startPending = connectionPending,
                hasSession = sessionController.hasConnection,
                screenStreamActive = sessionController.isScreenStreamActive,
                stopInProgress = sessionController.stopInProgress,
                requiresAttention = connectionPresenter.state.requiresAttention,
                status = connectionPresenter.state.stage.ifBlank {
                    getString(R.string.carlife_status_waiting_device)
                },
                detail = connectionPresenter.state.wirelessNetworkSummary.takeIf {
                    !sessionController.hasConnection && !sessionController.isScreenStreamActive
                }.orEmpty(),
                problem = connectionPresenter.state.problem,
                retryAvailable = connectionPresenter.state.retryAvailable,
                step = connectionPresenter.state.step,
                repair = repairController.progress(),
            ),
        )

    private fun onSettingsCommand(command: HostSettingsCommand) {
        val previous = productSettings
        if (!activity.hostStore.applySettingsCommand(command, buildConnectionUiState(), ::logSettingsCommandRejection)) {
            render()
            return
        }
        when (command) {
            is HostSettingsCommand.ChangeHost -> {
                if (command.value.appearance != previous.host.appearance) {
                    sessionController.updateAppearance(command.value.appearance)
                }
                if (command.value.mediaMetricsEnabled != previous.host.mediaMetricsEnabled) render()
            }
            is HostSettingsCommand.ChangeLocation -> {
                if (command.value.reportingEnabled && !startupPrerequisites.state.preciseLocationAvailable) {
                    startupPrerequisites.requestLocationPermission()
                }
            }
            is HostSettingsCommand.ChangeProtocolSettings -> render()
            HostSettingsCommand.Save -> saveSettings()
            HostSettingsCommand.Cancel -> cancelSettings()
            HostSettingsCommand.EndTransientInteraction -> render()
            is HostSettingsCommand.ObserveLocationPage -> Unit
            is HostSettingsCommand.ChangeAutomaticUpdateCheck,
            is HostSettingsCommand.SetUsageStatisticsEnabled -> render()
            is HostSettingsCommand.ForgetAutoConnectDevice -> render()
            is HostSettingsCommand.SelectAudioChannel,
            HostSettingsCommand.StopAudioChannelSample,
            HostSettingsCommand.ToggleMicrophoneTest,
            is HostSettingsCommand.ChangeAudio,
            is HostSettingsCommand.ChangeConnectionPreferences -> render()
            is HostSettingsCommand.SetProtocolEnabled,
            is HostSettingsCommand.SetConnectionKindEnabled -> {
                if (!sessionController.hasConnection && !projectionSettings.isMethodEnabled(effectiveCarLifeMethod())) {
                    connectionStart.pauseForHomeSelection()
                    connectionPresenter.updateStage(getString(com.geekplay.ui.host.R.string.host_ui_not_connected))
                }
                render()
            }
            is HostSettingsCommand.ChangePerformance,
            HostSettingsCommand.Persist -> Unit
        }
    }

    private fun logSettingsCommandRejection(reason: HostSettingsCommandRejection) {
        appendLog("Settings command rejected: $reason")
    }

    private fun onConnectionCommand(command: HostConnectionCommand) {
        when (command) {
            is HostConnectionCommand.SelectProtocol -> {
                if (
                    activity.hostStore.selectProtocol(
                        protocolId = command.protocolId,
                        state = buildConnectionUiState(),
                        persistWhenIdle = !settingsOpen,
                    ) == null
                ) return
                if (settingsOpen) {
                    connectionStart.pause()
                } else {
                    connectionStart.pauseForHomeSelection()
                    activity.rememberHomeSelection(projectionSettings.methodKeyFor(command.protocolId))
                    connectionPresenter.updateStage(getString(com.geekplay.ui.host.R.string.host_ui_not_connected))
                }
                render()
                if (!settingsOpen) activity.hostStore.refreshSelectedConnectionCandidates(buildConnectionUiState())
            }
            is HostConnectionCommand.Start -> startProjectionFromHome(command)
            HostConnectionCommand.Disconnect -> disconnectProjectionFromSettings()
            HostConnectionCommand.OpenConnectionStatus -> {
                if (activity.hostStore.setConnectionStatusOpen(true)) render()
            }
            HostConnectionCommand.ReturnToProjection -> returnToProjection()
            is HostConnectionCommand.SelectCandidate -> {
                activity.hostStore.selectConnectionCandidate(
                    method = command.methodKey,
                    candidateId = command.candidateId,
                ) {
                    render()
                }
            }
            is HostConnectionCommand.RepairProjectionController ->
                repairProjectionController(command.methodKey)
            is HostConnectionCommand.RefreshCandidates -> {
                if (!buildConnectionUiState().connectEnabled) return
                activity.hostStore.refreshCandidatesFromUser(command.methodKey, ::render)
            }
        }
    }

    private fun onVehicleCommand(command: HostVehicleCommand) {
        if (activity.hostStore.submitVehicleCommand(command)) render()
    }

    override fun onSteeringWheelLearningCompleted(
        keyCode: Int,
        command: VehicleInputCommand,
    ) {
        activity.hostStore.persistSettingsDraft()
        appendLog(
            getString(
                com.geekplay.ui.host.R.string.host_settings_steering_wheel_learned,
                keyCode,
                command.name,
            ),
        )
        render()
    }

    private fun onMaintenanceCommand(command: HostMaintenanceCommand) {
        activity.hostStore.submitMaintenanceCommand(
            command = command,
            onUnavailable = ::render,
            onPermissionsChanged = {
                startupPrerequisites.refresh()
                render()
            },
            onExternalActivityFailure = { error ->
                appendLog(
                    "System settings are unavailable: " +
                        (error.message ?: error.javaClass.simpleName),
                )
            },
        )
    }

    private fun onProtocolCommand(command: HostProtocolCommand) {
        if (buildConnectionUiState().disconnectEnabled) return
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
        if (projectionApplication.phase == ProjectionPhase.IDLE && projectionSettings.selectedProtocol != protocolId) {
            activity.switchProtocol(ProjectionLaunchTarget(
                projectionSettings.methodKeyFor(projectionSettings.selectedProtocol), ProjectionLaunchTrigger.USER_SETTINGS,
            ))
            return
        }
        activity.hostStore.beginSettingsEdit()
        activity.hostStore.applySystemBars()
        render()
        refreshWirelessCarLifeCandidates()
    }

    private fun refreshWirelessCarLifeCandidates() {
        activity.hostStore.refreshSelectedConnectionCandidates(buildConnectionUiState())
    }

    private fun startProjectionFromHome(intent: HostConnectionCommand.Start) {
        if (
            switchingProtocol ||
            sessionController.stopInProgress ||
            projectionApplication.phase != ProjectionPhase.IDLE
        ) {
            return
        }
        repairController.reset()
        val prepared = activity.hostStore.prepareConnectionStart(
            intent = intent,
            state = buildConnectionUiState(),
        ) ?: return
        val nextProjection = prepared.settings.projection
        val kind = prepared.capability.kind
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
        startProjectionSessionServiceIfRequested()
        requestStartupPrerequisites()
        maybePrepareCurrentDevice()
    }

    private fun returnToProjection() {
        val returned = activity.hostStore.setConnectionStatusOpen(false)
        if (settingsOpen) saveSettings() else if (returned) render()
    }

    private fun disconnectProjectionFromSettings() {
        projectionApplication.disconnectByUser()
    }

    private fun cancelSettings() {
        val draftAppearance = hostSettings.appearance
        activity.hostStore.cancelSteeringWheelLearning()
        settingsController.cancelDraft()
        if (hostSettings.appearance != draftAppearance) {
            sessionController.updateAppearance(hostSettings.appearance)
        }
        activity.hostStore.updateSteeringWheelBindings(productSettings.steeringWheel)
        remountHostUi()
        maybePrepareCurrentDevice()
    }

    private fun saveSettings() {
        val commit = activity.hostStore.saveSettingsDraft()
        val next = commit.current
        activity.hostStore.applySystemBars()
        if (
            commit.previous.projection.selectedProtocol != next.projection.selectedProtocol &&
            switchProtocolIfNeeded(
                projection = next.projection,
                trigger = ProjectionLaunchTrigger.USER_OPEN,
            )
        ) return
        activity.hostStore.updateSteeringWheelBindings(next.steeringWheel)
        activity.hostStore.cancelSteeringWheelLearning()
        val impact = commit.impact
        render()
        if (impact.restartProjection && sessionController.hasConnection) {
            restartCarLife(clearVideoGeometry = false)
        } else {
            requestStartupPrerequisites()
            maybePrepareCurrentDevice()
        }
    }

    private fun finalizeSettingsForActiveReturn() {
        val commit = activity.hostStore.saveSettingsDraft()
        activity.hostStore.applySystemBars()
        if (commit.impact.restartProjection) restartCarLife(clearVideoGeometry = false)
    }

    private fun restartCarLifeForDisplayChange() =
        restartCarLife(clearVideoGeometry = true)

    private fun restartCarLife(clearVideoGeometry: Boolean) {
        if (sessionController.hasConnection && projectionApplication.activeMethod?.protocol == protocolId) {
            stopTransactionController.restartSession(clearVideoGeometry)
        }
    }

    private fun onStopTransactionStarting(operation: CarLifeStopOperation) {
        appendLog("Stopping CarLife: ${operation.reason}")
        when (operation) {
            is CarLifeStopOperation.RestartSession -> {
                if (operation.clearVideoGeometry) {
                    activity.hostStore.beginDisplayRecovery(::render) { !stopTransactionController.inProgress }
                    hostUi?.setVideoGeometry(null)
                }
                setStage(getString(R.string.projection_status_disconnecting))
            }
            CarLifeStopOperation.Disconnect -> {
                connectionStart.pause()
                setStage(getString(R.string.projection_status_disconnecting))
            }
            CarLifeStopOperation.UsbDetached -> {
                connectionStart.pause()
                if (settingsOpen) cancelSettings()
                setStage(getString(R.string.projection_status_disconnecting))
            }
            is CarLifeStopOperation.SwitchProtocol,
            CarLifeStopOperation.ExitApplication,
            -> Unit
        }
    }

    private fun onStopTransactionCompleted(completion: CarLifeStopCompletion) {
        appendLog(
            "CarLife stop completed: ${completion.operation.reason}; " +
                "result=${completion.result}",
        )
        completion.cleanupFailure?.let { failure ->
            showFailure(failure)
            if (completion.operation == CarLifeStopOperation.ExitApplication && !isDestroyed) {
                android.widget.Toast.makeText(
                    activity, R.string.projection_failure_network_release, android.widget.Toast.LENGTH_LONG,
                ).show()
                finishAndRemoveTask()
            }
            return
        }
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
                if (!isDestroyed) {
                    runCatching {
                        ioExecutor.execute {
                            runCatching { projectionApplication.releaseIdleResources() }
                                .onFailure {
                                    Log.w(TAG, "Could not release the retained head-unit network", it)
                                }
                            mainHandler.post {
                                if (!isDestroyed) activity.switchProtocol(operation.target)
                            }
                        }
                    }.onFailure {
                        if (!isDestroyed) activity.switchProtocol(operation.target)
                    }
                }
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
            projectionApplication.userDisconnected ||
            projectionSettings.selectedProtocol != protocolId
        ) {
            return
        }
        when (effectiveCarLifeMethodKind()) {
            ConnectionMethodKind.WIRELESS ->
                createWirelessLaunchRequest()?.let(::startSession)
            ConnectionMethodKind.USB -> {
                val device = usbHost.readyDevice()
                if (device != null) {
                    startSession(device)
                } else {
                    setStage(getString(R.string.carlife_status_waiting_device))
                    maybePrepareCurrentDevice()
                }
            }
        }
    }

    private fun onProjectionLayoutSizeChanged(width: Int, height: Int) {
        val size = activity.hostStore.projectionDisplaySize(width, height) ?: return
        displayController.measure(size.widthPixels, size.heightPixels)
    }

    private fun switchProtocolIfNeeded(
        projection: ProjectionSettings,
        trigger: ProjectionLaunchTrigger,
    ): Boolean =
        when (
            val decision = activity.hostStore.resolveConnectionDestination(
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
        if (projectionApplication.userDisconnected) return
        if (projectionApplication.phase == ProjectionPhase.IDLE && !connectionStart.startRequested) return
        if (!projectionSettings.isMethodEnabled(effectiveCarLifeMethod())) return
        if (effectiveCarLifeMethodKind() == ConnectionMethodKind.WIRELESS) {
            if (!connectionStart.wirelessStartRequested) return
            startWirelessSession()
            return
        }
        usbHost.prepareCurrent()
    }

    private fun startSession(device: UsbDevice) {
        lastUsbDevice = device
        startSession(usbLaunchRequest(device) ?: return)
    }

    private fun usbLaunchRequest(
        device: UsbDevice,
        mode: CarLifeSmoothnessMode? = null,
        trial: CarLifeVideoTrial? = null,
    ): CarLifeLaunchRequest? {
        val size = activity.hostStore.projectionDisplaySize() ?: displayController.size ?: return null
        return CarLifeLaunchRequest(
            usbDevice = device,
            connectionMethod = CarLifeConnectionMethods.USB,
            displaySize = size,
            microphoneEnabled =
                startupPrerequisites.state.microphoneAvailable,
            microphoneGainPercent = audioSettings.microphoneGainPercent,
            navigationAudioPolicy = audioSettings.navigationAudioPolicy,
            audioOutputs = audioSettings.outputs,
            carBluetoothAudioEnabled = carLifeSettings.carBluetoothAudioEnabled,
            mainMediaAudioBufferDurationMs =
                performanceSettings.mainMediaAudioBufferDurationMs,
            targetVideoFrameRate = mode?.fps ?: carLifeSettings.targetVideoFrameRate,
            videoScaleStep = mode?.scaleStep ?: carLifeSettings.videoScaleStep,
            videoTrial = trial,
            locationReportingEnabled = productSettings.location.reportingEnabled &&
                startupPrerequisites.state.preciseLocationAvailable,
            locationSource =
                if (productSettings.location.reportingEnabled) {
                    activity.hostStore.vehicleLocationSource
                } else {
                    null
                },
            appearance = hostSettings.appearance,
            hudEnabled = hostSettings.hudEnabled,
            trace = ::appendLog,
        )
    }

    private fun startWirelessSession() {
        if (
            switchingProtocol ||
            settingsOpen ||
            connectionStart.pausedByUser ||
            !projectionSettings.isMethodEnabled(effectiveCarLifeMethod()) ||
            displayController.size == null ||
            !activity.hostStore.connectionPermissionsGranted(effectiveCarLifeMethod()) ||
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
        val size = activity.hostStore.projectionDisplaySize() ?: displayController.size ?: return null
        return wirelessLaunchRequestFactory.create(
            connectionMethod = effectiveCarLifeMethod(),
            displaySize = size,
            microphoneEnabled = startupPrerequisites.state.microphoneAvailable,
            microphoneGainPercent = audioSettings.microphoneGainPercent,
            navigationAudioPolicy = audioSettings.navigationAudioPolicy,
            audioOutputs = audioSettings.outputs,
            carBluetoothAudioEnabled = carLifeSettings.carBluetoothAudioEnabled,
            mainMediaAudioBufferDurationMs =
                performanceSettings.mainMediaAudioBufferDurationMs,
            targetVideoFrameRate = carLifeSettings.targetVideoFrameRate,
            videoScaleStep = carLifeSettings.videoScaleStep,
            locationReportingEnabled = productSettings.location.reportingEnabled &&
                startupPrerequisites.state.preciseLocationAvailable,
            locationSource =
                if (productSettings.location.reportingEnabled) {
                    activity.hostStore.vehicleLocationSource
                } else {
                    null
                },
            appearance = hostSettings.appearance,
            hudEnabled = hostSettings.hudEnabled,
            networkSettings = networkSettings,
            selectedCandidateId =
                activity.hostStore.selectedConnectionCandidateId(
                    CarLifeConnectionMethods.WIFI_DIRECT,
                ),
            discovery =
                activity.hostStore.connectionDiscoverySnapshot(
                    CarLifeConnectionMethods.WIFI_DIRECT,
                ),
            trace = ::appendLog,
        )
    }

    private fun smoothnessRequest(
        mode: CarLifeSmoothnessMode?,
        trial: CarLifeVideoTrial?,
        kind: ConnectionMethodKind,
    ): CarLifeLaunchRequest? {
        return if (kind == ConnectionMethodKind.USB) {
            (usbHost.readyDevice() ?: lastUsbDevice)?.let {
                usbLaunchRequest(it, mode, trial)
            }
        } else {
            createWirelessLaunchRequest()?.copy(
                targetVideoFrameRate = mode?.fps ?: carLifeSettings.targetVideoFrameRate,
                videoScaleStep = mode?.scaleStep ?: carLifeSettings.videoScaleStep,
                videoTrial = trial,
            )
        }
    }

    override fun confirmSmoothnessOptimization(onStart: () -> Unit) {
        showSmoothnessConfirmation(onStart)
    }

    private fun showSmoothnessConfirmation(onStart: () -> Unit = {}) {
        if (!canOptimizeSmoothness) return
        AlertDialog.Builder(activity)
            .setTitle(com.geekplay.ui.host.R.string.host_optimize_video_smoothness)
            .setMessage(getString(R.string.video_trial_parked, "CarLife"))
            .setNegativeButton(R.string.settings_cancel, null)
            .setPositiveButton(R.string.video_trial_start) { _, _ ->
                onStart()
                startSmoothnessTest()
            }
            .show()
    }

    private fun startSmoothnessTest() {
        if (!canOptimizeSmoothness) return
        smoothnessTrialActive = true
        smoothnessResult = null
        renderSmoothnessPanel()
        val refresh = activity.windowManager.defaultDisplay.refreshRate
        val test = CarLifeSmoothnessTest(
            handler = mainHandler,
            startTrial = ::startSmoothnessTrial,
            completed = ::onSmoothnessFinished,
            changed = ::renderSmoothnessPanel,
        )
        smoothnessTest = test
        test.start(round(refresh).toInt(), carLifeSettings.videoScaleStep)
    }

    private fun startSmoothnessTrial(
        mode: CarLifeSmoothnessMode,
        trial: CarLifeVideoTrial,
    ): Boolean {
        pendingSmoothnessMode = null
        pendingSmoothnessTrial = null
        val kind = sessionController.activeMethod
            ?.let { activity.hostStore.connectionMethodKind(it) }
            ?: effectiveCarLifeMethodKind()
        if (sessionController.hasConnection) {
            sessionController.stop { launchSmoothnessSession(mode, trial, kind) }
        } else {
            if (!launchSmoothnessSession(mode, trial, kind)) return false
        }
        return true
    }

    private fun launchSmoothnessSession(
        mode: CarLifeSmoothnessMode,
        trial: CarLifeVideoTrial,
        kind: ConnectionMethodKind,
    ): Boolean {
        if (kind == ConnectionMethodKind.USB) {
            val device = usbHost.readyDevice()
            if (device == null) {
                pendingSmoothnessMode = mode
                pendingSmoothnessTrial = trial
                usbHost.prepareCurrent()
                return true
            }
            val request = usbLaunchRequest(device, mode, trial) ?: return false
            val started = startSession(request)
            if (!started) trial.markConnectionFailed()
            return started
        }
        val request = smoothnessRequest(mode, trial, kind) ?: return false
        val started = startSession(request)
        if (!started) trial.markConnectionFailed()
        return started
    }

    private fun onSmoothnessFinished(
        best: CarLifeSmoothnessMode?,
        last: CarLifeSmoothnessMode?,
        reason: CarLifeSmoothnessTest.Completion,
    ) {
        smoothnessTest = null
        when (reason) {
            CarLifeSmoothnessTest.Completion.MEASURED -> {
                if (best == null) {
                    restoreSmoothnessBase()
                    Toast.makeText(
                        activity,
                        R.string.video_trial_invalid,
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    val base = CarLifeSmoothnessMode(
                        carLifeSettings.targetVideoFrameRate,
                        carLifeSettings.videoScaleStep,
                    )
                    if (best == base) {
                        restoreSmoothnessBase()
                        Toast.makeText(
                            activity,
                            R.string.video_trial_keep_current,
                            Toast.LENGTH_LONG,
                        ).show()
                    } else {
                        smoothnessResult = best
                        renderSmoothnessPanel()
                    }
                }
            }
            CarLifeSmoothnessTest.Completion.CONNECTION_FAILED -> {
                restoreSmoothnessBase()
                Toast.makeText(
                    activity,
                    getString(R.string.video_trial_connection_failed, "CarLife"),
                    Toast.LENGTH_LONG,
                ).show()
            }
            CarLifeSmoothnessTest.Completion.SOURCE_LIMITED -> {
                restoreSmoothnessBase()
                Toast.makeText(
                    activity,
                    R.string.video_trial_source_limited,
                    Toast.LENGTH_LONG,
                ).show()
            }
            CarLifeSmoothnessTest.Completion.INCONCLUSIVE -> {
                restoreSmoothnessBase()
                Toast.makeText(
                    activity,
                    R.string.video_trial_invalid,
                    Toast.LENGTH_LONG,
                ).show()
            }
            CarLifeSmoothnessTest.Completion.CANCELED -> restoreSmoothnessBase()
        }
    }

    private fun renderSmoothnessPanel() {
        if (!smoothnessTrialActive && smoothnessResult == null) {
            smoothnessPanel.hide()
            return
        }
        val result = smoothnessResult
        val mode = result ?: smoothnessTest?.current ?: return
        val shell = hostUi ?: return
        val palette = com.geekplay.ui.geekplay.geekPlayHostPalette(
            activity,
            hostSettings.appearance,
        )
        val title = getString(
            if (result != null) R.string.video_trial_result
            else R.string.video_trial_measuring,
            "CarLife",
            mode.fps,
            VideoResolutionLabels.option(activity, mode.scaleStep),
        )
        val actions = buildList {
            if (result != null) {
                add(
                    SmoothnessPanel.Action(
                        label = getString(R.string.video_trial_use),
                        primary = true,
                        onClick = { applySmoothnessResult(result) },
                    ),
                )
            }
            add(
                SmoothnessPanel.Action(
                    label = getString(
                        if (result == null) R.string.video_trial_stop
                        else R.string.video_trial_keep,
                    ),
                    onClick = {
                        if (result == null) {
                            smoothnessTest?.cancel()
                        } else {
                            keepSmoothnessBase()
                        }
                    },
                ),
            )
        }
        smoothnessPanel.show(
            shell = shell,
            palette = palette,
            title = title,
            note = getString(R.string.video_trial_note, "CarLife"),
            actions = actions,
        )
    }

    private fun applySmoothnessResult(best: CarLifeSmoothnessMode) {
        settingsController.applySetup(
            { it },
            { snapshot ->
                snapshot.with(
                    CarLifeSettings.KEY,
                    snapshot.require(CarLifeSettings.KEY).copy(
                        videoScaleStep = best.scaleStep,
                        targetVideoFrameRate = best.fps,
                    ),
                )
            },
        )
        smoothnessResult = null
        smoothnessPanel.hide()
        restartWithCurrentSmoothnessSettings()
    }

    private fun keepSmoothnessBase() {
        smoothnessResult = null
        smoothnessPanel.hide()
        restartWithCurrentSmoothnessSettings()
    }

    private fun restoreSmoothnessBase() {
        smoothnessTrialActive = false
        smoothnessResult = null
        smoothnessPanel.hide()
        restartWithCurrentSmoothnessSettings()
    }

    private fun restartWithCurrentSmoothnessSettings() {
        smoothnessTrialActive = false
        pendingSmoothnessMode = null
        pendingSmoothnessTrial = null
        val kind = effectiveCarLifeMethodKind()
        if (kind == ConnectionMethodKind.USB) {
            val device = usbHost.readyDevice()
            if (device == null) {
                usbHost.prepareCurrent()
                render()
                return
            }
            startSession(usbLaunchRequest(device) ?: return)
            render()
            return
        }
        val request = smoothnessRequest(null, null, kind) ?: return
        if (sessionController.hasConnection) {
            sessionController.stop { startSession(request) }
        } else {
            startSession(request)
        }
        render()
    }

    private fun effectiveCarLifeMethod(): com.geekplay.projection.ConnectionMethodKey =
        connectionStart.effectiveMethod(projectionSettings)

    private fun effectiveCarLifeMethodKind(): ConnectionMethodKind =
        activity.hostStore.connectionMethodKind(effectiveCarLifeMethod())

    private fun startSession(request: CarLifeLaunchRequest): Boolean {
        if (
            projectionApplication.userDisconnected ||
            !activity.hostStore.connectionPermissionsGranted(request.connectionMethod) ||
            !projectionSettings.isMethodEnabled(effectiveCarLifeMethod()) ||
            displayController.size == null ||
            sessionController.hasConnection ||
            sessionController.stopInProgress
        ) {
            request.wirelessEndpointProvider?.close()
            request.videoTrial?.markConnectionFailed()
            return false
        }
        if (projectionApplication.phase == ProjectionPhase.IDLE) {
            setStage(
                getString(R.string.carlife_status_starting),
            )
        }
        return when (val outcome = sessionController.start(request)) {
            CarLifeSessionStartOutcome.Attached -> true
            CarLifeSessionStartOutcome.Unavailable -> {
                request.videoTrial?.markConnectionFailed()
                false
            }
            is CarLifeSessionStartOutcome.Failed -> {
                request.videoTrial?.markConnectionFailed()
                showFailure(outcome.error)
                false
            }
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
        if (!sessionController.hasConnection) connectionStart.pause()
        if (presentation.clearUsbTransitionTimeout) usbHost.clearTransitionTimeout()
        appendLog(presentation.logMessage)
        setStage(
            presentation.stage,
            attention = true,
            retryAvailable = presentation.problem.retryable,
            problem = presentation.problem,
        )
        maybeOfferControllerRepair(presentation.failure)
    }

    /** Offers repair only for the CarLife failures that the controller can explain. */
    private fun maybeOfferControllerRepair(failure: CarLifeFailure) {
        repairController.onProtocolFailure(
            eligible = CarLifeControllerRepairPolicy.isRepairableFailure(failure.kind),
            expectedProblem = failure.toProjectionProblem(),
        )
    }

    private fun repairProjectionController(sourceMethod: ConnectionMethodKey) {
        repairController.requestRepair(
            projectionPhase = { projectionApplication.phase },
            sourceMethod = sourceMethod,
            stopProjection = { onStopped -> sessionController.stop { onStopped() } },
        )
    }

    private fun onControllerRepairOffered() {
        val current = connectionPresenter.state
        val problem = current.problem ?: return
        appendLog("Controller repair offered for the CarLife bootstrap failure")
        setStage(
            getString(R.string.carlife_repair_offer_stage),
            attention = true,
            retryAvailable = true,
            problem = problem.copy(
                requiredAction =
                    com.geekplay.projection.RequiredUserAction.REPAIR_PROJECTION_CONTROLLER,
            ),
        )
    }

    private fun onControllerRepairing() {
        // Keep the failure problem so the repair entry survives a failed repair and stays visible.
        val current = connectionPresenter.state
        setStage(
            getString(com.geekplay.ui.host.R.string.host_ui_repairing_controller),
            attention = true,
            retryAvailable = true,
            problem = current.problem,
        )
    }

    private fun onControllerRepairFailed(reason: String) {
        val current = connectionPresenter.state
        setStage(
            getString(com.geekplay.ui.host.R.string.host_ui_repair_failed, reason),
            attention = true,
            retryAvailable = true,
            problem = current.problem,
        )
    }

    private fun setStage(
        value: String,
        attention: Boolean = false,
        retryAvailable: Boolean = false,
        problem: ProjectionProblem? = null,
        step: HostConnectionStep? = connectionPresenter.state.step.takeIf { attention },
    ) {
        connectionPresenter.updateStage(
            stage = value,
            step = step,
            requiresAttention = attention,
            retryAvailable = retryAvailable,
            problem = problem,
        )
        appendLog(value)
        render()
    }

    private fun retryConnection(): Boolean {
        repairController.reset()
        val retryDisplay = activity.hostStore.displayRecoveryFailed
        if (
            (!connectionPresenter.state.retryAvailable && !retryDisplay) ||
            switchingProtocol ||
            settingsOpen ||
            sessionController.stopInProgress ||
            !projectionSettings.isMethodEnabled(effectiveCarLifeMethod())
        ) {
            return false
        }
        if (!projectionApplication.allowExplicitConnection()) return false
        if (retryDisplay) {
            activity.hostStore.retryDisplayRecovery()
            if (sessionController.hasConnection) {
                restartCarLife(clearVideoGeometry = true)
                return true
            }
        }
        connectionStart.retry(effectiveCarLifeMethodKind())
        setStage(getString(R.string.carlife_status_retrying))
        requestStartupPrerequisites()
        return true
    }

    private fun render() {
        if (settingsOpen) {
            hostUi?.renderSettings(buildSettingsUiState())
        }
        activity.hostStore.renderHostUi {
            HostUiState(
                settingsOpen = settingsOpen,
                debugLogsEnabled = hostSettings.debugLogsEnabled,
                projection = connectionStart.projectionForDisplay(projectionSettings),
                connection = buildConnectionUiState(),
                mediaMuted = activity.hostStore.isMediaMuted(),
                returnMethod = hostSettings.returnMethod,
            )
        }
        val shell = hostUi
        if (shell != null && canOptimizeSmoothness && activity.hasWindowFocus() &&
            activity.hostStore.projectionOnScreen
        ) {
            val palette = com.geekplay.ui.geekplay.geekPlayHostPalette(
                activity,
                hostSettings.appearance,
            )
            smoothnessHint.show(shell, palette) { showSmoothnessConfirmation() }
        } else {
            smoothnessHint.hide()
        }
        if (smoothnessTrialActive || smoothnessResult != null) renderSmoothnessPanel()
    }

    override val canOptimizeSmoothness: Boolean
        get() = smoothnessTest == null && !smoothnessTrialActive && !settingsOpen &&
            sessionController.isScreenStreamActive && !sessionController.stopInProgress &&
            !projectionApplication.userDisconnectInProgress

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
        }
    }

    override fun canExitApplication(): Boolean =
        !switchingProtocol && !sessionController.stopInProgress

    override fun exitApplication() {
        stopTransactionController.exitApplication()
    }

    private companion object {
        const val TAG = "CarLifeHost"
        const val SESSION_CLOSE_TIMEOUT_MILLIS = 4_000L
    }
}

private data class CarLifeHostSettingsUiState(
    override val usesHostAudioOutput: Boolean,
) : com.geekplay.ui.host.HostProtocolSettingsUiState {
    override val reportsLocationSharingStatus: Boolean = true
}
