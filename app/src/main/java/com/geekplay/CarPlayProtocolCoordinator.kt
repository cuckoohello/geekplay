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
import android.view.WindowManager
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
import com.geekplay.configuration.HostUiId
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
import com.geekplay.media.host.HostDisplayUpdatePresentation
import com.geekplay.media.host.HostPointerFrame
import com.geekplay.media.host.HostProtocolPresentationMountController
import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.orchestration.CarPlayStatus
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
import java.io.Closeable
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
    private fun moveTaskToBack(nonRoot: Boolean): Boolean =
        activity.moveTaskToBack(nonRoot)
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
    private val settingsAssets = CarPlaySettingsAssets(this)
    private val hotspotPresenter = CarPlayHotspotPresenter(this)
    private val statusPresenter = CarPlayStatusPresenter(this) { wirelessEnabled() }
    private val connectionPresenter = CarPlayConnectionPresenter(::updateDebugOverlays)
    private val manualHotspotErrorPresenter = ManualHotspotErrorPresenter(this)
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
    private val uiMountController
        get() = activity.hostStore.uiMountController
    private val hostUi: HostUiShell?
        get() = uiMountController.current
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
    private val hostObservations = mutableListOf<Closeable>()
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
    private val uiMode: HostUiId
        get() = hostSettings.uiMode
    private val mountedSettingsPersistImmediately: Boolean
        get() =
            activity.hostStore.hostUiCatalog
                .require(activity.hostStore.uiMountController.mountedProviderId ?: uiMode)
                .settingsPersistImmediately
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
        get() = carPlaySettings.locationReportingEnabled
    private val menuOpen: Boolean
        get() = settingsController.isEditing
    private var darkMode = false
    private val connectionStart = ProtocolConnectionStartState(
        protocolId = protocolId,
        usbMethod = CarPlayConnectionMethods.USB,
    )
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
    private val controllerRestoreConfirmation =
        ProjectionControllerRestoreConfirmationController(
            context = this,
            settingsSupport = settingsSupportController,
            onUnavailable = ::renderSettingsUi,
        )
    private val exitConfirmation =
        ApplicationExitConfirmationController(
            context = this,
            canShow = {
                !sessionController.stopping && !stopTransactionController.inProgress
            },
            onConfirm = ::exitApplication,
        )
    private val sessionControllerDelegate = lazy {
        CarPlaySessionController(
            application = projectionApplication,
            presentations = presentationMountController,
            mainHandler = mainHandler,
            worker = teardownExecutor,
            warningTimeoutMillis = CONTROLLER_CLOSE_TIMEOUT_MILLIS,
            observer = object : CarPlaySessionControllerObserver {
                override fun onSessionActive() {
                    syncAirPlayDarkMode()
                    if (!menuOpen) hostLogger.append("AirPlay session active")
                }

                override fun onSessionEnded() {
                    setConnectionStage(
                        getString(R.string.carplay_status_session_ended),
                        requiresAttention = true,
                    )
                    hostLogger.append("AirPlay session ended; protocol recovery scheduled")
                }

                override fun onHostUiRequested() {
                    hostLogger.append("CarPlay requested the Android home screen")
                    if (!moveTaskToBack(true)) {
                        startActivity(
                            Intent(Intent.ACTION_MAIN)
                                .addCategory(Intent.CATEGORY_HOME)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }

                override fun onTransportError(failure: CarPlayFailure) {
                    setConnectionStage(
                        statusPresenter.present(failure),
                        requiresAttention = true,
                        problem = failure.toProjectionProblem(),
                    )
                    hostLogger.append(
                        "CarPlay transport error: ${failure.detail}; " +
                            "protocol recovery scheduled",
                    )
                }

                override fun onStatus(status: CarPlayStatus) {
                    updateHotspotStatus(status)
                    if (status is CarPlayStatus.Failed) {
                        hostLogger.append("CarPlay connection failed: ${status.failure.detail}")
                    }
                    setConnectionStage(
                        statusPresenter.present(status),
                        requiresAttention = status is CarPlayStatus.Failed,
                        retryAvailable =
                            status is CarPlayStatus.Failed &&
                                status.failure.requiresUserAction,
                        problem = (status as? CarPlayStatus.Failed)
                            ?.failure
                            ?.toProjectionProblem(),
                    )
                }

                override fun onScreenStreamChanged(active: Boolean) {
                    updateDebugOverlays()
                }

                override fun onDebugLog(generation: Long, message: String) {
                    if (!message.startsWith(PROTOCOL_TRACE_PREFIX)) {
                        hostLogger.appendProtocol(
                            generation = generation,
                            expectedGeneration = sessionController::observerGeneration,
                            message = message,
                        )
                    }
                }
            },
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
            displayPresentation = {
                presentationMountController.current as? HostDisplayUpdatePresentation
            },
            rotationLayout = { sessionController.rotationLayout },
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
        hostObservations += connectionDiscoveryPresenter.observe {
            if (isDestroyed) return@observe
            renderHostUi()
            renderSettingsUi()
            val carPlay = connectionDiscoveryPresenter.snapshot(
                CarPlayConnectionMethods.WIRELESS,
            )
            if (carPlay?.refreshing == false && connectionStart.wirelessStartRequested) {
                maybeStartCarPlay()
            }
        }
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
        hostObservations += settingsSupportController.observe {
            if (!isFinishing && !isDestroyed) renderSettingsUi()
        }
        recoveryUiController.start()
        applyFullscreenMode()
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
            updateDebugOverlays()
        } else {
            requestStartupPrerequisites()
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
        startupPrerequisites.requestStartupPrerequisites(
            wireless = wirelessEnabled(),
            locationReportingEnabled = locationReportingEnabled,
        )
        maybeStartCarPlay()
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
                    settingsController.editProtocol {
                        it.with(
                            CarPlaySettings.KEY,
                            carPlaySettings.copy(locationReportingEnabled = false).normalized(),
                        )
                    }
                    if (!menuOpen) {
                        settingsController.setDraft(
                            protocol = settingsController.commitProtocol(protocolSettings),
                        )
                    } else if (mountedSettingsPersistImmediately) {
                        settingsController.persistProtocolDraft(protocolSettings)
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
            is CarPlayStartupPrerequisiteEvent.WirelessPermissionsResolved -> {
                hostLogger.append(
                    if (event.granted) {
                        "Wireless startup permissions granted"
                    } else {
                        "Wireless startup permissions denied"
                    },
                )
                renderSettingsUi()
                maybeStartCarPlay()
            }
            is CarPlayStartupPrerequisiteEvent.VpnConsentResolved -> {
                if (event.granted) {
                    maybeStartCarPlay()
                } else {
                    setStatus(
                        getString(R.string.carplay_status_vpn_denied),
                        requiresAttention = true,
                    )
                }
            }
        }
    }

    override fun onResume() {
        settingsSupportController.refreshDaytimeRunningLight()
        startupPrerequisites.refresh()
        if (
            locationReportingEnabled &&
            !startupPrerequisites.state.preciseLocationAvailable &&
            !menuOpen
        ) {
            requestLocationPermission()
        }
        if (projectionApplication.phase == ProjectionPhase.IDLE) {
            refreshSelectedWirelessCandidates()
        }
        maybeStartCarPlay()
        applyFullscreenMode()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (hasFocus) applyFullscreenMode()
    }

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
        applyFullscreenMode()
        hostUi?.setStageMaxWidth((resources.displayMetrics.widthPixels * 0.78f).toInt())
        hostLogger.scrollToBottom()
        hostUi?.videoView?.post {
            val view = hostUi?.videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    override fun close() {
        stopMicrophoneGainTest()
        hostObservations.forEach(Closeable::close)
        hostObservations.clear()
        recoveryUiController.close()
        controllerRestoreConfirmation.close()
        artworkPicker.close()
        exitConfirmation.close()
        stopTransactionController.close()
        if (displayControllerDelegate.isInitialized()) displayController.cancel()
        if (mediaMetricsControllerDelegate.isInitialized()) mediaMetricsController.close()
        releaseCurrentVideoSurface()
        if (sessionControllerDelegate.isInitialized()) sessionController.close()
        if (hostLoggerDelegate.isInitialized()) hostLogger.close()
        teardownExecutor.shutdown()
    }

    private fun buildContentView(settingsNavigationDestination: String? = null): View {
        val shell = uiMountController.mount(
            providerId = uiMode,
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
        sessionController.rotationLayout?.let { layout ->
            displayController.applyGeometry(
                layout,
                displayController.activeSize ?: sessionController.displaySize,
            )
        }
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
        applyFullscreenMode()
        refreshDisplaySizeAfterLayout()
    }

    private fun releaseCurrentVideoSurface() {
        hostUi?.setVideoSurfaceListener(null)
        presentationMountController.clearSurface()
    }

    private fun buildSettingsUiState(): HostSettingsUiState {
        val support = settingsSupportController.uiState()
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
        return HostSettingsUiState(
            productIdentity = activity.hostStore.productIdentity,
            draft = productSettings,
            protocolSettings = protocolSettings,
            protocolSettingsContributions =
                activity.hostStore.protocolRegistrations.settingsContributions,
            availableHotspotModes =
                activity.hostStore.protocolRegistrations.availableNetworkModes(),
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
            manualHotspotError = manualHotspotError(),
            daytimeRunningLight = support.daytimeRunningLight,
            headUnitDiagnostics = support.headUnitDiagnostics,
            projectionControllerMaintenance = support.projectionControllerMaintenance,
            appVersionName = runCatching {
                packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
            }.getOrDefault(""),
            canExitApplication = true,
            connection = buildConnectionUiState(),
        )
    }

    private fun buildConnectionUiState(): HostConnectionUiState =
        HostConnectionRuntimeSnapshot(
            method = sessionController.activeMethod ?: effectiveCarPlayMethod(),
            applicationPhase = projectionApplication.phase,
            hasSession = sessionController.hasConnection,
            screenStreamActive = sessionController.screenStreamActive,
            stopInProgress = sessionController.stopping,
            requiresAttention = connectionPresenter.state.requiresAttention,
            status = connectionPresenter.state.stage.ifBlank {
                getString(R.string.carplay_status_waiting_usb_iphone)
            },
            retryAvailable = connectionPresenter.state.retryAvailable,
            problem = connectionPresenter.state.problem,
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
        when (command) {
            is HostSettingsCommand.SetProtocolEnabled -> {
                applyPreparedSettings(
                    activity.hostStore.settingsCommandController.prepare(
                        command = command,
                        state = buildConnectionUiState(),
                        settings = productSettings,
                        editing = menuOpen,
                    ),
                )
            }
            is HostSettingsCommand.SetConnectionKindEnabled -> {
                applyPreparedSettings(
                    activity.hostStore.settingsCommandController.prepare(
                        command = command,
                        state = buildConnectionUiState(),
                        settings = productSettings,
                        editing = menuOpen,
                    ),
                )
            }
            is HostSettingsCommand.ChangeHost -> {
                applyHostSettingsDraft(command.value)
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
                            editing = menuOpen,
                        ),
                    )
                ) {
                    renderSettingsUi()
                }
            }
            is HostSettingsCommand.ChangeProtocolSettings -> {
                settingsController.setDraft(
                    protocol = protocolSettings.applying(command.change),
                )
                if (command.protocolId == protocolId) {
                    applyCarPlaySettingsDraft(protocolSettings.require(CarPlaySettings.KEY))
                }
            }
            HostSettingsCommand.Persist -> persistSettingsDraft()
            HostSettingsCommand.Save -> saveSettingsAndReconnect()
            HostSettingsCommand.Cancel -> cancelSettingsEdits()
        }
    }

    private fun applyPreparedSettings(result: PrepareHostSettingsResult): Boolean =
        when (result) {
            is PrepareHostSettingsResult.Ready -> {
                settingsController.setDraft(product = result.settings)
                true
            }
            is PrepareHostSettingsResult.Rejected -> {
                hostLogger.append("Settings command rejected: ${result.reason}")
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
                if (menuOpen) {
                    renderSettingsUi()
                } else {
                    settingsController.commitProduct(productSettings.normalized())
                    renderHostUi()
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
                    renderHostUi()
                    renderSettingsUi()
                }
            }
            is HostConnectionCommand.RefreshCandidates ->
                connectionDiscoveryPresenter.refreshCandidates(command.methodKey)
        }
    }

    private fun onProtocolCommand(command: HostProtocolCommand) {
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
        stopTransactionController.disconnect()
    }

    private fun applyHostSettingsDraft(value: HostSettings) {
        val barsChanged =
            hideTopBar != value.hideTopBar || hideBottomBar != value.hideBottomBar
        val debugChanged = debugLogsEnabled != value.debugLogsEnabled
        val metricsChanged = mediaMetricsEnabled != value.mediaMetricsEnabled
        settingsController.editProduct { it.copy(host = value) }
        if (debugChanged && !debugLogsEnabled) hostLogger.clearScreen()
        if (barsChanged) {
            applyFullscreenMode()
            refreshDisplaySizeAfterLayout()
        }
        if (metricsChanged) mediaMetricsController.update()
        renderHostUi()
    }

    private fun applyCarPlaySettingsDraft(value: CarPlaySettings) {
        val locationChanged = locationReportingEnabled != value.locationReportingEnabled
        settingsController.editProtocol {
            it.with(CarPlaySettings.KEY, value.normalized())
        }
        if (
            locationChanged &&
            value.locationReportingEnabled &&
            !startupPrerequisites.state.preciseLocationAvailable
        ) {
            requestLocationPermission()
        }
        renderSettingsUi()
    }

    private fun renderSettingsUi() {
        if (menuOpen) hostUi?.renderSettings(buildSettingsUiState())
    }

    private fun confirmRestoreOriginalProjectionController() {
        controllerRestoreConfirmation.show()
    }

    private fun restoreSettingsBaseline() {
        settingsController.cancelDraft()
        settingsAssets.discard()
        startupPrerequisites.refresh()
        hotspotPresenter.reset(wirelessEnabled())
        updateDebugOverlays()
        applyFullscreenMode()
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
        val error = manualHotspotError()
        if (error != null) renderSettingsUi()
        return error == null
    }

    private fun manualHotspotError(): String? {
        return manualHotspotErrorPresenter.present(
            product = productSettings,
            catalog = activity.hostStore.protocolCatalog,
        )
    }

    private fun updateHotspotStatus(status: CarPlayStatus) {
        if (hotspotPresenter.accept(status, wirelessEnabled())) renderSettingsUi()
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
        val size = settingsAssets.saveEditorArea(area) ?: return
        persistSettingsAssetsDraft()
        hostLogger.append(
            "Safe area draft updated for ${size.widthPixels}x${size.heightPixels}: " +
                "${area.widthPixels}x${area.heightPixels} at (${area.left}, ${area.top})",
        )
        closeSafeAreaEditor()
    }

    private fun changeSafeAreaEditor(area: DisplayArea) {
        val size = settingsAssets.changeEditorArea(area) ?: return
        persistSettingsAssetsDraft()
        renderSettingsUi()
        hostLogger.append(
            "Safe area draft updated for ${size.widthPixels}x${size.heightPixels}: " +
                "${area.widthPixels}x${area.heightPixels} at (${area.left}, ${area.top})",
        )
    }

    private fun resetSafeAreaForCurrentSize() {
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
        val launchRequest = createCarPlayLaunchRequest(size) ?: return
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
                    productSettings = productSettings,
                    settings = carPlaySettings,
                    connectionMethod = connectionMethod,
                    selectedCandidateId =
                        connectionDiscoveryPresenter.state.selectedCandidateId(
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
        requireNotNull(
            activity.hostStore.protocolCatalog.method(
                effectiveCarPlayMethod(),
            ),
        ).kind

    private fun wirelessEnabled(): Boolean =
        effectiveCarPlayMethodKind() == ConnectionMethodKind.WIRELESS

    private fun syncAirPlayDarkMode() {
        sessionController.setNightMode(hostAppearance.resolveDark(darkMode))
    }

    private fun attachCarPlaySession(attachment: CarPlaySessionAttachment) {
        connectionStart.markStartConsumed()
        displayController.attach(attachment.displaySize, attachment.rotationLayout)
        val rotation = attachment.rotationLayout
        window.attributes = window.attributes.apply {
            rotationAnimation = when {
                rotation == null -> WindowManager.LayoutParams.ROTATION_ANIMATION_ROTATE
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ->
                    WindowManager.LayoutParams.ROTATION_ANIMATION_SEAMLESS
                else -> WindowManager.LayoutParams.ROTATION_ANIMATION_JUMPCUT
            }
        }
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
        } else if (change.rotationApplied) {
            hostLogger.append(
                "Display rotated without reconnect: " +
                    "${previous.widthPixels}x${previous.heightPixels} -> " +
                    "${acceptedSize.widthPixels}x${acceptedSize.heightPixels}",
            )
        } else if (change.shouldReconcile) {
            reconcileCarPlay(
                "Display changed ${previous.widthPixels}x${previous.heightPixels} -> " +
                    "${acceptedSize.widthPixels}x${acceptedSize.heightPixels}",
            )
        }
    }

    private fun maybeStartCarPlay() {
        if (connectionPresenter.state.retryAvailable || connectionStart.pausedByUser) return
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
            !startupPrerequisites.state.readyFor(
                wireless = wirelessEnabled(),
                locationReportingEnabled = locationReportingEnabled,
            ) ||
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
            !startupPrerequisites.state.readyFor(
                wireless = wirelessEnabled(),
                locationReportingEnabled = locationReportingEnabled,
            ) ||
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
        connectionStart.retry(effectiveCarPlayMethodKind())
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
        applyFullscreenMode()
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
            connectionDiscoveryPresenter.refreshCandidates(method)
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
        applyFullscreenMode()
        syncAirPlayDarkMode()
        if (
            destinationChanged &&
            switchProtocolIfNeeded(
                projection = settings.projection,
                trigger = ProjectionLaunchTrigger.USER_START,
            )
        ) return
        if (impact.remountHostUi) remountHostUi()
        if (impact.restartProjection) {
            reconcileCarPlay("Settings changed; applying")
        } else {
            maybeStartCarPlay()
        }
    }

    private fun persistSettingsDraft() {
        if (!menuOpen || manualHotspotError() != null) return
        settingsController.persistDraft(productSettings.normalized(), protocolSettings)
    }

    private fun persistSettingsAssetsDraft() {
        if (
            menuOpen &&
            mountedSettingsPersistImmediately
        ) {
            settingsAssets.persistDraft()
        }
    }

    private fun finalizeSettingsForActiveReturn() {
        if (!mountedSettingsPersistImmediately) {
            settingsController.cancelDraft()
            settingsAssets.discard()
            return
        }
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
        applyFullscreenMode()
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
            val decision = activity.hostStore.connectionCommandController.resolveDestination(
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
        restoreSettingsBaseline()
        finishSettingsMenu("Settings changes discarded")
        remountHostUi()
        maybeStartCarPlay()
    }

    private fun finishSettingsMenu(prefix: String) {
        stopMicrophoneGainTest()
        updateDebugOverlays()
        hostLogger.append(prefix)
    }

    private fun exitApplication() {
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
        hostUi?.render(
            HostUiState(
                settingsOpen = menuOpen,
                safeAreaEditorOpen = settingsAssets.editorActive,
                debugLogsEnabled = debugLogsEnabled,
                projection = connectionStart.projectionForDisplay(projectionSettings),
                connection = buildConnectionUiState(),
            ),
        )
    }

    private fun updateDebugOverlays() {
        renderHostUi()
        mediaMetricsController.update()
    }

    private fun applyFullscreenMode() {
        val visibility = resolveHostSystemBarsVisibility(
            settingsKeepSystemBarsVisible =
                activity.hostStore.hostUiCatalog
                    .require(uiMode)
                    .settingsKeepSystemBarsVisible,
            settingsOpen = menuOpen,
            configuredHideTopBar = hideTopBar,
            configuredHideBottomBar = hideBottomBar,
        )
        HostSystemBars.apply(
            window = window,
            hideTopBar = visibility.hideTopBar,
            hideBottomBar = visibility.hideBottomBar,
            darkBackground = hostAppearance.resolveDark(darkMode),
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val TAG = "geekplay-carplay"
        const val CONTROLLER_CLOSE_TIMEOUT_MILLIS = 4_000L
        const val PROTOCOL_TRACE_PREFIX = "TRACE "
        const val THREE_FINGER_COUNT = 3
        const val THREE_FINGER_SWIPE_DISTANCE_DP = 72
    }

}
