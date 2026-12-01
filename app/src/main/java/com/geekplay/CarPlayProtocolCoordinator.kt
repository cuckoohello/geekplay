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
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import androidx.activity.OnBackPressedCallback
import com.geekplay.protocol.carplay.AndroidCarPlayStartupPrerequisiteController
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carplay.CarPlayStartupPrerequisiteEvent
import com.geekplay.protocol.carplay.CarPlayLaunchRequest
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
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProjectionProblem
import com.geekplay.protocol.carplay.toProjectionProblem
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.media.MainMediaAudioBuffer
import com.geekplay.media.MicrophoneGain
import com.geekplay.media.host.AndroidHostPointerFrameMapper
import com.geekplay.media.host.HostPointerFrame
import com.geekplay.media.host.HostProtocolPresentationMountController
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.recovery.ProjectionRecoveryState
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostCommandCallbacks
import com.geekplay.ui.host.HostMicrophoneTestUiState
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostUiCallbacks
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostUiState
import com.geekplay.ui.host.HostVideoOutput
import com.geekplay.ui.host.HostVideoSurfaceListener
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
    private val connectionPresenter = CarPlayConnectionPresenter(::updateDebugOverlays)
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
    private val microphoneTestDelegate = lazy {
        CarPlayMicrophoneTest(
            context = applicationContext,
            gainPercent = { microphoneGainPercent },
            isActive = { menuOpen && !isDestroyed },
            onChanged = {
                runOnUiThread {
                    if (!isDestroyed) renderSettingsUi()
                }
            },
        )
    }
    private val microphoneTest: CarPlayMicrophoneTest
        get() = microphoneTestDelegate.value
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
    private val mediaMetricsEnabled: Boolean
        get() = hostSettings.mediaMetricsEnabled
    private val moreGesturesToSettings: Boolean
        get() = hostSettings.moreGesturesToSettings
    private val hideTopBar: Boolean
        get() = hostSettings.hideTopBar
    private val hideBottomBar: Boolean
        get() = hostSettings.hideBottomBar
    private val fps: Int
        get() = performanceSettings.targetVideoFrameRate
    private val displayScaleTenths: Int
        get() = carPlaySettings.displayScaleTenths
    private val microphoneGainPercent: Int
        get() = carPlaySettings.microphoneGainPercent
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
    )
    override val connectionPending: Boolean
        get() = connectionStart.startRequested && !projectionApplication.userDisconnected

    private val mainHandler = Handler(Looper.getMainLooper())
    private val teardownExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val settingsGestureController by lazy {
        CarPlaySettingsGestureController(
            swipeDistancePixels = dp(THREE_FINGER_SWIPE_DISTANCE_DP).toFloat(),
        )
    }
    private val hostLoggerDelegate = lazy {
        HostSessionLogger(
            context = this,
            mainHandler = mainHandler,
            shell = { hostUi },
            visible = { debugLogsEnabled && !menuOpen },
            fileName = "carplay.log",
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
        updateDebugOverlays = ::updateDebugOverlays,
        onSessionActiveAccepted = ::syncAirPlayDarkMode,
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
    private val mediaMetricsControllerDelegate = lazy {
        CarPlayMediaMetricsOverlayController(
            context = this,
            shell = { hostUi },
            enabled = { mediaMetricsEnabled },
            visible = { !menuOpen && !settingsAssets.editorActive },
            fpsAxisMax = { fps.toFloat() },
            setPresentationMonitor = { monitor ->
                sessionController.setMediaMetricsMonitor(monitor)
            },
        )
    }
    private val mediaMetricsController: CarPlayMediaMetricsOverlayController
        get() = mediaMetricsControllerDelegate.value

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
            if (menuOpen) {
                finalizeSettingsForActiveReturn()
            }
            stopMicrophoneGainTest()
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
        requestStartupPrerequisites()
        renderHostUi()
    }

    override fun onCreate(intent: Intent) {
        hostLogger.initialize()
        connectionPresenter.update(getString(R.string.carplay_status_preparing))
        darkMode = isDarkMode(resources.configuration.uiMode)
        loadPersistedSettings()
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
                            settingsAssets.editorActive -> closeSafeAreaEditor()
                            hostUi?.navigateSettingsBack() == true -> Unit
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
        val reusedBackgroundSession = adoptBackgroundSession()
        if (reusedBackgroundSession) {
            ProjectionSessionService.start(applicationContext)
            updateDebugOverlays()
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

    private fun loadPersistedSettings() {
        val settings = settingsController.currentProduct
        settingsController.setDraft(protocol = settingsController.currentProtocol)
        val selectedNetworkMethod =
            settings.projection.methodKeyFor(settings.projection.selectedProtocol)
        val network = settings.networkFor(selectedNetworkMethod).copy(
            wirelessHotspotMode =
                if (
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.O &&
                    settings.networkFor(selectedNetworkMethod).wirelessHotspotMode ==
                    WirelessHotspotMode.LOCAL_ONLY_HOTSPOT
                ) {
                    WirelessHotspotMode.WIFI_P2P
                } else {
                    settings.networkFor(selectedNetworkMethod).wirelessHotspotMode
                },
        )
        settingsController.setDraft(product = settings.withNetwork(selectedNetworkMethod, network))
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
            is CarPlayStartupPrerequisiteEvent.MicrophonePermissionResolved -> {
                hostLogger.append(
                    if (event.granted) {
                        "Microphone permission granted"
                    } else {
                        "Microphone permission denied"
                    },
                )
                startProjectionSessionServiceIfRequested()
                requestStartupPrerequisites()
                if (event.granted && event.requestedForGainTest && menuOpen) {
                    startMicrophoneGainTest()
                } else {
                    renderSettingsUi()
                }
            }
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
                        settingsController.persistDraft(productSettings.normalized(), protocolSettings)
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
        }
    }

    override fun onUserDisconnected() {
        if (!projectionApplication.userDisconnected) return
        connectionStart.pause()
        if (displayControllerDelegate.isInitialized()) displayController.cancel()
        if (activity.hostStore.projectionWindowPreparing) activity.hostStore.finishProjectionWindowPreparation {}
        sessionController.detachHostConnection()
        setConnectionStage(getString(if (projectionApplication.userDisconnectInProgress) {
            R.string.projection_status_disconnecting
        } else {
            R.string.projection_status_disconnected
        }))
        renderHostUi()
    }

    override fun onMediaMuteStateChanged() = renderHostUi()

    override fun onStop() {
        stopMicrophoneGainTest()
        // The controller, USB/iAP2 link, and VPN attachment intentionally outlive the UI.
    }

    override fun onConfigurationChanged(configuration: Configuration) {
        val previousHostDark = hostAppearance.resolveDark(darkMode)
        val nextDarkMode = isDarkMode(configuration.uiMode)
        darkMode = nextDarkMode
        if (previousHostDark != hostAppearance.resolveDark(nextDarkMode)) {
            syncAirPlayDarkMode()
            remountHostUi()
        }
        activity.hostStore.applySystemBars()
        hostUi?.setStageMaxWidth((resources.displayMetrics.widthPixels * 0.78f).toInt())
        hostLogger.scrollToBottom()
        hostUi?.videoView?.post {
            val view = hostUi?.videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    override fun close() {
        stopMicrophoneGainTest()
        recoveryUiController.close()
        artworkPicker.close()
        stopTransactionController.close()
        if (displayControllerDelegate.isInitialized()) displayController.cancel()
        if (mediaMetricsControllerDelegate.isInitialized()) mediaMetricsController.close()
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
                onRetryConnection = ::retryConnection,
                onLayoutSizeChanged = { width, height ->
                    mediaMetricsController.updateLayout(width, height)
                    scheduleDisplaySize(width, height)
                },
                commands = hostCommandCallbacks(),
            ),
            settingsNavigationDestination = settingsNavigationDestination,
        )
        shell.setVideoSurfaceListener(videoSurfaceListener)
        shell.setVideoGeometry(null)
        shell.setStageMaxWidth((resources.displayMetrics.widthPixels * 0.78f).toInt())
        updateDebugOverlays()
        return shell.root
    }

    private fun remountHostUi() {
        val settingsNavigationDestination =
            if (menuOpen) hostUi?.settingsNavigationDestination() else null
        if (mediaMetricsControllerDelegate.isInitialized()) {
            mediaMetricsController.prepareForShellReplacement()
        }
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
        val microphoneState =
            if (microphoneTestDelegate.isInitialized()) {
                microphoneTest.state
            } else {
                CarPlayMicrophoneTestState()
            }
        val microphoneStatus = when {
            startupPrerequisites.state.awaitingMicrophonePermission ->
                getString(R.string.carplay_settings_microphone_permission_required)
            microphoneState.failed ->
                getString(R.string.carplay_settings_microphone_test_failed)
            microphoneState.running ->
                getString(R.string.carplay_settings_microphone_listening)
            else ->
                getString(
                    R.string.carplay_settings_value_percent,
                    microphoneState.peakPercent,
                )
        }
        return activity.hostStore.buildSettingsUiState(
            protocolUiState = CarPlayProtocolSettingsUiState(
                displayPreview = displayPreviewText(),
                safeAreaSummary = safeAreaSummary(),
                assetsEditable = true,
                artwork = settingsAssets.artwork(useDraft = menuOpen),
                safeAreaEditor = editorState,
                microphone = HostMicrophoneTestUiState(
                    enabled = menuOpen && projectionApplication.phase == ProjectionPhase.IDLE,
                    running = microphoneState.running,
                    peakPercent = microphoneState.peakPercent,
                    status = microphoneStatus,
                ),
                advancedAudioMappingSupported = advancedAudioChannelMappingSupported,
                softwareHevcDecoderSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
            ),
            hotspotSummary = hotspotPresenter.summary(wirelessEnabled()),
            manualHotspotError = activity.hostStore.manualHotspotError(),
            connection = buildConnectionUiState(),
        )
    }

    private fun buildConnectionUiState(): HostConnectionUiState =
        activity.hostStore.buildConnectionUiState(
            snapshot = HostProtocolConnectionSnapshot(
                method = sessionController.activeMethod ?: effectiveCarPlayMethod(),
                applicationPhase = projectionApplication.phase,
                startPending = connectionStart.startRequested && !projectionApplication.userDisconnected,
                hasSession = sessionController.hasConnection,
                screenStreamActive = sessionController.screenStreamActive,
                stopInProgress = sessionController.stopping,
                requiresAttention = connectionPresenter.state.requiresAttention,
                status = connectionPresenter.state.stage.ifBlank {
                    getString(R.string.carplay_status_waiting_usb_iphone)
                },
                retryAvailable = connectionPresenter.state.retryAvailable,
                problem = connectionPresenter.state.problem,
                step = connectionPresenter.state.step,
            ),
        )

    private fun displayPreviewText(): String {
        val native = displayController.activeSize ?: currentActivitySize()
        val resolution = if (native == null) {
            getString(R.string.carplay_settings_preview_handshake_waiting)
        } else {
            val negotiated = CarPlayDisplayScale.apply(
                AirPlayDisplayConfig(
                    widthPixels = native.widthPixels,
                    heightPixels = native.heightPixels,
                    widthPhysicalMm = widthPhysicalMm,
                    fps = fps,
                ),
                displayScaleTenths,
            )
            getString(
                R.string.carplay_settings_preview_handshake_dimensions,
                native.widthPixels,
                native.heightPixels,
                negotiated.widthPixels,
                negotiated.heightPixels,
            )
        }
        return buildList {
            add(resolution)
            add(
                getString(
                    R.string.carplay_settings_preview_identity,
                    normalizedManufacturer(),
                    normalizedModel(),
                ),
            )
            add(getString(R.string.carplay_settings_preview_frame_rate, fps))
            add(safeAreaSummary())
        }.joinToString(separator = "\n")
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
            is HostSettingsCommand.ChangeAudio,
            is HostSettingsCommand.ChangeConnectionPreferences -> renderSettingsUi()
            is HostSettingsCommand.SetProtocolEnabled,
            is HostSettingsCommand.SetConnectionKindEnabled,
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
                connectionStart.pause()
                if (!menuOpen && command.protocolId != protocolId) {
                    activity.switchProtocol(ProjectionLaunchTarget(
                        productSettings.projection.methodKeyFor(command.protocolId),
                        ProjectionLaunchTrigger.USER_OPEN,
                    ))
                    return
                }
                if (menuOpen) {
                    renderSettingsUi()
                } else {
                    renderHostUi()
                }
            }
            is HostConnectionCommand.Start -> startProjectionFromHome(command)
            HostConnectionCommand.Disconnect -> disconnectProjectionFromSettings()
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
        }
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
            CarPlayHostCommand.ToggleMicrophoneTest -> {
                if (microphoneTestDelegate.isInitialized() && microphoneTest.state.running) {
                    stopMicrophoneGainTest()
                } else {
                    startMicrophoneGainTest()
                }
                renderSettingsUi()
            }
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
        activity.hostStore.persistSettingsDraftIfValid()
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
        if (menuOpen && !validateManualHotspotSettings()) return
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
        if (!menuOpen) return
        saveSettingsAndReconnect()
    }

    private fun disconnectProjectionFromSettings() {
        projectionApplication.disconnectByUser()
    }

    private fun applyHostSettingsEffects(previous: HostSettings) {
        val barsChanged =
            hideTopBar != previous.hideTopBar || hideBottomBar != previous.hideBottomBar
        val metricsChanged = mediaMetricsEnabled != previous.mediaMetricsEnabled
        if (previous.debugLogsEnabled && !debugLogsEnabled) hostLogger.clearScreen()
        if (barsChanged) {
            activity.hostStore.applySystemBars()
            refreshDisplaySizeAfterLayout()
        }
        if (metricsChanged) mediaMetricsController.update()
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
        hotspotPresenter.reset(wirelessEnabled())
        updateDebugOverlays()
        activity.hostStore.applySystemBars()
        syncAirPlayDarkMode()
        renderSettingsUi()
        refreshDisplaySizeAfterLayout()
    }

    private fun startMicrophoneGainTest() {
        if (!menuOpen || projectionApplication.phase != ProjectionPhase.IDLE) {
            return
        }
        if (!startupPrerequisites.requestMicrophoneForGainTest()) {
            renderSettingsUi()
            return
        }
        microphoneTest.start()
    }

    private fun stopMicrophoneGainTest() {
        startupPrerequisites.cancelMicrophoneGainTestRequest()
        if (microphoneTestDelegate.isInitialized()) microphoneTest.stop()
    }

    private fun validateManualHotspotSettings(): Boolean {
        val error = activity.hostStore.manualHotspotError()
        if (error != null) renderSettingsUi()
        return error == null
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
                updateDebugOverlays()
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
                displaySize = size,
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
        if (mediaMetricsControllerDelegate.isInitialized()) {
            mediaMetricsController.attachPresentation()
        }
        syncAirPlayDarkMode()
    }

    private fun scheduleDisplaySize(width: Int, height: Int) {
        displayController.schedule(width, height)
    }

    private fun onDisplayChanged(change: CarPlayDisplayChange) {
        renderSettingsUi()
        val previous = change.previous
        val acceptedSize = change.current
        if (previous == null) {
            hostLogger.append(
                "Display detected: " +
                    "${acceptedSize.widthPixels}x${acceptedSize.heightPixels}",
            )
            maybeStartCarPlay()
        } else if (connectionPresenter.state.retryAvailable) {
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
            )
        }
    }

    private fun connectionPermissionsReady(): Boolean = if (wirelessEnabled()) {
        activity.hostStore.connectionPermissionsGranted(effectiveCarPlayMethod())
    } else {
        startupPrerequisites.state.vpnConsentAvailable
    }

    private fun maybeStartCarPlay() = maybeStartCarPlay(windowPrepared = false)

    private fun maybeStartCarPlay(windowPrepared: Boolean) {
        if (projectionApplication.userDisconnected) return
        val host = activity.hostStore
        if (host.projectionWindowPreparing && !windowPrepared) return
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
        if (!windowPrepared && host.prepareProjectionWindow()) {
            displayController.awaitStableLayout {
                host.finishProjectionWindowPreparation {
                    if (!isFinishing && !isDestroyed) maybeStartCarPlay(windowPrepared = true)
                }
            }
        } else {
            startCarPlay(size)
        }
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
        Log.i(
            TAG,
            "$reason; reconciling CarPlay at ${size.widthPixels}x${size.heightPixels}",
        )
        when (sessionController.reconcile(request)) {
            CarPlaySessionReconcileOutcome.Accepted -> {
                hostLogger.append("CarPlay runtime replacement accepted")
            }
            CarPlaySessionReconcileOutcome.NoConnection -> maybeStartCarPlay()
            CarPlaySessionReconcileOutcome.LostOwnership -> maybeStartCarPlay()
        }
    }

    private fun retryConnection() {
        if (!connectionPresenter.state.retryAvailable || menuOpen || sessionController.stopping) {
            return
        }
        if (!projectionApplication.allowExplicitConnection()) return
        connectionStart.retry(effectiveCarPlayMethodKind())
        if (!sessionController.hasConnection) {
            setConnectionStage(getString(R.string.carplay_status_retrying))
            requestStartupPrerequisites()
            return
        }
        reconcileCarPlay(
            reason = "Manual connection retry requested",
            stageMessage = getString(R.string.carplay_status_retrying),
        )
    }

    private fun openSettingsMenu() {
        if (menuOpen || sessionController.stopping) return
        stopMicrophoneGainTest()
        settingsController.beginEdit()
        settingsAssets.begin(
            displaySize = currentActivitySize(),
        )
        hotspotPresenter.reset(wirelessEnabled())
        presentationMountController.sendPointerFrame(HostPointerFrame.cancel())
        updateDebugOverlays()
        activity.hostStore.applySystemBars()
        hostLogger.append("Settings opened")
        renderSettingsUi()
        refreshSelectedWirelessCandidates()
    }

    private fun refreshSelectedWirelessCandidates() {
        val method = projectionSettings.methodKeyFor(projectionSettings.selectedProtocol)
        val capability = buildConnectionUiState().capability(method) ?: return
        if (
            capability.kind == ConnectionMethodKind.WIRELESS &&
            capability.initiation ==
            com.geekplay.projection.ConnectionInitiation.SELECT_DEVICE
        ) {
            activity.hostStore.refreshConnectionCandidates(method)
        }
    }

    private fun saveSettingsAndReconnect() {
        if (!menuOpen) return
        if (!validateManualHotspotSettings()) return
        val settings = productSettings.normalized()
        val commit = settingsController.saveDraft(settings, protocolSettings)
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
                trigger = ProjectionLaunchTrigger.USER_START,
            )
        ) return
        activity.hostStore.updateSteeringWheelBindings(settings.steeringWheel)
        activity.hostStore.cancelSteeringWheelLearning()
        if (impact.remountHostUi) remountHostUi()
        if (impact.restartProjection) {
            reconcileCarPlay("Settings changed; applying")
        } else {
            maybeStartCarPlay()
        }
    }

    private fun persistSettingsAssetsDraft() {
        if (
            menuOpen
        ) {
            settingsAssets.persistDraft()
            activity.hostStore.persistSettingsDraftIfValid()
        }
    }

    private fun finalizeSettingsForActiveReturn() {
        val draftIsValid = validateManualHotspotSettings()
        val settings =
            if (draftIsValid) productSettings.normalized()
            else settingsController.currentProduct
        val protocol =
            if (draftIsValid) protocolSettings
            else settingsController.currentProtocol
        val commit = settingsController.saveDraft(settings, protocol)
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
        stopTransactionController.switchProtocol(target)
    }

    private fun cancelSettingsEdits() {
        if (!menuOpen) return
        activity.hostStore.cancelSteeringWheelLearning()
        restoreSettingsBaseline()
        activity.hostStore.updateSteeringWheelBindings(productSettings.steeringWheel)
        finishSettingsMenu("Settings changes discarded")
        remountHostUi()
        maybeStartCarPlay()
    }

    private fun finishSettingsMenu(prefix: String) {
        stopMicrophoneGainTest()
        updateDebugOverlays()
        hostLogger.append(prefix)
    }

    override fun canExitApplication(): Boolean =
        !sessionController.stopping && !stopTransactionController.inProgress

    override fun exitApplication() {
        stopTransactionController.exitApplication()
    }

    private fun onStopTransactionStarting(operation: CarPlayStopOperation) {
        stopMicrophoneGainTest()
        if (displayControllerDelegate.isInitialized()) displayController.cancel()
        if (operation != CarPlayStopOperation.Disconnect) {
            if (mediaMetricsControllerDelegate.isInitialized()) mediaMetricsController.close()
        }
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
                        hotspotPresenter.reset(wirelessEnabled())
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
        if (menuOpen) return true
        return when (
            settingsGestureController.onTouch(
                event = event,
                viewWidth = view.width,
                viewHeight = view.height,
                edgeGestureEnabled = moreGesturesToSettings,
            )
        ) {
            CarPlaySettingsGestureAction.FORWARD_TO_PROJECTION -> {
                presentationMountController.sendPointerFrame(
                    AndroidHostPointerFrameMapper.map(
                        event = event,
                        viewWidth = view.width,
                        viewHeight = view.height,
                        contentBounds = hostUi?.videoContentBounds,
                    ),
                )
                true
            }
            CarPlaySettingsGestureAction.CONSUME -> true
            CarPlaySettingsGestureAction.CANCEL_PROJECTION_TOUCHES -> {
                presentationMountController.sendPointerFrame(
                    HostPointerFrame.cancel(view.width, view.height),
                )
                hostLogger.append("Three-finger swipe tracking started")
                true
            }
            CarPlaySettingsGestureAction.OPEN_SETTINGS -> {
                openSettingsMenu()
                true
            }
        }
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
            )
        }
    }

    private fun updateDebugOverlays() {
        renderHostUi()
        mediaMetricsController.update()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val TAG = "geekplay-carplay"
        const val CONTROLLER_CLOSE_TIMEOUT_MILLIS = 4_000L
        const val THREE_FINGER_COUNT = 3
        const val THREE_FINGER_SWIPE_DISTANCE_DP = 72
    }

}
