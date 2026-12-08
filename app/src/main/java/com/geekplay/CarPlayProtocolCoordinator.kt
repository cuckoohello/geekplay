package com.geekplay

import com.geekplay.protocol.carplay.CARPLAY_PROTOCOL_ID
import com.geekplay.ui.host.HostSettingsCommand
import com.geekplay.ui.host.HostConnectionCommand
import com.geekplay.ui.host.HostProtocolCommand
import com.geekplay.protocol.carplay.ui.CarPlayHostCommand
import com.geekplay.protocol.carplay.ui.CarPlayProtocolSettingsUiState
import com.geekplay.ui.host.HostVehicleCommand
import com.geekplay.ui.host.HostMaintenanceCommand
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.KeyEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import com.geekplay.protocol.carplay.AndroidCarPlayStartupPrerequisiteController
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carplay.CarPlayStartupPrerequisiteEvent
import com.geekplay.protocol.carplay.CarPlayLaunchRequest
import com.geekplay.protocol.carplay.CarPlayStartupVideo
import com.geekplay.application.ProjectionPhase
import com.geekplay.airplay.AirPlayDisplaySettings
import com.geekplay.airplay.CarPlayDisplayScale
import com.geekplay.airplay.AirPlayDisplayConfig
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProjectionAudioSettings
import com.geekplay.configuration.ProjectionPerformanceSettings
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProjectionProblem
import com.geekplay.protocol.carplay.toProjectionProblem
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.media.MainMediaAudioBuffer
import com.geekplay.media.VideoCodec
import com.geekplay.media.host.AndroidHostPointerFrameMapper
import com.geekplay.media.host.HostPointerFrame
import com.geekplay.media.host.HostProtocolPresentationMountController
import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.recovery.ProjectionRecoveryState
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostCommandCallbacks
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostUiCallbacks
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostUiState
import com.geekplay.ui.host.HostVideoOutput
import com.geekplay.ui.host.HostVideoSurfaceListener
import com.geekplay.ui.host.hostSettingsActionButton
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.input.VehicleInputCommand
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Full-screen CarPlay host. It renders decoded video to a direct Surface, forwards touch to
 * the active Projection Session, and translates host UI state into Projection Application
 * commands.
 *
 * Apple devices are discovered by vendor ID.
 */
internal class CarPlayProtocolCoordinator(
    private val activity: ProjectionHostActivity,
) : ContextWrapper(activity), HostProtocolCoordinator {
    override val usesHostAudioOutput: Boolean get() = !carPlaySettings.carBluetoothAudioEnabled
    override val projectionScreenActive: Boolean get() = sessionController.screenStreamActive

    override val protocolId: ProtocolId = CARPLAY_PROTOCOL_ID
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
    private fun moveTaskToBack(nonRoot: Boolean): Boolean =
        activity.moveTaskToBack(nonRoot)
    private val settingsController
        get() = activity.hostStore.settings
    private val projectionApplication
        get() = activity.hostStore.projectionApplication
    private val presentationMountController
        get() = activity.hostStore.presentationMountController
    private val settingsAssets = CarPlaySettingsAssets(
        context = activity,
        loadArea = { size -> settingsController.currentProtocol.require(CarPlaySettings.KEY).safeAreas[size] },
        updateArea = { size, area ->
            settingsController.editProtocol { snapshot ->
                val settings = snapshot.require(CarPlaySettings.KEY)
                snapshot.with(CarPlaySettings.KEY, settings.copy(
                    safeAreas = if (area == null) settings.safeAreas - size else settings.safeAreas + (size to area),
                ))
            }
        },
    )
    private val hotspotPresenter = CarPlayHotspotPresenter(this)
    private val statusPresenter = CarPlayStatusPresenter(this) { wirelessEnabled() }
    private val connectionPresenter = CarPlayConnectionPresenter(::renderHostUi)
    private val airPlayIconProvider = CarPlayAirPlayIconProvider(
        context = this,
        packagedBytes = {
            resources.openRawResource(R.raw.geekplay_icon).use { it.readBytes() }
        },
        onOptimizationFailure = { error ->
            Log.w(TAG, "Could not persist the optimized AirPlay icon", error)
        },
    )
    private val launchRequestFactory = CarPlayLaunchRequestFactory(
        context = this,
        iconProvider = airPlayIconProvider,
        networkPolicy = activity.hostStore.networkPolicy,
    )

    private val startupPrerequisites =
        AndroidCarPlayStartupPrerequisiteController(
            activity = activity,
            onEvent = ::onStartupPrerequisiteEvent,
        )

    private val artworkPicker = CarPlayArtworkPickerController(
        activity = activity,
        onArtworkSelected = { bytes ->
            settingsAssets.changeArtwork(bytes)
            persistSettingsAssetsDraft()
            renderSettingsUi()
            hostLogger.append("Custom AirPlay icon draft updated")
        },
        onFailure = { error ->
            Log.w(TAG, "Could not consume the cropped icon draft", error)
            hostLogger.append(
                "Could not update custom AirPlay icon: " +
                    (error.message ?: error.javaClass.simpleName),
            )
        },
    )
    private val hostUi: HostUiShell?
        get() = activity.hostStore.mountedHostUi
    private val advancedAudioChannelMappingSupported: Boolean
        get() = resources.getBoolean(R.bool.config_advanced_audio_channel_mapping)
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
    private val carPlaySettings
        get() = protocolSettings.require(CarPlaySettings.KEY)
    private val hostAppearance: HostAppearance
        get() = hostSettings.appearance
    private val debugLogsEnabled: Boolean
        get() = hostSettings.debugLogsEnabled
    private val hideTopBar: Boolean
        get() = hostSettings.hideTopBar
    private val hideBottomBar: Boolean
        get() = hostSettings.hideBottomBar
    private val fps: Int
        get() = performanceSettings.targetVideoFrameRate
    private val displayScaleTenths: Int
        get() = carPlaySettings.displayScaleTenths

    private val manufacturer: String
        get() = carPlaySettings.manufacturer
    private val model: String
        get() = carPlaySettings.model
    private val widthPhysicalMm: Int
        get() = carPlaySettings.widthPhysicalMm
    private val locationReportingEnabled: Boolean
        get() = productSettings.location.reportingEnabled
    private val menuOpen: Boolean
        get() = settingsController.isEditing
    private var darkMode = false
    private val connectionStart = ProtocolConnectionStartState(
        protocolId = protocolId,
        usbMethod = CarPlayConnectionMethods.USB,
        onNewAttempt = { kind ->
            activity.hostStore.recordProjectionAttempt(protocolId)
            val method = effectiveCarPlayMethod()
            hostLogger.beginConnection(method, kind,
                productSettings.networkFor(method).wirelessHotspotMode.takeIf { kind == ConnectionMethodKind.WIRELESS })
        },
    )
    override val connectionPending: Boolean
        get() = connectionStart.startRequested && !projectionApplication.userDisconnected &&
            !connectionPresenter.state.requiresAttention

    private val mainHandler = Handler(Looper.getMainLooper())
    private var smoothnessBase: CarPlayLaunchRequest? = null
    private var smoothnessResult: SmoothnessMode? = null
    private var smoothnessPanel: View? = null
    private val smoothnessHint = CarPlaySmoothnessHint(activity, mainHandler)
    private val smoothness by lazy {
        CarPlaySmoothnessTest(
            handler = mainHandler,
            startTrial = { mode, trial -> reconcileVideoTrial(mode, trial) },
            showHome = { sessionController.showVideoTrialHome(it) },
            sendTouch = { presentationMountController.sendPointerFrame(it) },
            completed = ::onSmoothnessFinished,
            changed = ::renderSmoothnessPanel,
        )
    }
    private val teardownExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val hostLoggerDelegate = lazy {
        HostSessionLogger(
            context = this,
            mainHandler = mainHandler,
            shell = { hostUi },
            visible = { debugLogsEnabled && !menuOpen },
            protocol = SessionLogProtocol.CARPLAY,
        )
    }
    private val hostLogger: HostSessionLogger
        get() = hostLoggerDelegate.value

    private val recoveryUiController =
        ProjectionRecoveryUiController(
            context = this,
            acceptsMethod = { method ->
                method == CarPlayConnectionMethods.WIRELESS
            },
            application = projectionApplication,
            warningTimeoutMillis = CONTROLLER_CLOSE_TIMEOUT_MILLIS,
            confirmationTitleResource = R.string.carplay_recovery_confirm_title,
            confirmationMessageResource = R.string.carplay_recovery_confirm_message,
            confirmationActionResource = R.string.projection_recovery_confirm_action,
            confirmationCancelResource = R.string.settings_cancel,
            stoppingMessageResource = R.string.carplay_recovery_stopping,
            reconnectingMessageResource = R.string.carplay_recovery_reconnecting,
            postToUi = ::runOnUiThread,
            canPresent = { !isFinishing && !isDestroyed },
            onStage = { message, attention ->
                setConnectionStage(message, requiresAttention = attention)
            },
            onReconnect = { maybeStartCarPlay() },
        )
    private var controllerMaintenanceHandle: java.io.Closeable? = null
    private var awaitingRepairOffer = false
    private var awaitingRepairResult = false
    private var repairStage: com.geekplay.recovery.ProjectionControllerRepairStage? = null
    private var repairStageFailed = false
    private val controllerMaintenanceObserver =
        ProjectionControllerMaintenanceObserver { state ->
            runOnUiThread { onControllerMaintenanceChanged(state) }
        }
    private val sessionEventPresenter = CarPlaySessionEventPresenter(
        context = this,
        statusPresenter = statusPresenter,
        hotspotPresenter = hotspotPresenter,
        connectionPresenter = connectionPresenter,
        log = { message -> hostLogger.append(message) },
        logProtocol = { generation, message ->
            hostLogger.appendProtocol(
                generation = generation,
                expectedGeneration = sessionController::observerGeneration,
                message = message,
            )
        },
        menuOpen = { menuOpen },
        wirelessEnabled = { wirelessEnabled() },
        moveTaskToBack = ::moveTaskToBack,
        startActivity = ::startActivity,
        updateDebugOverlays = ::renderHostUi,
        onSessionActiveAccepted = ::syncAirPlayDarkMode,
        onStartupVideo = ::onStartupVideoChanged,
        startupVideoFailed = { sessionController.startupVideo == CarPlayStartupVideo.FAILED },
        onConnectionFailure = ::maybeOfferControllerRepair,
    )
    private val sessionControllerDelegate = lazy {
        CarPlaySessionController(
            application = projectionApplication,
            presentations = presentationMountController,
            mainHandler = mainHandler,
            worker = teardownExecutor,
            warningTimeoutMillis = CONTROLLER_CLOSE_TIMEOUT_MILLIS,
            observer = sessionEventPresenter,
        )
    }
    private val sessionController: CarPlaySessionController
        get() = sessionControllerDelegate.value
    private val stopTransactionController =
        CarPlayStopTransactionController(
            canStart = { !sessionController.stopping },
            stopSession = { callback -> sessionController.stop(callback) },
            onStarting = ::onStopTransactionStarting,
            onCompleted = ::onStopTransactionCompleted,
        )
    private val displayControllerDelegate = lazy {
        CarPlayDisplayController(
            context = this,
            handler = mainHandler,
            shell = { hostUi },
            settingsOpen = { menuOpen },
            retryPending = { connectionPresenter.state.retryAvailable },
            shuttingDown = sessionController::stopping,
            onChanged = ::onDisplayChanged,
        )
    }
    private val displayController: CarPlayDisplayController
        get() = displayControllerDelegate.value
    private val videoSurfaceListener = object : HostVideoSurfaceListener {
        override fun onSurfaceAvailable(surface: Surface, width: Int, height: Int) {
            hostLogger.append("Direct video surface available")
            presentationMountController.replaceSurface(surface)
        }

        override fun onSurfaceSizeChanged(width: Int, height: Int) = Unit

        override fun onSurfaceDestroyed(surface: Surface) {
            presentationMountController.detachSurface(surface)
            hostLogger.append("Direct video surface destroyed")
        }
    }

    override fun onNewIntent(intent: Intent) {
        val returnTarget = intent.projectionLaunchTargetFor(
            protocolId,
            ProjectionLaunchTrigger.USER_RETURN,
        )
        if (returnTarget != null && projectionApplication.phase != ProjectionPhase.IDLE) {
            discardSmoothness()
            if (menuOpen) {
                finalizeSettingsForActiveReturn()
            }
                remountHostUi()
            renderHostUi()
            return
        }
        if (projectionApplication.phase != ProjectionPhase.IDLE) return
        val target = when {
            intent.isUsbProjectionLaunch(CarPlayConnectionMethods.USB) ->
                ProjectionLaunchTarget(
                    CarPlayConnectionMethods.USB,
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
            kind = effectiveCarPlayMethodKind(),
            trigger = target.trigger,
        )
        if (connectionPresenter.state.retryAvailable) {
            setConnectionStage(getString(R.string.carplay_status_preparing))
        }
        requestStartupPrerequisites()
        renderHostUi()
    }

    override fun onCreate(intent: Intent) {
        hostLogger.initialize()
        controllerMaintenanceHandle =
            activity.hostStore.projectionControllerMaintenance.observe(controllerMaintenanceObserver)
        connectionPresenter.update(getString(R.string.carplay_status_preparing))
        darkMode = isDarkMode(resources.configuration.uiMode)
        activity.hostStore.observeProductState(
            onConnectionDiscoveryChanged = {
                if (!isDestroyed) {
                    renderHostUi()
                    renderSettingsUi()
                    val carPlay = activity.hostStore.connectionDiscoverySnapshot(
                        CarPlayConnectionMethods.WIRELESS,
                    )
                    if (
                        carPlay?.refreshing == false &&
                        connectionStart.wirelessStartRequested
                    ) {
                        maybeStartCarPlay()
                    }
                }
            },
            onSettingsSupportChanged = {
                if (!isFinishing && !isDestroyed) renderSettingsUi()
            },
        )
        val launchTarget = intent.projectionLaunchTargetFor(
            protocolId,
            ProjectionLaunchTrigger.USER_OPEN,
            ProjectionLaunchTrigger.USER_SETTINGS,
            ProjectionLaunchTrigger.USER_START,
            ProjectionLaunchTrigger.WIRELESS_AUTO_START,
            ProjectionLaunchTrigger.USB_ATTACH,
            ProjectionLaunchTrigger.RECOVERY_RESUME,
            ProjectionLaunchTrigger.USER_RETURN,
        )
        launchTarget?.let(::adoptLaunchTarget)
        connectionStart.configure(
            kind = effectiveCarPlayMethodKind(),
            trigger = launchTarget?.trigger,
        )
        startupPrerequisites.refresh()
        setContentView(buildContentView())
        recoveryUiController.start()
        activity.hostStore.applySystemBars()
        onBackPressedDispatcher.addCallback(
            activity,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (menuOpen) {
                        when {
                            hostUi?.navigateSettingsBack() == true -> Unit
                            settingsAssets.editorActive -> closeSafeAreaEditor()
                            else -> cancelSettingsEdits()
                        }
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            },
        )

        hostLogger.append(
            "Host started; MFI target=Bundled offline assets; " +
                "transport=${if (wirelessEnabled()) "wireless" else "wired"}",
        )
        if (launchTarget?.trigger == ProjectionLaunchTrigger.USER_SETTINGS) {
            openSettingsMenu()
            return
        }
        val reusedBackgroundSession = adoptBackgroundSession()
        if (reusedBackgroundSession) {
            ProjectionSessionService.start(applicationContext)
            renderHostUi()
        } else {
            startProjectionSessionServiceIfRequested()
            requestStartupPrerequisites()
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

    private fun adoptLaunchTarget(target: ProjectionLaunchTarget) {
        val method = target.methodKey
        require(method.protocol == protocolId) {
            "CarPlay cannot adopt ${method.protocol.value}/${method.method.value}"
        }
        settingsController.editProduct { settings ->
            settings.copy(
                projection = settings.projection.applyingLaunchTarget(target),
            )
        }
        connectionStart.adopt(target)
    }

    private fun requestStartupPrerequisites() {
        if (projectionApplication.userDisconnected || (!connectionStart.startRequested &&
            projectionApplication.phase != ProjectionPhase.RECOVERING)) return
        if (wirelessEnabled()) {
            activity.hostStore.requestConnectionPermissions(effectiveCarPlayMethod()) { granted ->
                if (isDestroyed || projectionApplication.userDisconnected || !connectionStart.startRequested) return@requestConnectionPermissions
                if (granted) {
                    startProjectionSessionServiceIfRequested()
                    maybeStartCarPlay()
                } else {
                    connectionStart.pause()
                    setConnectionStage(getString(com.geekplay.ui.host.R.string.host_ui_action_grant_permission), requiresAttention = true, retryAvailable = true)
                }
                renderHostUi()
            }
        } else {
            startupPrerequisites.requestWiredTransportConsent()
            if (startupPrerequisites.state.vpnConsentAvailable) startProjectionSessionServiceIfRequested()
            maybeStartCarPlay()
        }
    }

    private fun requestLocationPermission() {
        startupPrerequisites.requestLocationPermission()
    }

    private fun onStartupPrerequisiteEvent(
        event: CarPlayStartupPrerequisiteEvent,
    ) {
        when (event) {
            is CarPlayStartupPrerequisiteEvent.LocationPermissionResolved -> {
                if (event.preciseLocationGranted) {
                    hostLogger.append("Location permission granted")
                } else if (locationReportingEnabled) {
                    settingsController.editProduct {
                        it.copy(location = it.location.copy(reportingEnabled = false))
                    }
                    if (!menuOpen) {
                        settingsController.setDraft(
                            product = settingsController.commitProduct(productSettings.normalized()),
                        )
                    } else {
                        activity.hostStore.persistSettingsDraft()
                    }
                    hostLogger.append(
                        if (event.approximateLocationGranted) {
                            "Precise location permission denied; location reporting disabled"
                        } else {
                            "Location permission denied; location reporting disabled"
                        },
                    )
                }
                renderSettingsUi()
                if (!menuOpen) requestStartupPrerequisites()
            }
            is CarPlayStartupPrerequisiteEvent.VpnConsentResolved -> {
                if (projectionApplication.userDisconnected || !connectionStart.startRequested) return
                if (event.granted) {
                    startProjectionSessionServiceIfRequested()
                    maybeStartCarPlay()
                } else {
                    connectionStart.pause()
                    setConnectionStage(getString(R.string.carplay_status_vpn_denied), requiresAttention = true, retryAvailable = true)
                }
                renderHostUi()
            }
        }
    }

    override fun onResume() {
        startupPrerequisites.refresh()
        if (projectionApplication.phase == ProjectionPhase.IDLE) {
            refreshSelectedWirelessCandidates()
        }
        maybeStartCarPlay()
        activity.hostStore.applySystemBars()
        renderHostUi()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (hasFocus) {
            activity.hostStore.applySystemBars()
            renderHostUi()
        } else if (smoothnessBase != null && smoothness.running) {
            discardSmoothness()
        }
    }

    override fun onUserDisconnected() {
        if (!projectionApplication.userDisconnected) return
        abandonSmoothness()
        connectionStart.pause()
        if (displayControllerDelegate.isInitialized()) displayController.cancel()
        sessionController.detachHostConnection()
        if (menuOpen) cancelSettingsEdits()
        setConnectionStage(getString(if (projectionApplication.userDisconnectInProgress) {
            R.string.projection_status_disconnecting
        } else {
            R.string.projection_status_disconnected
        }))
        renderHostUi()
    }

    override fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) {
        sessionController.setMediaMetricsMonitor(monitor)
    }

    override fun mediaEvidence() = sessionController.mediaEvidence()
    override fun networkEvidence() = sessionController.networkEvidence()

    override fun onMediaMuteStateChanged() = renderHostUi()

    override fun onStop() {
        smoothnessHint.hide()
        discardSmoothness()
        // The controller, USB/iAP2 link, and VPN attachment intentionally outlive the UI.
    }

    override fun onConfigurationChanged(configuration: Configuration) {
        discardSmoothness()
        val previousHostDark = hostAppearance.resolveDark(darkMode)
        val nextDarkMode = isDarkMode(configuration.uiMode)
        darkMode = nextDarkMode
        if (previousHostDark != hostAppearance.resolveDark(nextDarkMode)) {
            syncAirPlayDarkMode()
        }
        renderSettingsUi()
        renderHostUi()
        activity.hostStore.applySystemBars()
        hostUi?.setStageMaxWidth((resources.displayMetrics.widthPixels * 0.78f).toInt())
        hostLogger.scrollToBottom()
        hostUi?.videoView?.post {
            val view = hostUi?.videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    override fun close() {
        controllerMaintenanceHandle?.close()
        controllerMaintenanceHandle = null
        smoothnessHint.hide()
        discardSmoothness()
        recoveryUiController.close()
        artworkPicker.close()
        stopTransactionController.close()
        if (displayControllerDelegate.isInitialized()) displayController.cancel()
        releaseCurrentVideoSurface()
        if (sessionControllerDelegate.isInitialized()) sessionController.close()
        if (hostLoggerDelegate.isInitialized()) hostLogger.close()
        teardownExecutor.shutdown()
    }

    private fun buildContentView(settingsNavigationDestination: String? = null): View {
        val shell = activity.hostStore.mountHostUi(
            settingsState = buildSettingsUiState(),
            videoOutput = HostVideoOutput.DIRECT_SURFACE,
            callbacks = HostUiCallbacks(
                onTouch = ::onHostTouch,
                onOpenSettings = ::openSettingsMenu,
                onRetryConnection = { retryConnection() },
                onLayoutSizeChanged = { width, height ->
                    scheduleDisplaySize(width, height)
                },
                commands = hostCommandCallbacks(),
            ),
            settingsNavigationDestination = settingsNavigationDestination,
        )
        shell.setVideoSurfaceListener(videoSurfaceListener)
        shell.setVideoGeometry(null)
        shell.setStageMaxWidth((resources.displayMetrics.widthPixels * 0.78f).toInt())
        renderHostUi()
        return shell.root
    }

    private fun remountHostUi() {
        val settingsNavigationDestination =
            if (menuOpen) hostUi?.settingsNavigationDestination() else null
        releaseCurrentVideoSurface()
        setContentView(buildContentView(settingsNavigationDestination))
        hostUi?.setLogText(hostLogger.renderedText())
        activity.hostStore.applySystemBars()
        refreshDisplaySizeAfterLayout()
    }

    private fun releaseCurrentVideoSurface() {
        hostUi?.setVideoSurfaceListener(null)
        presentationMountController.clearSurface()
    }

    private fun buildSettingsUiState(): HostSettingsUiState {
        val editorState = settingsAssets.editorState(
            useDraft = menuOpen,
            onChange = ::changeSafeAreaEditor,
            onSave = ::saveSafeAreaEditor,
            onCancel = ::closeSafeAreaEditor,
            onClose = ::closeSafeAreaEditor,
        )
        return activity.hostStore.buildSettingsUiState(
            protocolUiState = CarPlayProtocolSettingsUiState(
                displayPreview = displayPreviewText(),
                safeAreaSummary = safeAreaSummary(),
                assetsEditable = true,
                artwork = settingsAssets.artwork(useDraft = menuOpen),
                safeAreaEditor = editorState,
                advancedAudioMappingSupported = advancedAudioChannelMappingSupported,
                softwareHevcDecoderSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
                usesHostAudioOutput = usesHostAudioOutput,
            ),
            hotspotSummary = hotspotPresenter.summary(
                wirelessEnabled(),
                productSettings.networkFor(effectiveCarPlayMethod()).wirelessHotspotMode,
            ),
            manualHotspotError = activity.hostStore.manualHotspotError(),
            connection = buildConnectionUiState(),
        )
    }

    private fun buildConnectionUiState(): HostConnectionUiState {
        val video = sessionController.startupVideo
        val presentation = connectionPresenter.state
        return activity.hostStore.buildConnectionUiState(
            snapshot = HostProtocolConnectionSnapshot(
                method = sessionController.activeMethod ?: effectiveCarPlayMethod(),
                applicationPhase = projectionApplication.phase,
                startPending = connectionPending,
                hasSession = sessionController.hasConnection,
                screenStreamActive = sessionController.screenStreamActive && video.isReady(),
                stopInProgress = sessionController.stopping,
                requiresAttention = presentation.requiresAttention,
                status = when {
                    video == CarPlayStartupVideo.RETRYING_H264 && presentation.requiredSetupAction == null ->
                        getString(R.string.carplay_status_h264_fallback)
                    else -> presentation.stage.ifBlank { getString(R.string.carplay_status_waiting_usb_iphone) }
                },
                retryAvailable = presentation.retryAvailable || video == CarPlayStartupVideo.FAILED &&
                    presentation.problem?.requiredAction != com.geekplay.projection.RequiredUserAction.RESTART_APP,
                problem = presentation.problem,
                step = if (video == CarPlayStartupVideo.RETRYING_H264) com.geekplay.ui.host.HostConnectionStep.STARTING else presentation.step,
                requiredSetupAction = presentation.requiredSetupAction,
                videoStartupFailed = video == CarPlayStartupVideo.FAILED,
                repair = repairProgressUiState(),
            ),
        )
    }

    private fun displayPreviewText(): String {
        if (!sessionController.hasConnection) return getString(R.string.carplay_settings_preview_connection_waiting)
        val native = displayController.activeSize ?: currentActivitySize()
        if (native == null) return getString(R.string.carplay_settings_preview_connection_waiting)
        val requested = CarPlayDisplayScale.apply(
                AirPlayDisplayConfig(
                    widthPixels = native.widthPixels,
                    heightPixels = native.heightPixels,
                    widthPhysicalMm = widthPhysicalMm,
                    fps = fps,
                ),
                displayScaleTenths,
            )
        return getString(R.string.carplay_settings_preview_requested_canvas, requested.widthPixels, requested.heightPixels)
    }

    private fun onSettingsCommand(command: HostSettingsCommand) {
        val previous = productSettings
        if (!activity.hostStore.applySettingsCommand(command, buildConnectionUiState(), ::logSettingsCommandRejection)) {
            renderSettingsUi()
            return
        }
        when (command) {
            is HostSettingsCommand.ChangeHost -> applyHostSettingsEffects(previous.host)
            is HostSettingsCommand.ChangeLocation -> {
                if (
                    !previous.location.reportingEnabled &&
                    command.value.reportingEnabled &&
                    !startupPrerequisites.state.preciseLocationAvailable
                ) {
                    requestLocationPermission()
                }
            }
            is HostSettingsCommand.ChangeProtocolSettings -> {
                if (command.protocolId == protocolId) {
                    applyCarPlaySettingsDraft(protocolSettings.require(CarPlaySettings.KEY))
                }
            }
            HostSettingsCommand.Save -> saveSettingsAndReconnect()
            HostSettingsCommand.Cancel -> cancelSettingsEdits()
            HostSettingsCommand.EndTransientInteraction -> {
                renderSettingsUi()
            }
            is HostSettingsCommand.SelectAudioChannel,
            HostSettingsCommand.StopAudioChannelSample,
            HostSettingsCommand.ToggleMicrophoneTest,
            is HostSettingsCommand.ChangeAudio -> renderSettingsUi()
            is HostSettingsCommand.ObserveLocationPage -> Unit
            is HostSettingsCommand.ChangeAutomaticUpdateCheck,
            is HostSettingsCommand.SetUsageStatisticsEnabled -> renderSettingsUi()
            is HostSettingsCommand.ForgetAutoConnectDevice -> renderSettingsUi()
            is HostSettingsCommand.ChangeConnectionPreferences -> {
                if (command.methodKey.protocol == protocolId &&
                    previous.networkFor(command.methodKey).wirelessHotspotMode !=
                    productSettings.networkFor(command.methodKey).wirelessHotspotMode
                ) hotspotPresenter.reset()
                renderSettingsUi()
            }
            is HostSettingsCommand.SetProtocolEnabled,
            is HostSettingsCommand.SetConnectionKindEnabled -> {
                if (!sessionController.hasConnection && !projectionSettings.isMethodEnabled(effectiveCarPlayMethod())) {
                    connectionStart.pauseForHomeSelection()
                    connectionPresenter.update(getString(com.geekplay.ui.host.R.string.host_ui_not_connected))
                }
                renderSettingsUi()
            }
            is HostSettingsCommand.ChangePerformance,
            HostSettingsCommand.Persist -> Unit
        }
    }

    private fun logSettingsCommandRejection(reason: HostSettingsCommandRejection) {
        hostLogger.append("Settings command rejected: $reason")
    }

    private fun onConnectionCommand(command: HostConnectionCommand) {
        when (command) {
            is HostConnectionCommand.SelectProtocol -> {
                if (
                    activity.hostStore.selectProtocol(
                        protocolId = command.protocolId,
                        state = buildConnectionUiState(),
                        persistWhenIdle = !menuOpen,
                    ) == null
                ) return
                if (menuOpen) {
                    connectionStart.pause()
                    renderSettingsUi()
                } else {
                    connectionStart.pauseForHomeSelection()
                    activity.rememberHomeSelection(projectionSettings.methodKeyFor(command.protocolId))
                    connectionPresenter.update(getString(com.geekplay.ui.host.R.string.host_ui_not_connected))
                    renderHostUi()
                    activity.hostStore.refreshSelectedConnectionCandidates(buildConnectionUiState())
                }
            }
            is HostConnectionCommand.Start -> startProjectionFromHome(command)
            HostConnectionCommand.Disconnect -> disconnectProjectionFromSettings()
            HostConnectionCommand.OpenConnectionStatus -> {
                discardSmoothness()
                if (activity.hostStore.setConnectionStatusOpen(true)) renderHostUi()
            }
            HostConnectionCommand.ReturnToProjection -> returnToProjection()
            is HostConnectionCommand.SelectCandidate -> {
                activity.hostStore.selectConnectionCandidate(
                    method = command.methodKey,
                    candidateId = command.candidateId,
                ) {
                    renderHostUi()
                    renderSettingsUi()
                }
            }
            is HostConnectionCommand.RefreshCandidates -> {
                if (!buildConnectionUiState().connectEnabled) return
                activity.hostStore.refreshCandidatesFromUser(command.methodKey, ::renderHostUi)
            }
            is HostConnectionCommand.RepairProjectionController -> repairProjectionController()
        }
    }

    /**
     * Runs the registered controller repair, then reconnects with the same method.
     *
     * The maintenance backend stays the only owner of firmware writes; this coordinator only
     * forwards the user's decision and waits for the published snapshot.
     */
    private fun repairProjectionController() {
        val maintenance = activity.hostStore.projectionControllerMaintenance
        if (!maintenance.canRepairProjectionController(projectionApplication.phase)) {
            hostLogger.append("Controller repair rejected: not allowed in the current state")
            return
        }
        if (!maintenance.repair(effectiveCarPlayMethod())) {
            hostLogger.append("Controller repair rejected: maintenance backend is busy")
            return
        }
        awaitingRepairResult = true
        repairStage = null
        repairStageFailed = false
        hostLogger.append("Controller repair started; reconnecting after it completes")
        // Keep the failure problem so the repair entry survives a failed repair and stays visible.
        val current = connectionPresenter.state
        connectionPresenter.update(
            stage = getString(com.geekplay.ui.host.R.string.host_ui_repairing_controller),
            step = current.step,
            requiresAttention = true,
            retryAvailable = true,
            problem = current.problem,
            requiredSetupAction = current.requiredSetupAction,
        )
    }

    /** Ladder facts for the home screen; null when no repair is running or has just failed. */
    private fun repairProgressUiState(): com.geekplay.ui.host.HostRepairProgressUiState? {
        val stage = repairStage ?: return null
        return com.geekplay.ui.host.HostRepairProgressUiState(
            stageCode = stage.wireCode(),
            stageLabel = getString(stage.labelResource()),
            stepIndex = stage.ladderIndex(),
            state = if (repairStageFailed) {
                com.geekplay.ui.host.HostRepairStageState.FAILED
            } else {
                com.geekplay.ui.host.HostRepairStageState.RUNNING
            },
        )
    }

    private fun com.geekplay.recovery.ProjectionControllerRepairStage.wireCode(): String =
        when (this) {
            com.geekplay.recovery.ProjectionControllerRepairStage.PREPARING -> "preparing"
            com.geekplay.recovery.ProjectionControllerRepairStage.VERIFYING -> "validating"
            com.geekplay.recovery.ProjectionControllerRepairStage.BACKING_UP -> "backing-up"
            com.geekplay.recovery.ProjectionControllerRepairStage.STOPPING_SERVICE -> "stopping-service"
            com.geekplay.recovery.ProjectionControllerRepairStage.WRITING_FIRMWARE -> "copying-target"
            com.geekplay.recovery.ProjectionControllerRepairStage.VERIFYING_FIRMWARE -> "verifying-target"
            com.geekplay.recovery.ProjectionControllerRepairStage.STARTING_SERVICE -> "starting-service"
            com.geekplay.recovery.ProjectionControllerRepairStage.COMPLETED -> "completed"
        }

    private fun com.geekplay.recovery.ProjectionControllerRepairStage.ladderIndex(): Int =
        when (this) {
            com.geekplay.recovery.ProjectionControllerRepairStage.PREPARING -> -1
            com.geekplay.recovery.ProjectionControllerRepairStage.VERIFYING -> 0
            com.geekplay.recovery.ProjectionControllerRepairStage.BACKING_UP -> 1
            com.geekplay.recovery.ProjectionControllerRepairStage.STOPPING_SERVICE -> 2
            com.geekplay.recovery.ProjectionControllerRepairStage.WRITING_FIRMWARE -> 3
            com.geekplay.recovery.ProjectionControllerRepairStage.VERIFYING_FIRMWARE -> 4
            com.geekplay.recovery.ProjectionControllerRepairStage.STARTING_SERVICE -> 5
            com.geekplay.recovery.ProjectionControllerRepairStage.COMPLETED -> 6
        }

    private fun com.geekplay.recovery.ProjectionControllerRepairStage.labelResource(): Int =
        when (this) {
            com.geekplay.recovery.ProjectionControllerRepairStage.PREPARING -> R.string.carplay_repair_stage_preparing
            com.geekplay.recovery.ProjectionControllerRepairStage.VERIFYING -> R.string.carplay_repair_stage_verifying
            com.geekplay.recovery.ProjectionControllerRepairStage.BACKING_UP -> R.string.carplay_repair_stage_backing_up
            com.geekplay.recovery.ProjectionControllerRepairStage.STOPPING_SERVICE -> R.string.carplay_repair_stage_stopping_service
            com.geekplay.recovery.ProjectionControllerRepairStage.WRITING_FIRMWARE -> R.string.carplay_repair_stage_writing_firmware
            com.geekplay.recovery.ProjectionControllerRepairStage.VERIFYING_FIRMWARE -> R.string.carplay_repair_stage_verifying_firmware
            com.geekplay.recovery.ProjectionControllerRepairStage.STARTING_SERVICE -> R.string.carplay_repair_stage_starting_service
            com.geekplay.recovery.ProjectionControllerRepairStage.COMPLETED -> R.string.carplay_repair_stage_completed
        }

    /** `code: detail` so the failing firmware stage survives into the UI and the log. */
    private fun repairFailureReason(state: ProjectionControllerMaintenanceState): String {
        val code = state.failureType ?: "unverified-firmware"
        val detail = state.failureDetail?.trim().orEmpty()
        return if (detail.isEmpty() || detail == code) code else "$code: $detail"
    }

    /** Offers the repair action only when the current snapshot explains an iAP2-ready failure. */
    private fun maybeOfferControllerRepair(failure: CarPlayFailure) {
        if (failure.kind != CarPlayFailureKind.IAP2_READY) {
            // Any other failure ends the repair story; do not leave a stale ladder on screen.
            repairStage = null
            repairStageFailed = false
            return
        }
        val maintenance = activity.hostStore.projectionControllerMaintenance
        if (!maintenance.snapshot().supported) return
        awaitingRepairOffer = true
        maintenance.inspect()
    }

    private fun onControllerMaintenanceChanged(
        state: ProjectionControllerMaintenanceState,
    ) {
        if (state.loading) {
            // Only our own repair may drive the ladder; an unrelated inspect shares this state.
            if (awaitingRepairResult) {
                repairStage = state.progressStage ?: repairStage
                renderHostUi()
            }
            return
        }
        if (awaitingRepairResult) {
            awaitingRepairResult = false
            if (state.failureType == null && CarPlayControllerRepairPolicy.isRepaired(state.snapshot)) {
                hostLogger.append("Controller repair completed; retrying the connection")
                if (!retryConnection()) {
                    hostLogger.append("Controller repair finished but the connection did not restart")
                    renderHostUi()
                }
            } else {
                repairStage = state.progressStage ?: repairStage
                repairStageFailed = true
                val reason = repairFailureReason(state)
                hostLogger.append("Controller repair failed: $reason")
                val current = connectionPresenter.state
                connectionPresenter.update(
                    stage = getString(
                        com.geekplay.ui.host.R.string.host_ui_repair_failed,
                        reason,
                    ),
                    step = current.step,
                    requiresAttention = true,
                    retryAvailable = true,
                    problem = current.problem,
                    requiredSetupAction = current.requiredSetupAction,
                )
            }
            return
        }
        if (!awaitingRepairOffer) return
        awaitingRepairOffer = false
        if (!CarPlayControllerRepairPolicy.shouldOfferRepair(
                failureKind = CarPlayFailureKind.IAP2_READY,
                snapshot = state.snapshot,
            )
        ) {
            return
        }
        val current = connectionPresenter.state
        val problem = current.problem ?: return
        repairStage = null
        repairStageFailed = false
        // A newer attempt may already own the presentation; only annotate the failure we saw.
        if (!current.requiresAttention || problem.diagnosticCode != IAP2_READY_DIAGNOSTIC_CODE) {
            return
        }
        hostLogger.append("Controller repair offered for the iAP2-ready failure")
        connectionPresenter.update(
            // Repair-capable hosts explain the controller, not the phone; hosts without a
            // maintenance backend keep the generic "iPhone did not answer" message.
            stage = getString(com.geekplay.ui.host.R.string.host_ui_repair_offer_stage),
            step = current.step,
            requiresAttention = true,
            retryAvailable = true,
            problem = problem.copy(
                requiredAction = com.geekplay.projection.RequiredUserAction.REPAIR_PROJECTION_CONTROLLER,
            ),
            requiredSetupAction = current.requiredSetupAction,
        )
    }

    private fun onProtocolCommand(command: HostProtocolCommand) {
        if (buildConnectionUiState().disconnectEnabled) return
        if (command.protocolId != protocolId) {
            hostLogger.append(
                "Ignored command for ${command.protocolId.value} in CarPlay host",
            )
            return
        }
        when (command) {
            CarPlayHostCommand.ChooseArtwork -> artworkPicker.chooseArtwork()
            CarPlayHostCommand.UseDefaultArtwork -> {
                settingsAssets.changeArtwork(null)
                persistSettingsAssetsDraft()
                renderSettingsUi()
            }
            CarPlayHostCommand.OpenSafeAreaEditor -> openSafeAreaEditor()
            CarPlayHostCommand.ResetSafeArea -> resetSafeAreaForCurrentSize()
            else -> hostLogger.append(
                "Ignored unknown CarPlay host command ${command::class.java.name}",
            )
        }
    }

    private fun onVehicleCommand(command: HostVehicleCommand) {
        if (activity.hostStore.submitVehicleCommand(command)) renderSettingsUi()
    }

    override fun onSteeringWheelLearningCompleted(
        keyCode: Int,
        command: VehicleInputCommand,
    ) {
        activity.hostStore.persistSettingsDraft()
        hostLogger.append(
            getString(
                com.geekplay.ui.host.R.string.host_settings_steering_wheel_learned,
                keyCode,
                command.name,
            ),
        )
        renderSettingsUi()
    }

    private fun onMaintenanceCommand(command: HostMaintenanceCommand) {
        activity.hostStore.submitMaintenanceCommand(
            command = command,
            onUnavailable = ::renderSettingsUi,
            onPermissionsChanged = {
                startupPrerequisites.refresh()
                renderSettingsUi()
            },
            onExternalActivityFailure = { error ->
                hostLogger.append(
                    "System settings are unavailable: " +
                        (error.message ?: error.javaClass.simpleName),
                )
            },
        )
    }

    private fun hostCommandCallbacks() = HostCommandCallbacks(
        settings = ::onSettingsCommand,
        connection = ::onConnectionCommand,
        protocol = ::onProtocolCommand,
        vehicle = ::onVehicleCommand,
        maintenance = ::onMaintenanceCommand,
    )

    private fun startProjectionFromHome(intent: HostConnectionCommand.Start) {
        if (sessionController.stopping || projectionApplication.phase != ProjectionPhase.IDLE) return
        repairStage = null
        repairStageFailed = false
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
        if (menuOpen) {
            saveSettingsAndReconnect()
            return
        }
        settingsController.commitProduct(productSettings.normalized())
        renderHostUi()
        if (
            switchProtocolIfNeeded(
                projection = nextProjection,
                trigger = ProjectionLaunchTrigger.USER_START,
            )
        ) return
        requestStartupPrerequisites()
    }

    private fun returnToProjection() {
        val returned = activity.hostStore.setConnectionStatusOpen(false)
        if (menuOpen) saveSettingsAndReconnect() else if (returned) renderHostUi()
    }

    private fun disconnectProjectionFromSettings() {
        projectionApplication.disconnectByUser()
    }

    private fun applyHostSettingsEffects(previous: HostSettings) {
        val barsChanged =
            hideTopBar != previous.hideTopBar || hideBottomBar != previous.hideBottomBar
        if (previous.debugLogsEnabled && !debugLogsEnabled) hostLogger.clearScreen()
        if (barsChanged) {
            activity.hostStore.applySystemBars()
            refreshDisplaySizeAfterLayout()
        }
        renderHostUi()
    }

    private fun applyCarPlaySettingsDraft(value: CarPlaySettings) {
        settingsController.editProtocol {
            it.with(CarPlaySettings.KEY, value.normalized())
        }
        renderSettingsUi()
    }

    private fun renderSettingsUi() {
        if (menuOpen) hostUi?.renderSettings(buildSettingsUiState())
    }

    private fun restoreSettingsBaseline() {
        settingsController.cancelDraft()
        settingsAssets.discard()
        startupPrerequisites.refresh()
        renderHostUi()
        activity.hostStore.applySystemBars()
        syncAirPlayDarkMode()
        renderSettingsUi()
        refreshDisplaySizeAfterLayout()
    }

    private fun currentActivitySize(): DisplaySize? {
        val view = hostUi?.videoView
        if (view != null && view.width > 0 && view.height > 0) {
            return DisplaySize(view.width, view.height)
        }
        return if (displayControllerDelegate.isInitialized()) displayController.activeSize else null
    }

    private fun safeAreaSummary(): String {
        val size = currentActivitySize()
            ?: return getString(R.string.carplay_settings_safe_area_waiting)
        val mapping = selectedSafeArea(size)
        return if (mapping == null) {
            getString(
                R.string.carplay_settings_safe_area_full,
                size.widthPixels,
                size.heightPixels,
            )
        } else {
            getString(
                R.string.carplay_settings_safe_area_custom,
                mapping.widthPixels,
                mapping.heightPixels,
                mapping.left,
                mapping.top,
                size.widthPixels,
                size.heightPixels,
            )
        }
    }

    private fun selectedSafeArea(size: DisplaySize): DisplayArea? =
        settingsAssets.selectedSafeArea(size, useDraft = menuOpen)

    private fun openSafeAreaEditor() {
        val size = currentActivitySize()
        if (size == null) {
            hostLogger.append("Safe area editor is unavailable before display layout")
            return
        }
        settingsAssets.openEditor(size)
        // Keep the current activity size; changing system bars here would remap the safe area.
        renderHostUi()
        renderSettingsUi()
        hostLogger.append(
            "Safe area editor opened for ${size.widthPixels}x${size.heightPixels}; " +
                "drag the four boundaries",
        )
    }

    private fun closeSafeAreaEditor() {
        if (!settingsAssets.closeEditor()) return
        renderHostUi()
        renderSettingsUi()
        hostLogger.append("Safe area editor closed")
    }

    private fun saveSafeAreaEditor(area: DisplayArea) {
        if (buildConnectionUiState().disconnectEnabled) return
        val size = settingsAssets.saveEditorArea(area) ?: return
        persistSettingsAssetsDraft()
        hostLogger.append(
            "Safe area draft updated for ${size.widthPixels}x${size.heightPixels}: " +
                "${area.widthPixels}x${area.heightPixels} at (${area.left}, ${area.top})",
        )
        closeSafeAreaEditor()
    }

    private fun changeSafeAreaEditor(area: DisplayArea) {
        if (buildConnectionUiState().disconnectEnabled) return
        val size = settingsAssets.changeEditorArea(area) ?: return
        persistSettingsAssetsDraft()
        renderSettingsUi()
        hostLogger.append(
            "Safe area draft updated for ${size.widthPixels}x${size.heightPixels}: " +
                "${area.widthPixels}x${area.heightPixels} at (${area.left}, ${area.top})",
        )
    }

    private fun resetSafeAreaForCurrentSize() {
        if (buildConnectionUiState().disconnectEnabled) return
        val size = currentActivitySize()
        if (size == null) {
            hostLogger.append("Safe area reset is unavailable before display layout")
            return
        }
        settingsAssets.changeSafeArea(size, null)
        persistSettingsAssetsDraft()
        renderSettingsUi()
        hostLogger.append(
            "Safe area reset to full screen for " +
                "${size.widthPixels}x${size.heightPixels}",
        )
    }

    private fun refreshDisplaySizeAfterLayout() {
        hostUi?.videoView?.post {
            val view = hostUi?.videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    private fun normalizedManufacturer(): String =
        manufacturer.trim().ifBlank { CarPlaySettings.DEFAULT_MANUFACTURER }

    private fun normalizedModel(): String =
        model.trim().ifBlank { CarPlaySettings.DEFAULT_MODEL }

    private fun adoptBackgroundSession(): Boolean {
        if (sessionController.hasConnection) return true
        return when (val outcome = sessionController.adopt()) {
            CarPlaySessionStartOutcome.Busy,
            is CarPlaySessionStartOutcome.Failed,
            -> false
            is CarPlaySessionStartOutcome.Attached -> {
                attachCarPlaySession(outcome.attachment)
                hostLogger.append(
                    if (outcome.attachment.reusedAirPlayService) {
                        "Reusing existing background CarPlay service"
                    } else {
                        "Reusing existing background CarPlay session"
                    },
                )
                setConnectionStage(
                    if (outcome.attachment.reusedAirPlayService) {
                        getString(R.string.carplay_status_service_running)
                    } else {
                        getString(R.string.carplay_status_session_running)
                    },
                )
                renderHostUi()
                true
            }
        }
    }

    private fun startCarPlay(size: DisplaySize) {
        if (
            !projectionSettings.isMethodEnabled(effectiveCarPlayMethod()) ||
            sessionController.stopping ||
            menuOpen ||
            projectionApplication.phase != ProjectionPhase.IDLE
        ) {
            return
        }
        val launchRequest = createCarPlayLaunchRequest(size) ?: run {
            connectionStart.pause()
            renderHostUi()
            return
        }
        connectionPresenter.update(connectionPresenter.state.stage)
        hostLogger.append(
            "Starting CarPlay at ${size.widthPixels}x${size.heightPixels}; " +
                "transport=${if (wirelessEnabled()) "wireless" else "wired"}",
        )
        Log.i(
            TAG,
            "start CarPlay command display=${size.widthPixels}x${size.heightPixels} " +
                "transport=${if (wirelessEnabled()) "wireless" else "wired"}",
        )
        when (val outcome = sessionController.start(launchRequest)) {
            CarPlaySessionStartOutcome.Busy -> Unit
            is CarPlaySessionStartOutcome.Failed -> {
                Log.e(TAG, "Could not start CarPlay", outcome.error)
                hostLogger.append(
                    "Could not start CarPlay: " +
                        (outcome.error.message ?: outcome.error.javaClass.simpleName),
                )
                setConnectionStage(
                    getString(R.string.carplay_status_failed),
                    requiresAttention = true,
                )
            }
            is CarPlaySessionStartOutcome.Attached ->
                attachCarPlaySession(outcome.attachment)
        }
    }

    private fun createCarPlayLaunchRequest(size: DisplaySize): CarPlayLaunchRequest? {
        return try {
            val productSettings = productSettings.normalized()
            val connectionMethod = effectiveCarPlayMethod()
            launchRequestFactory.create(
                displaySize = activity.hostStore.projectionDisplaySize() ?: size,
                facts = CarPlayLaunchRequestFacts(
                    productIdentity = activity.hostStore.productIdentity,
                    productSettings = productSettings.copy(location = productSettings.location.copy(
                        reportingEnabled = productSettings.location.reportingEnabled && startupPrerequisites.state.preciseLocationAvailable,
                    )),
                    settings = carPlaySettings,
                    connectionMethod = connectionMethod,
                    selectedCandidateId =
                        activity.hostStore.selectedConnectionCandidateId(
                            connectionMethod,
                        ),
                    microphoneAvailable =
                        startupPrerequisites.state.microphoneAvailable,
                    advancedAudioChannelMappingSupported =
                        advancedAudioChannelMappingSupported,
                    maximumDisplaySize = displayController.maximumSize,
                ),
            )
        } catch (error: Throwable) {
            Log.e(TAG, "Could not prepare CarPlay host facts", error)
            hostLogger.append(
                "Could not prepare CarPlay host facts: " +
                    (error.message ?: error.javaClass.simpleName),
            )
            setConnectionStage(
                getString(R.string.carplay_status_failed),
                requiresAttention = true,
            )
            null
        }
    }

    private fun effectiveCarPlayMethod(): com.geekplay.projection.ConnectionMethodKey =
        connectionStart.effectiveMethod(projectionSettings)

    private fun effectiveCarPlayMethodKind(): ConnectionMethodKind =
        activity.hostStore.connectionMethodKind(effectiveCarPlayMethod())

    private fun wirelessEnabled(): Boolean =
        effectiveCarPlayMethodKind() == ConnectionMethodKind.WIRELESS

    private fun syncAirPlayDarkMode() {
        sessionController.setNightMode(hostAppearance.resolveDark(darkMode))
    }

    private fun attachCarPlaySession(attachment: CarPlaySessionAttachment) {
        connectionStart.markStartConsumed()
        displayController.attach(attachment.displaySize)
        activity.hostStore.attachMediaMetrics()
        syncAirPlayDarkMode()
    }

    private fun scheduleDisplaySize(width: Int, height: Int) {
        val size = activity.hostStore.projectionDisplaySize(width, height) ?: return
        displayController.schedule(size.widthPixels, size.heightPixels)
    }

    private fun onDisplayChanged(change: CarPlayDisplayChange) {
        renderSettingsUi()
        if (smoothnessBase != null || sessionController.startupVideo == CarPlayStartupVideo.RETRYING_H264) return
        val previous = change.previous
        val acceptedSize = change.current
        if (previous == null) {
            hostLogger.append(
                "Display detected: " +
                    "${acceptedSize.widthPixels}x${acceptedSize.heightPixels}",
            )
            maybeStartCarPlay()
        } else if (connectionPresenter.state.retryAvailable || activity.hostStore.displayRecoveryFailed) {
            hostLogger.append(
                "Display updated while waiting for manual retry: " +
                    "${previous.widthPixels}x${previous.heightPixels} -> " +
                    "${acceptedSize.widthPixels}x${acceptedSize.heightPixels}",
            )
        } else if (change.shouldReconcile) {
            reconcileCarPlay(
                "Display orientation changed; renegotiating rectangular CarPlay " +
                    "${previous.widthPixels}x${previous.heightPixels} -> " +
                    "${acceptedSize.widthPixels}x${acceptedSize.heightPixels}",
                displayOnly = true,
                orientationChanged = (previous.widthPixels >= previous.heightPixels) !=
                    (acceptedSize.widthPixels >= acceptedSize.heightPixels),
            )
        }
    }

    private fun connectionPermissionsReady(): Boolean = if (wirelessEnabled()) {
        activity.hostStore.connectionPermissionsGranted(effectiveCarPlayMethod())
    } else {
        startupPrerequisites.state.vpnConsentAvailable
    }

    private fun maybeStartCarPlay() {
        if (projectionApplication.userDisconnected) return
        if (connectionPresenter.state.retryAvailable || connectionStart.pausedByUser) return
        if (projectionApplication.phase == ProjectionPhase.IDLE && !connectionStart.startRequested) return
        if (!projectionSettings.isMethodEnabled(effectiveCarPlayMethod())) return
        when (projectionApplication.phase) {
            ProjectionPhase.RUNNING -> {
                adoptBackgroundSession()
                return
            }
            ProjectionPhase.RECOVERING -> {
                val recovery = projectionApplication.recoveryState
                if (recovery is ProjectionRecoveryState.Reconnect) {
                    maybeStartRecoveryReconnect(recovery)
                }
                return
            }
            ProjectionPhase.STOPPING -> return
            ProjectionPhase.IDLE -> Unit
        }
        if (wirelessEnabled() && !connectionStart.wirelessStartRequested) return
        val size = displayController.activeSize ?: return
        if (
            !connectionPermissionsReady() ||
            sessionController.stopping ||
            menuOpen ||
            projectionApplication.phase != ProjectionPhase.IDLE
        ) {
            return
        }
        startCarPlay(size)
    }

    private fun maybeStartRecoveryReconnect(
        recovery: ProjectionRecoveryState.Reconnect,
    ) {
        if (recovery.plan.sourceMethod != CarPlayConnectionMethods.WIRELESS) return
        val size = displayController.activeSize ?: return
        if (
            !connectionPermissionsReady() ||
            sessionController.stopping ||
            menuOpen
        ) {
            return
        }
        val request = createCarPlayLaunchRequest(size) ?: return
        when (
            val outcome = sessionController.startRecovery(
                caseId = recovery.caseId,
                request = request,
            )
        ) {
            CarPlaySessionStartOutcome.Busy -> Unit
            is CarPlaySessionStartOutcome.Failed -> {
                Log.e(
                    TAG,
                    "Could not reconnect CarPlay after projection-controller recovery",
                    outcome.error,
                )
                setConnectionStage(
                    getString(
                        R.string.projection_recovery_failed,
                        outcome.error.message ?: outcome.error.javaClass.simpleName,
                    ),
                    requiresAttention = true,
                )
            }
            is CarPlaySessionStartOutcome.Attached ->
                attachCarPlaySession(outcome.attachment)
        }
    }

    private fun logSessionStopOutcome(outcome: CarPlaySessionStopOutcome): Boolean {
        val result = outcome.result
        if (
            result is com.geekplay.application.StopProjectionResult.Stopped &&
            result.exceededWarningTimeout
        ) {
            Log.w(TAG, "CarPlay teardown exceeded ${CONTROLLER_CLOSE_TIMEOUT_MILLIS}ms")
        } else if (
            result is com.geekplay.application.StopProjectionResult.Incomplete
        ) {
            Log.e(TAG, "CarPlay teardown did not complete; ownership remains Stopping")
        }
        return outcome.clean
    }

    private fun reconcileCarPlay(
        reason: String,
        stageMessage: String = getString(R.string.carplay_status_reconfiguring),
        displayOnly: Boolean = false,
        orientationChanged: Boolean = false,
    ) {
        if (sessionController.stopping || menuOpen) return
        val size = displayController.activeSize ?: return
        if (!sessionController.hasConnection) {
            maybeStartCarPlay()
            return
        }
        val request = createCarPlayLaunchRequest(size) ?: return
        hostLogger.append(reason)
        setConnectionStage(stageMessage)
        val startedAt = if (orientationChanged) System.nanoTime() else 0L
        Log.i(
            TAG,
            "$reason; reconciling CarPlay at ${size.widthPixels}x${size.heightPixels}",
        )
        when (sessionController.reconcile(request, displayOnly)) {
            CarPlaySessionReconcileOutcome.Accepted -> {
                hostLogger.append(if (displayOnly) "CarPlay display change accepted" else "CarPlay runtime replacement accepted")
                if (orientationChanged) {
                    activity.hostStore.beginDisplayRecovery(::renderHostUi, startedAt) {
                        sessionController.currentLaunchRequest() != null
                    }
                    renderHostUi()
                }
            }
            CarPlaySessionReconcileOutcome.Unchanged -> {
                activity.hostStore.clearDisplayRecovery()
                renderHostUi()
            }
            CarPlaySessionReconcileOutcome.NoConnection -> maybeStartCarPlay()
            CarPlaySessionReconcileOutcome.LostOwnership -> maybeStartCarPlay()
        }
    }

    private fun retryConnection(): Boolean {
        repairStage = null
        repairStageFailed = false
        val state = connectionPresenter.state
        val retryDisplay = activity.hostStore.displayRecoveryFailed
        val checkingSetup = state.requiredSetupAction?.requiresConfirmation == true
        if ((!buildConnectionUiState().retryAvailable && !checkingSetup && !retryDisplay) || menuOpen || sessionController.stopping ||
            !projectionSettings.isMethodEnabled(effectiveCarPlayMethod())
        ) {
            return false
        }
        if (!projectionApplication.allowExplicitConnection()) return false
        if (retryDisplay) activity.hostStore.retryDisplayRecovery()
        connectionStart.retry(effectiveCarPlayMethodKind())
        if (!sessionController.hasConnection) {
            setConnectionStage(getString(R.string.carplay_status_retrying))
            if (retryDisplay) renderHostUi()
            requestStartupPrerequisites()
            return true
        }
        reconcileCarPlay(
            reason = "Manual connection retry requested",
            stageMessage = getString(R.string.carplay_status_retrying),
        )
        if (retryDisplay) renderHostUi()
        return true
    }

    private fun openSettingsMenu() {
        if (menuOpen || sessionController.stopping) return
        discardSmoothness()
        if (projectionApplication.phase == ProjectionPhase.IDLE && projectionSettings.selectedProtocol != protocolId) {
            activity.switchProtocol(ProjectionLaunchTarget(
                projectionSettings.methodKeyFor(projectionSettings.selectedProtocol), ProjectionLaunchTrigger.USER_SETTINGS,
            ))
            return
        }
        activity.hostStore.beginSettingsEdit()
        settingsAssets.begin(
            displaySize = currentActivitySize(),
        )
        presentationMountController.sendPointerFrame(HostPointerFrame.cancel())
        renderHostUi()
        activity.hostStore.applySystemBars()
        hostLogger.append("Settings opened")
        renderSettingsUi()
        refreshSelectedWirelessCandidates()
    }

    private fun refreshSelectedWirelessCandidates() {
        activity.hostStore.refreshSelectedConnectionCandidates(buildConnectionUiState())
    }

    private fun saveSettingsAndReconnect() {
        if (!menuOpen) return
        val commit = activity.hostStore.saveSettingsDraft()
        val settings = commit.current
        val destinationChanged =
            commit.previous.projection.selectedProtocol !=
                settings.projection.selectedProtocol ||
                commit.previous.projection.methodKeyFor(protocolId) !=
                settings.projection.methodKeyFor(protocolId)
        val impact = commit.impact.copy(
            restartProjection =
                commit.impact.restartProjection ||
                    settingsAssets.hasChanges(),
        )
        settingsAssets.commit()
        finishSettingsMenu("Settings saved")
        activity.hostStore.applySystemBars()
        syncAirPlayDarkMode()
        if (
            destinationChanged &&
            switchProtocolIfNeeded(
                projection = settings.projection,
                trigger = ProjectionLaunchTrigger.USER_OPEN,
            )
        ) return
        activity.hostStore.updateSteeringWheelBindings(settings.steeringWheel)
        activity.hostStore.cancelSteeringWheelLearning()
        if (impact.restartProjection) {
            reconcileCarPlay("Settings changed; applying")
        } else if (!reconcileDeferredCompatibilityDisplay()) {
            maybeStartCarPlay()
        }
    }

    private fun persistSettingsAssetsDraft() {
        if (
            menuOpen
        ) {
            settingsAssets.persistDraft()
            activity.hostStore.persistSettingsDraft()
        }
    }

    private fun finalizeSettingsForActiveReturn() {
        val commit = activity.hostStore.saveSettingsDraft()
        val impact = commit.impact.copy(
            restartProjection =
                commit.impact.restartProjection ||
                    settingsAssets.hasChanges(),
        )
        settingsAssets.commit()
        finishSettingsMenu("Settings saved on projection return")
        activity.hostStore.applySystemBars()
        syncAirPlayDarkMode()
        if (impact.restartProjection) {
            reconcileCarPlay("Settings changed; applying")
        } else {
            reconcileDeferredCompatibilityDisplay()
        }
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
                switchToProtocol(decision.target)
                true
            }
            is HostConnectionDestinationDecision.Unavailable -> {
                hostLogger.append(
                    "Selected protocol is unavailable: ${decision.protocolId.value}",
                )
                setConnectionStage(
                    getString(R.string.carplay_status_failed),
                    requiresAttention = true,
                )
                true
            }
        }

    private fun switchToProtocol(target: ProjectionLaunchTarget) {
        abandonSmoothness()
        stopTransactionController.switchProtocol(target)
    }

    private fun cancelSettingsEdits() {
        if (!menuOpen) return
        activity.hostStore.cancelSteeringWheelLearning()
        restoreSettingsBaseline()
        activity.hostStore.updateSteeringWheelBindings(productSettings.steeringWheel)
        finishSettingsMenu("Settings changes discarded")
        remountHostUi()
        if (!reconcileDeferredCompatibilityDisplay()) maybeStartCarPlay()
    }

    private fun finishSettingsMenu(prefix: String) {
        renderHostUi()
        hostLogger.append(prefix)
    }

    override fun canExitApplication(): Boolean =
        !sessionController.stopping && !stopTransactionController.inProgress

    override fun exitApplication() {
        abandonSmoothness()
        stopTransactionController.exitApplication()
    }

    private fun onStopTransactionStarting(operation: CarPlayStopOperation) {
        if (displayControllerDelegate.isInitialized()) displayController.cancel()
        if (operation == CarPlayStopOperation.Disconnect) {
            connectionStart.pause()
            setConnectionStage(getString(R.string.projection_status_disconnecting))
        }
        if (operation == CarPlayStopOperation.ExitApplication) {
            restoreSettingsBaseline()
            finishAndRemoveTask()
        }
        Log.i(TAG, "stop transaction started reason=${operation.reason}")
    }

    private fun onStopTransactionCompleted(completion: CarPlayStopCompletion) {
        val clean = logSessionStopOutcome(completion.outcome)
        Log.i(
            TAG,
            "stop transaction completed reason=${completion.operation.reason} clean=$clean",
        )
        when (val operation = completion.operation) {
            is CarPlayStopOperation.SwitchProtocol -> {
                if (!clean) {
                    runOnUiThread {
                        hostLogger.append("Projection teardown incomplete")
                        setConnectionStage(
                            getString(R.string.carplay_status_failed),
                            requiresAttention = true,
                        )
                    }
                    return
                }
                teardownExecutor.shutdown()
                runOnUiThread {
                    activity.switchProtocol(operation.target)
                }
            }
            CarPlayStopOperation.Disconnect -> {
                runOnUiThread {
                    if (clean) {
                        hotspotPresenter.reset()
                        setConnectionStage(
                            getString(R.string.projection_status_disconnected),
                        )
                    } else {
                        setConnectionStage(
                            getString(R.string.carplay_status_failed),
                            requiresAttention = true,
                        )
                    }
                    renderSettingsUi()
                }
            }
            CarPlayStopOperation.ExitApplication -> {
                if (clean) {
                    runCatching { projectionApplication.releaseIdleResources() }
                        .onFailure {
                            Log.w(TAG, "Could not release idle projection resources", it)
                        }
                }
                teardownExecutor.shutdown()
                Process.killProcess(Process.myPid())
            }
        }
    }

    private fun onHostTouch(view: View, event: MotionEvent): Boolean {
        if (menuOpen || (smoothnessBase != null && smoothness.running)) return true
        presentationMountController.sendPointerFrame(
            AndroidHostPointerFrameMapper.map(
                event = event,
                viewWidth = view.width,
                viewHeight = view.height,
                contentBounds = hostUi?.videoContentBounds,
            ),
        )
        return true
    }

    private fun setStatus(message: String, requiresAttention: Boolean = false) {
        runOnUiThread {
            setConnectionStage(message, requiresAttention)
            hostLogger.append(message)
        }
    }

    private fun setConnectionStage(
        message: String,
        requiresAttention: Boolean = false,
        retryAvailable: Boolean = false,
        problem: ProjectionProblem? = null,
    ) {
        connectionPresenter.update(
            stage = message,
            requiresAttention = requiresAttention,
            retryAvailable = retryAvailable,
            problem = problem,
        )
    }

    private fun renderHostUi() {
        renderSettingsUi()
        activity.hostStore.renderHostUi {
            HostUiState(
                settingsOpen = menuOpen,
                safeAreaEditorOpen = settingsAssets.editorActive,
                debugLogsEnabled = debugLogsEnabled,
                projection = connectionStart.projectionForDisplay(projectionSettings),
                connection = buildConnectionUiState(),
                mediaMuted = activity.hostStore.isMediaMuted(),
                returnMethod = hostSettings.returnMethod,
            )
        }
        val shell = hostUi
        if (shell != null && canOptimizeSmoothness && deferredCompatibilityDisplay() == null &&
            activity.hasWindowFocus() && activity.hostStore.projectionOnScreen
        ) {
            val palette = com.geekplay.ui.geekplay.geekPlayHostPalette(activity, hostAppearance)
            smoothnessHint.show(shell, palette) { confirmSmoothnessOptimization(fromCheck = false) {} }
        } else {
            smoothnessHint.hide()
        }
        if (smoothnessBase != null && smoothnessPanel?.parent !== hostUi?.root) renderSmoothnessPanel()
    }

    private fun onStartupVideoChanged() {
        if (!sessionController.stopping && !projectionApplication.userDisconnected) {
            try {
                if (settingsController.saveVerifiedCarPlayCodec(sessionController.startupVideo)) {
                    hostLogger.append("CarPlay rendered its first H.264 frame after H.265 failed; HEVC disabled in settings")
                }
            } catch (error: Exception) {
                Log.w(TAG, "Could not save the verified H.264 setting", error)
                Toast.makeText(activity, R.string.setup_save_failed, Toast.LENGTH_SHORT).show()
            }
        }
        renderHostUi()
        reconcileDeferredCompatibilityDisplay()
    }

    private fun reconcileDeferredCompatibilityDisplay(): Boolean {
        val (previous, current) = deferredCompatibilityDisplay() ?: return false
        reconcileCarPlay(
            "Applying the display size measured during H.264 compatibility reconnect",
            displayOnly = true,
            orientationChanged = (previous.widthPixels >= previous.heightPixels) != (current.widthPixels >= current.heightPixels),
        )
        return true
    }

    private fun deferredCompatibilityDisplay(): Pair<DisplaySize, DisplaySize>? {
        if (sessionController.startupVideo != CarPlayStartupVideo.VERIFIED_H264 || menuOpen) return null
        val previous = sessionController.displaySize ?: return null
        val current = displayController.activeSize ?: return null
        return if (previous != current) previous to current else null
    }

    private fun CarPlayStartupVideo?.isReady(): Boolean =
        this == CarPlayStartupVideo.READY || this == CarPlayStartupVideo.VERIFIED_H264

    override val canOptimizeSmoothness: Boolean
        get() = smoothnessBase == null && !menuOpen && projectionScreenActive && sessionController.startupVideo.isReady() && !sessionController.stopping &&
            !projectionApplication.userDisconnectInProgress

    override fun confirmSmoothnessOptimization(onStart: () -> Unit) = confirmSmoothnessOptimization(fromCheck = true, onStart)

    private fun canStartSmoothnessTest(fromCheck: Boolean): Boolean = canOptimizeSmoothness &&
        if (fromCheck) activity.hostStore.headUnitCheckOpen else activity.hostStore.projectionOnScreen

    private fun confirmSmoothnessOptimization(fromCheck: Boolean, onStart: () -> Unit) {
        if (!canStartSmoothnessTest(fromCheck)) return
        android.app.AlertDialog.Builder(activity)
            .setTitle(com.geekplay.ui.host.R.string.host_optimize_video_smoothness)
            .setMessage(R.string.video_trial_parked)
            .setNegativeButton(R.string.settings_cancel, null)
            .setPositiveButton(R.string.video_trial_start) { _, _ -> startSmoothnessTest(fromCheck, onStart) }
            .show()
    }

    @Suppress("DEPRECATION")
    private fun startSmoothnessTest(fromCheck: Boolean, onStart: () -> Unit) {
        if (!canStartSmoothnessTest(fromCheck)) return
        val base = sessionController.currentLaunchRequest()?.copy(videoTrial = null) ?: return
        onStart()
        smoothnessBase = base
        activity.hostStore.setConnectionStatusOpen(false)
        renderHostUi()
        val refresh = activity.windowManager.defaultDisplay.refreshRate
        smoothness.start(kotlin.math.round(refresh).toInt())
    }

    private fun reconcileVideoTrial(mode: SmoothnessMode?, trial: com.geekplay.protocol.carplay.CarPlayVideoTrial? = null): Boolean {
        val base = smoothnessBase ?: return false
        val request = if (mode == null) base else base.copy(
            settings = base.settings.copy(hevcEnabled = mode.codec == VideoCodec.H265),
            targetVideoFrameRate = mode.fps,
            videoTrial = trial,
        )
        return sessionController.reconcile(request) == CarPlaySessionReconcileOutcome.Accepted
    }

    private fun onSmoothnessFinished(best: SmoothnessMode?, last: SmoothnessMode?, reason: CarPlaySmoothnessTest.Completion) {
        if (smoothnessBase == null) return
        when (reason) {
            CarPlaySmoothnessTest.Completion.MEASURED -> {
                smoothnessResult = best
                if (best != last) reconcileVideoTrial(best)
                renderSmoothnessPanel()
                return
            }
            CarPlaySmoothnessTest.Completion.CONNECTION_FAILED -> {
                abandonSmoothness()
                if (!projectionApplication.userDisconnected) projectionApplication.disconnectByUser()
                Toast.makeText(activity, R.string.video_trial_connection_failed, Toast.LENGTH_LONG).show()
                return
            }
            CarPlaySmoothnessTest.Completion.CANCELED -> Unit
            CarPlaySmoothnessTest.Completion.INCONCLUSIVE ->
                Toast.makeText(activity, R.string.video_trial_invalid, Toast.LENGTH_LONG).show()
        }
        reconcileVideoTrial(null)
        abandonSmoothness()
    }

    private fun discardSmoothness() {
        if (smoothnessBase == null) return
        if (smoothness.running) smoothness.cancel() else {
            reconcileVideoTrial(null)
            abandonSmoothness()
        }
    }

    private fun abandonSmoothness() {
        if (smoothnessBase == null) return
        smoothnessBase = null
        smoothnessResult = null
        if (smoothness.running) smoothness.cancel()
        renderSmoothnessPanel()
    }

    private fun saveSmoothnessResult() {
        val best = smoothnessResult ?: return
        try {
            settingsController.applySetup(
                { it.copy(performance = it.performance.copy(targetVideoFrameRate = best.fps)) },
                { it.with(CarPlaySettings.KEY, it.require(CarPlaySettings.KEY).copy(hevcEnabled = best.codec == VideoCodec.H265)) },
            )
        } catch (error: Exception) {
            Log.w(TAG, "Could not save video test configuration", error)
            Toast.makeText(activity, R.string.setup_save_failed, Toast.LENGTH_SHORT).show()
            return
        }
        abandonSmoothness()
        renderHostUi()
    }

    private fun renderSmoothnessPanel() {
        smoothnessPanel?.let { (it.parent as? FrameLayout)?.removeView(it) }
        smoothnessPanel = null
        if (smoothnessBase == null) return
        val result = smoothnessResult
        val mode = result ?: smoothness.current ?: return
        val shell = hostUi ?: return
        val palette = com.geekplay.ui.geekplay.geekPlayHostPalette(activity, hostAppearance)
        val title = getString(when {
            result != null -> R.string.video_trial_result
            smoothness.stage == CarPlaySmoothnessTest.Stage.RECONNECTING -> R.string.video_trial_reconnecting
            else -> R.string.video_trial_measuring
        }, if (mode.codec == VideoCodec.H265) "H.265" else "H.264", mode.fps)
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(palette.surface)
                cornerRadius = dp(8).toFloat()
            }
            addView(TextView(activity).apply { text = title; textSize = 16f; setTextColor(palette.primaryText) })
            if (result != null) addView(TextView(activity).apply {
                text = getString(R.string.video_trial_shared_fps)
                setTextColor(palette.secondaryText)
            })
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER
                if (result != null) addView(hostSettingsActionButton(activity, getString(R.string.video_trial_use), palette,
                    primary = true, onClick = ::saveSmoothnessResult))
                addView(hostSettingsActionButton(activity, getString(if (result == null) R.string.video_trial_stop else R.string.video_trial_keep),
                    palette, onClick = ::discardSmoothness))
            })
        }
        smoothnessPanel = panel
        shell.root.addView(panel, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(12)
            marginStart = dp(8)
            marginEnd = dp(8)
        })
    }


    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val TAG = "geekplay-carplay"
        const val CONTROLLER_CLOSE_TIMEOUT_MILLIS = 4_000L

        /** `CarPlayFailureKind.IAP2_READY` maps to this protocol problem code. */
        const val IAP2_READY_DIAGNOSTIC_CODE = "protocol.iap2-ready"
    }

}
