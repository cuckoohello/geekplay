package com.geekplay.protocol.carplay

import android.content.Context
import android.view.Surface
import com.geekplay.airplay.AirPlayContact
import com.geekplay.airplay.AirPlayDisplaySettings
import com.geekplay.airplay.AirPlaySession
import com.geekplay.airplay.AirPlaySessionListener
import com.geekplay.airplay.CarPlayMediaEngine
import com.geekplay.configuration.ProductIdentity
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.location.AndroidCarPlayLocationProvider
import com.geekplay.media.AndroidMediaSink
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.media.MicrophoneUplinkFactory
import com.geekplay.media.VideoDecoderFailure
import com.geekplay.media.VideoCodec
import com.geekplay.network.AndroidWirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothAdapter
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.orchestration.CarPlayController
import com.geekplay.network.CarPlayBonjourHandoff
import com.geekplay.platform.android.network.RetainedHeadUnitNetworkOwner
import com.geekplay.orchestration.CarPlayRuntimeConfig
import com.geekplay.orchestration.CarPlayStatus
import com.geekplay.platform.android.network.AndroidHeadUnitNetworkAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkAdapterFactory
import com.geekplay.platform.android.audio.NavigationAudioAdapter
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import com.geekplay.platform.android.audio.StandardAndroidNavigationAudioAdapter
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputSink
import com.geekplay.vehicle.input.VehicleButtonPhase
import com.geekplay.vehicle.input.VehicleNavigationButton
import com.geekplay.vehicle.navigation.NavigationGuidanceSink
import com.geekplay.vehicle.VehicleProfile
import com.geekplay.vehicle.VehicleType
import com.geekplay.vehicle.status.VehicleStatusSource
import com.geekplay.vehicle.status.VehicleStatusSourceFactory
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

interface CarPlaySessionObserver {
    fun onSessionActive() {}
    fun onSessionEnded() {}
    fun onHostUiRequested() {}
    fun onTransportError(failure: CarPlayFailure) {}
    fun onDebugLog(message: String) {}
    fun onStatus(status: CarPlayStatus) {}
    fun onScreenStreamChanged(type: Int, active: Boolean) {}
    fun onStartupVideoChanged() {}
}

enum class CarPlayStartupVideo { STARTING, RETRYING_H264, READY, VERIFIED_H264, FAILED }

interface CarPlayPresentation : Closeable {
    fun replaceSurface(surface: Surface?)
    fun detachSurface(surface: Surface)
    fun sendTouch(contacts: List<AirPlayContact>): Boolean
    fun setNightMode(night: Boolean)
    fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?)
}

data class CarPlayCloseResult(
    val completed: Boolean,
    val exceededWarningTimeout: Boolean,
)

interface CarPlaySession : VehicleInputSink {
    val connectionMethod: ConnectionMethodKey
    val displaySize: DisplaySize
    val hasActiveAirPlayAttachment: Boolean
    val startupVideo: CarPlayStartupVideo get() = CarPlayStartupVideo.READY
    fun mediaEvidence(): com.geekplay.media.ProjectionMediaEvidence? = null
    fun networkEvidence(): com.geekplay.platform.android.network.ProjectionNetworkEvidence? = null
    fun currentLaunchRequest(): CarPlayLaunchRequest? = null
    fun showVideoTrialHome(trial: CarPlayVideoTrial): Boolean = false

    fun start()
    fun observeWiredDeviceDisconnect(observer: () -> Unit) = Unit
    fun attachPresentation(observer: CarPlaySessionObserver): CarPlayPresentation
    fun reconcile(request: CarPlayLaunchRequest)
    fun reconcileDisplay(display: CarPlayDisplayFacts): Boolean
    fun updateNavigationAudioPolicy(policy: NavigationAudioPolicy): Boolean = false
    fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean = false
    fun closeAndAwait(warningTimeoutMillis: Long): CarPlayCloseResult
}

/** One explicitly requested runtime configuration, not a persisted preference. */
class CarPlayVideoTrial {
    val video = com.geekplay.media.VideoSmoothnessProbe()
    @Volatile var connectionFailed = false
        internal set
}

data class CarPlayLaunchRequest(
    val productIdentity: ProductIdentity,
    val settings: CarPlaySettings,
    val network: HeadUnitNetworkRequest = HeadUnitNetworkRequest(HeadUnitNetworkMode.WIFI_DIRECT),
    val connectionMethod: ConnectionMethodKey = CarPlayConnectionMethods.WIRELESS,
    val capabilities: CarPlayPlatformCapabilities,
    val display: CarPlayDisplayFacts,
    val navigationAudioPolicy: NavigationAudioPolicy = NavigationAudioPolicy.MIX,
    val microphoneGainPercent: Int = com.geekplay.configuration.ProjectionAudioSettings.DEFAULT_MICROPHONE_GAIN_PERCENT,
    val audioOutputs: com.geekplay.vehicle.audio.AudioOutputSettings = com.geekplay.vehicle.audio.AudioOutputSettings(),
    val mainMediaAudioBufferDurationMs: Int =
        com.geekplay.media.MainMediaAudioBuffer.DEFAULT_DURATION_MS,
    val targetVideoFrameRate: Int = AirPlayDisplaySettings.DEFAULT_FPS,
    val locationReportingEnabled: Boolean = false,
    val diagnosticLoggingEnabled: Boolean = false,
    val preferredWirelessDeviceAddress: String? = null,
    val hudEnabled: Boolean = true,
    val videoTrial: CarPlayVideoTrial? = null,
) {
    init {
        require(connectionMethod.protocol == CARPLAY_PROTOCOL_ID) {
            "CarPlay request cannot use ${connectionMethod.protocol.value}"
        }
    }
}

object CarPlaySessionFactory {
    fun hasKnownWirelessController(context: Context): Boolean =
        CarPlayPersistentState(context.applicationContext).hasPairings()

    fun create(
        context: Context,
        request: CarPlayLaunchRequest,
        wirelessBluetoothAdapterFactory: WirelessBluetoothAdapterFactory =
            AndroidWirelessBluetoothAdapterFactory,
        headUnitNetworkAdapterFactory: HeadUnitNetworkAdapterFactory =
            AndroidHeadUnitNetworkAdapterFactory,
        navigationAudioAdapter: NavigationAudioAdapter =
            StandardAndroidNavigationAudioAdapter,
        navigationGuidanceSink: NavigationGuidanceSink? = null,
        vehicleProfile: VehicleProfile? = null,
        vehicleStatusSourceFactory: VehicleStatusSourceFactory? = null,
        networkOwner: RetainedHeadUnitNetworkOwner? = null,
        locationSource: com.geekplay.vehicle.location.VehicleLocationSource? = null,
        locationReportingObserver: (() -> com.geekplay.vehicle.location.LocationReportingObserver)? = null,
        onWirelessSessionEstablished: (String, String?) -> Unit = { _, _ -> },
    ): CarPlaySession {
        val appContext = context.applicationContext
        require((vehicleProfile == null) == (vehicleStatusSourceFactory == null)) {
            "Vehicle-status profile and source factory must be supplied together"
        }
        // Only the electric-vehicle extension is implemented; never label another type as EV.
        val electricVehicle = vehicleProfile?.takeIf { it.type == VehicleType.ELECTRIC }
        requireBundledMfiAssets(appContext)
        val persistentState = CarPlayPersistentState(appContext)
        val sharedNetworkOwner = networkOwner ?: RetainedHeadUnitNetworkOwner(
            headUnitNetworkAdapterFactory.create(appContext),
        )
        val bonjourHandoff = CarPlayBonjourHandoff()
        return DefaultCarPlaySession(
            initialRequest = request,
            navigationAudioAdapter = navigationAudioAdapter,
            onWirelessSessionEstablished = onWirelessSessionEstablished,
            releaseDisplayHandoff = {
                bonjourHandoff.awaitClosed()
                sharedNetworkOwner.releaseDisplayHandoff()
            },
            createRuntime = { nextRequest ->
                createRuntime(
                    context = appContext,
                    plan = CarPlayPlanCompiler.compile(
                        productIdentity = nextRequest.productIdentity,
                        settings = nextRequest.settings,
                        network = nextRequest.network,
                        connectionMethod = nextRequest.connectionMethod,
                        capabilities = nextRequest.capabilities,
                        display = nextRequest.display,
                        mainMediaAudioBufferDurationMs =
                            nextRequest.mainMediaAudioBufferDurationMs,
                        audioOutputs = nextRequest.audioOutputs,
                        targetVideoFrameRate = nextRequest.targetVideoFrameRate,
                        microphoneGainPercent = nextRequest.microphoneGainPercent,
                        locationReportingEnabled = nextRequest.locationReportingEnabled,
                        vehicleProfile = electricVehicle,
                        diagnosticLoggingEnabled = nextRequest.diagnosticLoggingEnabled,
                        preferredWirelessDeviceAddress =
                            nextRequest.preferredWirelessDeviceAddress,
                    ),
                    navigationAudioOutputPlan =
                        if (nextRequest.settings.carBluetoothAudioEnabled) {
                            StandardAndroidNavigationAudioAdapter.prepareOutput(NavigationAudioPolicy.MIX)
                        } else {
                            navigationAudioAdapter.prepareOutput(nextRequest.navigationAudioPolicy)
                        },
                    navigationGuidanceSink = navigationGuidanceSink.takeIf { nextRequest.hudEnabled },
                    persistentState = persistentState,
                    wirelessBluetoothAdapterFactory = wirelessBluetoothAdapterFactory,
                    headUnitNetworkAdapterFactory = headUnitNetworkAdapterFactory,
                    vehicleStatusSourceFactory = vehicleStatusSourceFactory.takeIf { electricVehicle != null },
                    networkOwner = sharedNetworkOwner,
                    bonjourHandoff = bonjourHandoff,
                    locationSource = locationSource,
                    locationReportingObserver = locationReportingObserver,
                    videoTrial = nextRequest.videoTrial,
                )
            },
        )
    }

    private fun createRuntime(
        context: Context,
        plan: CarPlayEffectivePlan,
        navigationAudioOutputPlan: NavigationAudioOutputPlan,
        navigationGuidanceSink: NavigationGuidanceSink?,
        persistentState: CarPlayPersistentState,
        wirelessBluetoothAdapterFactory: WirelessBluetoothAdapterFactory,
        headUnitNetworkAdapterFactory: HeadUnitNetworkAdapterFactory,
        vehicleStatusSourceFactory: VehicleStatusSourceFactory?,
        networkOwner: RetainedHeadUnitNetworkOwner,
        bonjourHandoff: CarPlayBonjourHandoff,
        locationSource: com.geekplay.vehicle.location.VehicleLocationSource?,
        locationReportingObserver: (() -> com.geekplay.vehicle.location.LocationReportingObserver)?,
        videoTrial: CarPlayVideoTrial?,
    ): CarPlaySessionRuntime {
        val mediaPlan = plan.media
        val display = plan.airPlayConfig.main
        val sink = AndroidMediaSink(
            context = context,
            surface = null,
            videoWidth = display.widthPixels,
            videoHeight = display.heightPixels,
            videoFrameRate = display.fps,
            preferSoftwareHevcDecoder = mediaPlan.preferSoftwareHevcDecoder,
            advancedAudioChannelMapping = mediaPlan.advancedAudioChannelMapping,
            mainMediaAudioBufferDurationMs = mediaPlan.mainMediaAudioBufferDurationMs,
            navigationAudioOutputPlan = navigationAudioOutputPlan,
            audioOutputs = mediaPlan.audioOutputs,
            streamRoles = CarPlayMediaStreamRoles,
            microphoneUplinkFactory = MicrophoneUplinkFactory { config ->
                CarPlayMicrophoneUplink(
                    context = context,
                    config = config,
                    microphoneGainPercent = mediaPlan.microphoneGainPercent,
                ).takeIf(CarPlayMicrophoneUplink::start)
            },
            diagnosticLoggingEnabled = plan.runtimeConfig.diagnosticLoggingEnabled,
            videoSmoothnessProbe = videoTrial?.video,
        )
        val locationProvider =
            if (plan.runtimeConfig.locationReportingEnabled) {
                AndroidCarPlayLocationProvider(
                    context,
                    source = locationSource ?: com.geekplay.platform.android.location.AndroidVehicleLocationSource(context),
                    reportingObserver = locationReportingObserver?.invoke(),
                )
            } else {
                null
            }
        var unownedWirelessBluetoothAdapter: WirelessBluetoothAdapter? = null
        var unownedVehicleStatusSource: VehicleStatusSource? = null
        return try {
            unownedVehicleStatusSource = vehicleStatusSourceFactory?.create()
            val media = CarPlayMediaEngine(
                sink = sink,
                microphoneEnabled = mediaPlan.microphoneEnabled,
                audioCaptureDirectory =
                    if (mediaPlan.audioPacketCaptureEnabled) {
                        File(context.filesDir, AUDIO_CAPTURE_DIRECTORY)
                    } else {
                        null
                    },
                diagnosticLoggingEnabled = plan.runtimeConfig.diagnosticLoggingEnabled,
            )
            val wirelessBluetoothAdapter =
                wirelessBluetoothAdapterFactory.create(context).also {
                    unownedWirelessBluetoothAdapter = it
                }
            val controller = CarPlayController(
                context = context,
                config = plan.runtimeConfig,
                airPlayConfig = plan.airPlayConfig,
                identity = persistentState.loadIdentity(),
                pairings = persistentState.loadPairings(),
                media = media,
                loadPairRecord = persistentState::loadLockdownRecord,
                savePairRecord = persistentState::saveLockdownRecord,
                clearPairRecord = persistentState::clearLockdownRecord,
                locationProvider = locationProvider,
                vehicleStatusSource = unownedVehicleStatusSource,
                navigationGuidanceSink = navigationGuidanceSink,
                wirelessBluetoothAdapter = wirelessBluetoothAdapter,
                headUnitNetworkAdapter = headUnitNetworkAdapterFactory.create(context),
                networkOwner = networkOwner,
                bonjourHandoff = bonjourHandoff,
                prefersWirelessIpv4 = { persistentState.prefersWirelessIpv4(plan.runtimeConfig.networkRequest) },
                rememberWirelessIpv4 = { persistentState.rememberWirelessIpv4(plan.runtimeConfig.networkRequest) },
            )
            unownedVehicleStatusSource = null
            unownedWirelessBluetoothAdapter = null
            AndroidCarPlaySessionRuntime(controller, sink)
        } catch (error: Throwable) {
            runCatching { unownedWirelessBluetoothAdapter?.close() }
            runCatching { unownedVehicleStatusSource?.close() }
            locationProvider?.close()
            sink.close()
            throw error
        }
    }

    private fun requireBundledMfiAssets(context: Context) {
        listOf(
            CarPlayRuntimeConfig.DEFAULT_MFI_CERTIFICATE_ASSET_PATH,
            CarPlayRuntimeConfig.DEFAULT_MFI_PRIVATE_KEY_ASSET_PATH,
        ).forEach { path ->
            try {
                context.assets.open(path).use { input ->
                    check(input.read() >= 0) { "Bundled offline MFi asset is empty: $path" }
                }
            } catch (error: Exception) {
                throw IllegalStateException(
                    "Bundled MFi build invariant was violated for $path",
                    error,
                )
            }
        }
    }

    private const val AUDIO_CAPTURE_DIRECTORY = "audio-captures"
}

internal interface CarPlaySessionRuntime : VehicleInputSink {
    fun mediaEvidence(): com.geekplay.media.ProjectionMediaEvidence? = null
    fun networkEvidence(): com.geekplay.platform.android.network.ProjectionNetworkEvidence? = null
    val hasActiveAirPlayAttachment: Boolean

    fun start()
    fun attachUi(
        listener: AirPlaySessionListener,
        reportStatus: (CarPlayStatus) -> Unit,
    ): Closeable
    fun attachScreenStreamListener(listener: (Int, Boolean) -> Unit): Closeable
    fun attachVideoDecoderFailureListener(
        listener: (VideoDecoderFailure) -> Unit,
    ): Closeable = Closeable {}
    fun attachFirstVideoFrameListener(listener: (VideoCodec) -> Unit): Closeable = Closeable {}
    fun setSurface(type: Int, surface: Surface)
    fun clearSurface(type: Int, surface: Surface)
    fun sendTouch(contacts: List<AirPlayContact>): Boolean
    fun setNightMode(night: Boolean): Boolean
    fun showViewArea(index: Int): Boolean
    fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?)
    fun updateNavigationAudioOutputPlan(plan: NavigationAudioOutputPlan): Boolean = false
    fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean = false
    fun closeController()
    fun closeControllerForDisplayChange()
    fun reconfigureWiredDisplay(display: com.geekplay.airplay.AirPlayDisplayConfig): Boolean
    fun awaitControllerClosed(timeoutMillis: Long): Boolean
    fun closeMedia()
}

internal interface CarPlayRecoveryScheduler : Closeable {
    fun schedule(delayMillis: Long, task: () -> Unit): Closeable
}

private class ExecutorCarPlayRecoveryScheduler : CarPlayRecoveryScheduler {
    private val executor = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "geekplay-carplay-recovery").apply { isDaemon = true }
    }

    override fun schedule(delayMillis: Long, task: () -> Unit): Closeable {
        val future = executor.schedule(task, delayMillis, TimeUnit.MILLISECONDS)
        return Closeable { future.cancel(false) }
    }

    override fun close() {
        executor.shutdownNow()
    }
}

internal class DefaultCarPlaySession(
    initialRequest: CarPlayLaunchRequest,
    private val createRuntime: (CarPlayLaunchRequest) -> CarPlaySessionRuntime,
    private val recoveryScheduler: CarPlayRecoveryScheduler =
        ExecutorCarPlayRecoveryScheduler(),
    private val navigationAudioAdapter: NavigationAudioAdapter = StandardAndroidNavigationAudioAdapter,
    private val onWirelessSessionEstablished: (String, String?) -> Unit = { _, _ -> },
    private val releaseDisplayHandoff: () -> Unit = {},
) : CarPlaySession {
    private val stateLock = Any()
    private val operationLock = Any()
    private var started = false
    private var closed = false
    private var desiredRequest = initialRequest
    private var desiredRevision = 0L
    private var nextRuntimeId = 0L
    private var currentRuntime: RuntimeAttachment? = null
    private var retainedRuntime: RuntimeAttachment? = null
    private var pendingRecovery: PendingRecovery? = null
    private var pendingDisplayChange = false
    private var videoStartup = CarPlayStartupVideo.STARTING
    private var firstFrameDeadline: Closeable? = null
    private var firstFrameDeadlineGeneration = 0L
    private var activePresentation: DefaultCarPlayPresentation? = null
    private var lastStatus: CarPlayStatus? = null
    private var airPlaySessionActive = false
    private var wirelessSessionRemembered = false
    private var phoneName: String? = null
    private val activeScreenStreams = linkedSetOf<Int>()

    override val connectionMethod: ConnectionMethodKey
        get() = synchronized(stateLock) { desiredRequest.connectionMethod }

    override val displaySize: DisplaySize
        get() = synchronized(stateLock) { desiredRequest.display.displaySize }

    override val startupVideo: CarPlayStartupVideo
        get() = synchronized(stateLock) { videoStartup }

    override val hasActiveAirPlayAttachment: Boolean
        get() = synchronized(stateLock) {
            !closed && currentRuntime?.runtime?.hasActiveAirPlayAttachment == true
        }

    override fun start() {
        synchronized(operationLock) {
            synchronized(stateLock) {
                check(!closed) { "CarPlay Session is closed" }
                if (started) return
                started = true
            }
            val desired = synchronized(stateLock) {
                DesiredRuntime(desiredRequest, desiredRevision)
            }
            val attachment = createAttachedRuntime(desired)
            synchronized(stateLock) {
                check(!closed) { "CarPlay Session closed during startup" }
                currentRuntime = attachment
            }
            replayPresentationState(attachment)
            try {
                attachment.runtime.start()
            } catch (error: Throwable) {
                synchronized(stateLock) {
                    if (currentRuntime === attachment) currentRuntime = null
                }
                attachment.closeAndAwait(Long.MAX_VALUE, waitPastWarning = false)
                throw error
            }
        }
    }

    override fun attachPresentation(observer: CarPlaySessionObserver): CarPlayPresentation {
        val presentation = DefaultCarPlayPresentation(this, observer)
        val previous = synchronized(stateLock) {
            check(!closed) { "CarPlay Session is closed" }
            pauseFirstFrameWhileDetachedLocked()
            activePresentation.also { activePresentation = presentation }
        }
        previous?.retire(replaced = true)
        replayObservedState(presentation)
        return presentation
    }

    override fun mediaEvidence() = synchronized(stateLock) { currentRuntime?.runtime }?.mediaEvidence()
    override fun networkEvidence() = synchronized(stateLock) { currentRuntime?.runtime }?.networkEvidence()

    override fun currentLaunchRequest() = synchronized(stateLock) {
        desiredRequest.takeIf { !closed && currentRuntime?.requestRevision == desiredRevision }
    }

    override fun showVideoTrialHome(trial: CarPlayVideoTrial): Boolean = synchronized(stateLock) {
        val runtime = currentRuntime?.takeIf {
            !closed && airPlaySessionActive && it.requestRevision == desiredRevision && desiredRequest.videoTrial === trial
        }?.runtime ?: return@synchronized false
        val home = VehicleNavigationButton.HOME
        val sent = runtime.submit(VehicleInput.NavigationButton(home, VehicleButtonPhase.PRESSED))
        runtime.submit(VehicleInput.NavigationButton(home, VehicleButtonPhase.RELEASED)) && sent
    }

    override fun updateNavigationAudioPolicy(policy: NavigationAudioPolicy): Boolean = synchronized(stateLock) {
        if (closed || pendingRecovery != null || !airPlaySessionActive) return@synchronized false
        val runtime = currentRuntime?.runtime ?: return@synchronized false
        if (desiredRequest.settings.carBluetoothAudioEnabled) {
            desiredRequest = desiredRequest.copy(navigationAudioPolicy = policy)
            return@synchronized true
        }
        val plan = navigationAudioAdapter.apply(policy)
        if (!runtime.updateNavigationAudioOutputPlan(plan)) return@synchronized false
        desiredRequest = desiredRequest.copy(navigationAudioPolicy = policy)
        true
    }

    override fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean = synchronized(stateLock) {
        if (closed || pendingRecovery != null || !airPlaySessionActive) return@synchronized false
        require(desiredRequest.audioOutputs.hasSameChannels(settings)) { "Audio routes require a new session" }
        if (!desiredRequest.settings.carBluetoothAudioEnabled && currentRuntime?.runtime?.updateAudioOutputs(settings) != true) return@synchronized false
        desiredRequest = desiredRequest.copy(audioOutputs = settings)
        true
    }

    override fun reconcile(request: CarPlayLaunchRequest) {
        val superseded: PendingRecovery?
        val recovery: PendingRecovery?
        synchronized(stateLock) {
            check(!closed) { "CarPlay Session is closed" }
            require(request.connectionMethod == desiredRequest.connectionMethod) {
                "CarPlay connection method changes require a new session"
            }
            if (videoStartup == CarPlayStartupVideo.FAILED) videoStartup = CarPlayStartupVideo.STARTING
            desiredRequest = request
            cancelFirstFrameDeadlineLocked()
            desiredRevision += 1
            pendingDisplayChange = false
            lastStatus = null
            if (!started) return
            superseded = pendingRecovery
            recovery = PendingRecovery(
                runtimeId = currentRuntime?.id,
                targetRevision = desiredRevision,
            )
            pendingRecovery = recovery
        }
        superseded?.cancellation?.close()
        schedule(recovery ?: return, delayMillis = 0)
    }

    override fun reconcileDisplay(display: CarPlayDisplayFacts): Boolean {
        val change = synchronized(stateLock) {
            if (closed || wiredDeviceDisconnected || videoStartup == CarPlayStartupVideo.RETRYING_H264) return false
            val runtime = currentRuntime
            if (runtime?.displaySize == display.displaySize && activeScreenStreams.isNotEmpty() &&
                pendingRecovery?.displayOnly != false
            ) {
                desiredRequest = desiredRequest.copy(display = display)
                runtime.requestRevision = ++desiredRevision
                pendingDisplayChange = false
                pendingRecovery?.cancellation?.close()
                pendingRecovery = null
                return false
            }
            if (display.displaySize == desiredRequest.display.displaySize) return true
            desiredRequest = desiredRequest.copy(display = display)
            desiredRevision += 1
            pendingDisplayChange = true
            prepareDisplayChangeLocked()
        }
        change?.let { schedule(it, delayMillis = 0) }
        return true
    }

    private fun prepareDisplayChangeLocked(): PendingRecovery? {
        if (!started || !pendingDisplayChange || pendingRecovery != null) return null
        val runtime = currentRuntime
        if (runtime != null) {
            if (runtime.displaySize == desiredRequest.display.displaySize) {
                runtime.requestRevision = desiredRevision
                pendingDisplayChange = false
                return null
            }
            // Let the requested network or USB link finish the original connection first.
            if (activeScreenStreams.isEmpty()) return null
        }
        return PendingRecovery(runtime?.id, desiredRevision, displayOnly = true).also { pendingRecovery = it }
    }

    override fun accepts(input: VehicleInput): Boolean = synchronized(stateLock) {
        !closed && (!desiredRequest.settings.carBluetoothAudioEnabled || when (input) {
            VehicleInput.MediaPrevious, VehicleInput.MediaNext, VehicleInput.MediaPlayPause -> false
            else -> true
        })
    }

    override fun submit(input: VehicleInput): Boolean {
        val runtime = synchronized(stateLock) {
            if (!accepts(input)) null else currentRuntime?.runtime
        }
        return runtime?.submit(input) ?: false
    }

    override fun closeAndAwait(warningTimeoutMillis: Long): CarPlayCloseResult {
        require(warningTimeoutMillis >= 0) { "warningTimeoutMillis must not be negative" }
        var presentation: DefaultCarPlayPresentation? = null
        var pending: PendingRecovery? = null
        var firstClose = false
        synchronized(stateLock) {
            if (!closed) {
                closed = true
                firstClose = true
                presentation = activePresentation
                activePresentation = null
                pending = pendingRecovery
                pendingRecovery = null
                cancelFirstFrameDeadlineLocked()
            }
        }
        pending?.cancellation?.close()
        presentation?.retire(replaced = false)

        val result = synchronized(operationLock) {
            val runtimes = synchronized(stateLock) {
                listOfNotNull(currentRuntime, retainedRuntime)
                    .distinctBy(RuntimeAttachment::id)
                    .also {
                        currentRuntime = null
                        retainedRuntime = null
                    }
            }
            var completed = true
            var exceededWarning = false
            runtimes.forEach { runtime ->
                val closeResult = runtime.closeAndAwait(
                    warningTimeoutMillis = warningTimeoutMillis,
                    waitPastWarning = true,
                )
                completed = completed && closeResult.completed
                exceededWarning = exceededWarning || closeResult.exceededWarningTimeout
                if (!closeResult.completed) {
                    synchronized(stateLock) { retainedRuntime = runtime }
                }
            }
            if (completed) releaseDisplayHandoff()
            CarPlayCloseResult(
                completed = completed,
                exceededWarningTimeout = exceededWarning,
            )
        }
        if (firstClose) recoveryScheduler.close()
        return result
    }

    private fun createAttachedRuntime(desired: DesiredRuntime): RuntimeAttachment {
        val id = synchronized(stateLock) { ++nextRuntimeId }
        val runtime = createRuntime(desired.request)
        var uiAttachment: Closeable? = null
        var streamAttachment: Closeable? = null
        var decoderFailureAttachment: Closeable? = null
        var firstFrameAttachment: Closeable? = null
        try {
            val listener = object : AirPlaySessionListener {
                override fun onDeviceInfo(session: AirPlaySession, info: com.geekplay.airplay.AirPlayDeviceInfo) {
                    synchronized(stateLock) {
                        if (isCurrentLocked(id)) phoneName = info.name
                    }
                }

                override fun onSessionActive(session: AirPlaySession) {
                    handleSessionActive(id)
                }

                override fun onSessionEnded(session: AirPlaySession) {
                    handleSessionEnded(id)
                }

                override fun onHostUiRequested(session: AirPlaySession) {
                    currentObserver(id)?.onHostUiRequested()
                }

                override fun onTransportError(message: String) {
                    handleTransportError(
                        id,
                        CarPlayFailure(
                            stage = CarPlayFailureStage.AIRPLAY_TRANSPORT,
                            kind = CarPlayFailureKind.IO,
                            detail = message.ifBlank { "AirPlay transport failed" },
                        ),
                    )
                }

                override fun onDebugLog(message: String) {
                    currentObserver(id)?.onDebugLog(message)
                }
            }
            uiAttachment = runtime.attachUi(
                listener = listener,
                reportStatus = { status -> handleStatus(id, status) },
            )
            streamAttachment = runtime.attachScreenStreamListener { type, active ->
                handleScreenStream(id, type, active)
            }
            decoderFailureAttachment = runtime.attachVideoDecoderFailureListener { failure ->
                currentObserver(id)?.onDebugLog(
                    "Video decoder failure ${failure.width}x${failure.height}: ${failure.detail}",
                )
                handleStartupDecoderFailure(id, failure)
            }
            firstFrameAttachment = runtime.attachFirstVideoFrameListener { codec -> handleFirstVideoFrame(id, codec) }
            return RuntimeAttachment(
                id = id,
                requestRevision = desired.revision,
                displaySize = desired.request.display.displaySize,
                runtime = runtime,
                uiAttachment = uiAttachment,
                screenAttachment = streamAttachment,
                decoderFailureAttachment = decoderFailureAttachment,
                firstFrameAttachment = firstFrameAttachment,
            )
        } catch (error: Throwable) {
            firstFrameAttachment?.close()
            decoderFailureAttachment?.close()
            streamAttachment?.close()
            uiAttachment?.close()
            runtime.closeController()
            if (runtime.awaitControllerClosed(Long.MAX_VALUE)) runtime.closeMedia()
            throw error
        }
    }

    private fun handleSessionActive(runtimeId: Long) {
        var rememberedDevice: Pair<String, String?>? = null
        val observer = synchronized(stateLock) {
            if (!isCurrentLocked(runtimeId)) return
            airPlaySessionActive = true
            if (!wirelessSessionRemembered && desiredRequest.connectionMethod == CarPlayConnectionMethods.WIRELESS) {
                desiredRequest.preferredWirelessDeviceAddress?.let { address ->
                    wirelessSessionRemembered = true
                    rememberedDevice = address to phoneName
                }
            }
            activePresentation?.observer
        }
        rememberedDevice?.let { (address, name) -> onWirelessSessionEstablished(address, name) }
        observer?.onSessionActive()
        currentAttachment(runtimeId)?.let(::replayNightMode)
    }

    private fun handleSessionEnded(runtimeId: Long) {
        val observer = synchronized(stateLock) {
            if (!isCurrentLocked(runtimeId)) return
            airPlaySessionActive = false
            activeScreenStreams.clear()
            if (videoStartup == CarPlayStartupVideo.STARTING) cancelFirstFrameDeadlineLocked()
            activePresentation?.observer
        }
        observer?.onSessionEnded()
        scheduleRecovery(
            runtimeId,
            CarPlayFailure(
                stage = CarPlayFailureStage.AIRPLAY_TRANSPORT,
                kind = CarPlayFailureKind.CHANNEL_CLOSED,
                detail = "AirPlay session ended",
            ),
        )
    }

    private fun handleTransportError(runtimeId: Long, failure: CarPlayFailure) {
        val observer = synchronized(stateLock) {
            if (!isCurrentLocked(runtimeId)) return
            airPlaySessionActive = false
            activeScreenStreams.clear()
            if (videoStartup == CarPlayStartupVideo.STARTING) cancelFirstFrameDeadlineLocked()
            activePresentation?.observer
        }
        observer?.onTransportError(failure)
        scheduleRecovery(runtimeId, failure)
    }

    @Volatile private var onWiredDeviceDisconnect: () -> Unit = {}
    private var wiredDeviceDisconnected = false

    override fun observeWiredDeviceDisconnect(observer: () -> Unit) {
        onWiredDeviceDisconnect = observer
    }

    private fun handleStatus(runtimeId: Long, status: CarPlayStatus) {
        if (status == CarPlayStatus.WiredDeviceDetached) {
            synchronized(stateLock) {
                if (!isCurrentLocked(runtimeId)) return
                wiredDeviceDisconnected = true
                cancelFirstFrameDeadlineLocked()
                pendingRecovery?.cancellation?.close()
                pendingRecovery = null
            }
            onWiredDeviceDisconnect()
            return
        }
        val observer = synchronized(stateLock) {
            if (!isCurrentLocked(runtimeId) || videoStartup == CarPlayStartupVideo.FAILED) return
            if (videoStartup == CarPlayStartupVideo.RETRYING_H264 && currentRuntime?.requestRevision != desiredRevision) return
            if (status is CarPlayStatus.Failed && videoStartup == CarPlayStartupVideo.RETRYING_H264) {
                videoStartup = CarPlayStartupVideo.FAILED
                cancelFirstFrameDeadlineLocked()
            }
            lastStatus = status
            if (status is CarPlayStatus.Failed) failVideoTrialLocked()
            activePresentation?.observer
        }
        observer?.onStatus(status)
        if (status is CarPlayStatus.Failed && !status.failure.requiresUserAction) {
            scheduleRecovery(runtimeId, status.failure)
        }
    }

    private fun handleScreenStream(runtimeId: Long, type: Int, active: Boolean) {
        val (observer, queuedDisplay) = synchronized(stateLock) {
            if (!isCurrentLocked(runtimeId)) return
            val streamChanged = if (active) activeScreenStreams.add(type) else activeScreenStreams.remove(type)
            val display = if (active) prepareDisplayChangeLocked() else null
            if (type == SCREEN_TYPE_MAIN && active && streamChanged && display == null && currentRuntime?.requestRevision == desiredRevision) {
                // Once the primary stream is negotiated, the remaining wait is for rendering, not transport.
                cancelFirstFrameDeadlineLocked()
                armFirstFrameIfDrawableLocked()
            }
            activePresentation?.observer to display
        }
        if (queuedDisplay == null) observer?.onScreenStreamChanged(type, active)
        else schedule(queuedDisplay, delayMillis = 0)
    }

    private fun handleFirstVideoFrame(runtimeId: Long, codec: VideoCodec) {
        val observer = synchronized(stateLock) {
            if (!isCurrentLocked(runtimeId) || currentRuntime?.requestRevision != desiredRevision) return
            videoStartup = when (videoStartup) {
                CarPlayStartupVideo.STARTING -> CarPlayStartupVideo.READY
                CarPlayStartupVideo.RETRYING_H264 -> {
                    if (codec != VideoCodec.H264) return
                    CarPlayStartupVideo.VERIFIED_H264
                }
                else -> return
            }
            cancelFirstFrameDeadlineLocked()
            activePresentation?.observer
        }
        observer?.onStartupVideoChanged()
    }

    private fun handleStartupDecoderFailure(runtimeId: Long, failure: VideoDecoderFailure) {
        if (failure.streamType != SCREEN_TYPE_MAIN) return
        val (recovery, observer) = synchronized(stateLock) {
            if (!isCurrentLocked(runtimeId) || currentRuntime?.requestRevision != desiredRevision || pendingRecovery != null ||
                desiredRequest.videoTrial != null || videoStartup !in setOf(CarPlayStartupVideo.STARTING, CarPlayStartupVideo.RETRYING_H264)
            ) return
            if (videoStartup == CarPlayStartupVideo.STARTING && failure.codec == VideoCodec.H265 && desiredRequest.settings.hevcEnabled) {
                videoStartup = CarPlayStartupVideo.RETRYING_H264
                cancelFirstFrameDeadlineLocked()
                desiredRequest = desiredRequest.copy(settings = desiredRequest.settings.copy(hevcEnabled = false))
                val next = PendingRecovery(runtimeId, ++desiredRevision).also { pendingRecovery = it }
                next to activePresentation?.observer
            } else null to null
        }
        if (recovery != null) {
            observer?.onStartupVideoChanged()
            schedule(recovery, delayMillis = 0)
        } else {
            failVideoStartup(runtimeId, CarPlayFailure(CarPlayFailureStage.VIDEO_STARTUP,
                CarPlayFailureKind.VIDEO_DECODER_FAILED, "${failure.codec} decoder failed: ${failure.detail}"))
        }
    }

    private fun armFirstFrameDeadlineLocked(runtimeId: Long, timeoutMillis: Long) {
        cancelFirstFrameDeadlineLocked()
        val generation = firstFrameDeadlineGeneration
        firstFrameDeadline = recoveryScheduler.schedule(timeoutMillis) {
            failVideoStartup(runtimeId, CarPlayFailure(CarPlayFailureStage.VIDEO_STARTUP,
                CarPlayFailureKind.VIDEO_FRAME_TIMEOUT, "CarPlay did not render a first video frame"), generation)
        }
    }

    private fun armFirstFrameIfDrawableLocked() {
        val runtime = currentRuntime ?: return
        if (runtime.requestRevision != desiredRevision || pendingRecovery != null || firstFrameDeadline != null ||
            SCREEN_TYPE_MAIN !in activeScreenStreams || activePresentation?.hasSurface() != true ||
            desiredRequest.videoTrial != null || videoStartup !in setOf(CarPlayStartupVideo.STARTING, CarPlayStartupVideo.RETRYING_H264)
        ) return
        armFirstFrameDeadlineLocked(runtime.id, FIRST_FRAME_TIMEOUT_MILLIS)
    }

    private fun pauseFirstFrameWhileDetachedLocked() {
        if (SCREEN_TYPE_MAIN in activeScreenStreams) cancelFirstFrameDeadlineLocked()
    }

    private fun cancelFirstFrameDeadlineLocked() {
        firstFrameDeadlineGeneration += 1
        firstFrameDeadline?.close()
        firstFrameDeadline = null
    }

    private fun failVideoStartup(runtimeId: Long?, failure: CarPlayFailure, deadlineGeneration: Long? = null) {
        val status = CarPlayStatus.Failed(failure)
        val observer = synchronized(stateLock) {
            if (closed || wiredDeviceDisconnected || currentRuntime?.id != runtimeId || pendingRecovery != null ||
                (deadlineGeneration != null && deadlineGeneration != firstFrameDeadlineGeneration) ||
                videoStartup !in setOf(CarPlayStartupVideo.STARTING, CarPlayStartupVideo.RETRYING_H264)
            ) return
            videoStartup = CarPlayStartupVideo.FAILED
            cancelFirstFrameDeadlineLocked()
            lastStatus = status
            activePresentation?.observer
        }
        observer?.onStatus(status)
    }

    private fun currentObserver(runtimeId: Long): CarPlaySessionObserver? =
        synchronized(stateLock) {
            if (isCurrentLocked(runtimeId)) activePresentation?.observer else null
        }

    private fun currentAttachment(runtimeId: Long): RuntimeAttachment? =
        synchronized(stateLock) {
            currentRuntime?.takeIf { !closed && it.id == runtimeId }
        }

    private fun isCurrentLocked(runtimeId: Long): Boolean =
        !closed && !wiredDeviceDisconnected && currentRuntime?.id == runtimeId

    private fun scheduleRecovery(runtimeId: Long?, failure: CarPlayFailure) {
        val delayMillis =
            if (failure.stage == CarPlayFailureStage.WIRELESS_TUNNEL) {
                IAP_TUNNEL_RECOVERY_DELAY_MILLIS
            } else {
                RECOVERY_DELAY_MILLIS
            }
        val recovery = synchronized(stateLock) {
            if (closed || wiredDeviceDisconnected || pendingRecovery != null || videoStartup == CarPlayStartupVideo.FAILED) return
            if (runtimeId != null && currentRuntime?.id != runtimeId) return
            if (runtimeId == null && currentRuntime != null) return
            if (failVideoTrialLocked()) return
            if (videoStartup == CarPlayStartupVideo.RETRYING_H264) return@synchronized null
            PendingRecovery(
                runtimeId = runtimeId,
                targetRevision = desiredRevision,
            ).also { pendingRecovery = it }
        }
        if (recovery == null) failVideoStartup(runtimeId, failure)
        else schedule(recovery, delayMillis)
    }

    private fun failVideoTrialLocked(): Boolean {
        if (currentRuntime?.requestRevision?.let { it != desiredRevision } == true) return false
        val trial = desiredRequest.videoTrial?.takeIf { it.video.active } ?: return false
        trial.connectionFailed = true
        return true
    }

    private fun schedule(recovery: PendingRecovery, delayMillis: Long) {
        val cancellation = try {
            recoveryScheduler.schedule(delayMillis) { recover(recovery) }
        } catch (_: RuntimeException) {
            synchronized(stateLock) {
                if (pendingRecovery === recovery) pendingRecovery = null
            }
            return
        }
        synchronized(stateLock) {
            if (pendingRecovery === recovery) {
                recovery.cancellation = cancellation
            } else {
                cancellation.close()
            }
        }
    }

    private fun recover(recovery: PendingRecovery) {
        synchronized(operationLock) {
            if (recovery.displayOnly && recoverWiredDisplay(recovery)) return
            val (previous, oldStreams, observer) = synchronized(stateLock) {
                if (closed || pendingRecovery !== recovery) return
                if (retainedRuntime != null) {
                    pendingRecovery = null
                    return
                }
                val active = currentRuntime
                if (recovery.runtimeId != null && active?.id != recovery.runtimeId) {
                    pendingRecovery = null
                    return
                }
                if (recovery.displayOnly && active != null && active.displaySize == desiredRequest.display.displaySize) {
                    active.requestRevision = desiredRevision
                    pendingRecovery = null
                    pendingDisplayChange = false
                    return
                }
                pendingRecovery = null
                cancelFirstFrameDeadlineLocked()
                currentRuntime = null
                airPlaySessionActive = false
                Triple(active, activeScreenStreams.toList(), activePresentation?.observer).also {
                    activeScreenStreams.clear()
                }
            }
            oldStreams.forEach { observer?.onScreenStreamChanged(it, false) }
            if (previous != null) {
                val closeResult = previous.closeAndAwait(
                    warningTimeoutMillis = Long.MAX_VALUE,
                    waitPastWarning = false,
                    retainNetworkForDisplay = recovery.displayOnly,
                )
                if (!closeResult.completed) {
                    synchronized(stateLock) { retainedRuntime = previous }
                    reportRecoveryFailure(
                        kind = CarPlayFailureKind.RUNTIME_STOP,
                        message = "Previous CarPlay runtime did not stop",
                    )
                    return
                }
            }
            if (synchronized(stateLock) { closed }) return
            val desired = synchronized(stateLock) {
                DesiredRuntime(desiredRequest, desiredRevision)
            }
            val replacement = try {
                createAttachedRuntime(desired)
            } catch (error: Throwable) {
                reportRecoveryFailure(
                    kind = CarPlayFailureKind.RUNTIME_CREATE,
                    message =
                        "CarPlay recovery failed: " +
                            (error.message ?: error.javaClass.simpleName),
                )
                scheduleRecovery(
                    runtimeId = null,
                    failure = runtimeRecoveryFailure(
                        kind = CarPlayFailureKind.RUNTIME_CREATE,
                        error = error,
                    ),
                )
                return
            }
            var superseded: PendingRecovery? = null
            val discard = synchronized(stateLock) {
                when {
                    closed -> true
                    desiredRevision != desired.revision -> true
                    else -> {
                        currentRuntime = replacement
                        if (videoStartup == CarPlayStartupVideo.RETRYING_H264) {
                            armFirstFrameDeadlineLocked(replacement.id, COMPATIBILITY_RECONNECT_TIMEOUT_MILLIS)
                        }
                        lastStatus = null
                        pendingDisplayChange = false
                        pendingRecovery
                            ?.takeIf { it.targetRevision <= desired.revision }
                            ?.let {
                                pendingRecovery = null
                                superseded = it
                            }
                        false
                    }
                }
            }
            superseded?.cancellation?.close()
            if (discard) {
                replacement.closeAndAwait(Long.MAX_VALUE, waitPastWarning = false)
                return
            }
            replayPresentationState(replacement)
            try {
                replacement.runtime.start()
            } catch (error: Throwable) {
                synchronized(stateLock) {
                    if (currentRuntime === replacement) currentRuntime = null
                }
                replacement.closeAndAwait(Long.MAX_VALUE, waitPastWarning = false)
                reportRecoveryFailure(
                    kind = CarPlayFailureKind.RUNTIME_START,
                    message =
                        "CarPlay recovery start failed: " +
                            (error.message ?: error.javaClass.simpleName),
                )
                scheduleRecovery(
                    runtimeId = null,
                    failure = runtimeRecoveryFailure(
                        kind = CarPlayFailureKind.RUNTIME_START,
                        error = error,
                    ),
                )
            }
        }
    }

    /** Reuses the same wired runtime; only the AirPlay session and display decoder are replaced. */
    private fun recoverWiredDisplay(recovery: PendingRecovery): Boolean {
        val change = synchronized(stateLock) {
            val runtime = currentRuntime ?: return false
            if (desiredRequest.connectionMethod != CarPlayConnectionMethods.USB) return false
            if (closed || wiredDeviceDisconnected || pendingRecovery !== recovery || runtime.id != recovery.runtimeId) return true
            pendingRecovery = null
            pendingDisplayChange = false
            val request = desiredRequest
            runtime.requestRevision = desiredRevision
            if (runtime.displaySize == request.display.displaySize) return true
            cancelFirstFrameDeadlineLocked()
            runtime.displaySize = request.display.displaySize
            airPlaySessionActive = false
            lastStatus = null
            WiredDisplayChange(runtime, request, activeScreenStreams.toList(), activePresentation?.observer).also {
                activeScreenStreams.clear()
            }
        }
        change.oldStreams.forEach { change.observer?.onScreenStreamChanged(it, false) }
        synchronized(change.runtime.commandLock) { change.runtime.lastAppliedNightMode = null }
        val display = CarPlayPlanCompiler.compileDisplay(
            change.request.settings.normalized(), change.request.display, change.request.targetVideoFrameRate,
        )
        val failure = try {
            if (change.runtime.runtime.reconfigureWiredDisplay(display)) return true
            "The existing USB/NCM transport is no longer available"
        } catch (error: Exception) {
            error.message ?: error.javaClass.simpleName
        }
        reportRecoveryFailure(CarPlayFailureKind.RUNTIME_START, failure)
        scheduleRecovery(change.runtime.id, CarPlayFailure(CarPlayFailureStage.AIRPLAY_TRANSPORT, CarPlayFailureKind.IO, failure))
        return true
    }

    private fun reportRecoveryFailure(
        kind: CarPlayFailureKind,
        message: String,
    ) {
        val status = CarPlayStatus.Failed(
            CarPlayFailure(
                stage = CarPlayFailureStage.RUNTIME_RECOVERY,
                kind = kind,
                detail = message,
            ),
        )
        val observer = synchronized(stateLock) {
            lastStatus = status
            failVideoTrialLocked()
            activePresentation?.observer
        }
        observer?.onStatus(status)
    }

    private fun runtimeRecoveryFailure(
        kind: CarPlayFailureKind,
        error: Throwable,
    ): CarPlayFailure =
        CarPlayFailure(
            stage = CarPlayFailureStage.RUNTIME_RECOVERY,
            kind = kind,
            detail = error.message ?: error.javaClass.simpleName,
            causeType = error.javaClass.name,
        )

    private fun replayObservedState(presentation: DefaultCarPlayPresentation) {
        val snapshot = synchronized(stateLock) {
            if (activePresentation !== presentation || closed) return
            ObservedState(
                status = lastStatus,
                sessionActive = airPlaySessionActive,
                activeScreenStreams = activeScreenStreams.toList(),
            )
        }
        snapshot.status?.let(presentation.observer::onStatus)
        if (snapshot.sessionActive) presentation.observer.onSessionActive()
        snapshot.activeScreenStreams.forEach { type ->
            presentation.observer.onScreenStreamChanged(type, true)
        }
        if (startupVideo != CarPlayStartupVideo.STARTING) presentation.observer.onStartupVideoChanged()
    }

    private fun replayPresentationState(runtime: RuntimeAttachment) {
        val presentation = synchronized(stateLock) { activePresentation } ?: return
        val snapshot = presentation.snapshot()
        snapshot.surface?.let { setSurface(runtime.runtime, it) }
        if (snapshot.metricsMonitorSet) {
            runtime.runtime.setMediaMetricsMonitor(snapshot.metricsMonitor)
        }
        snapshot.nightMode?.let { applyNightMode(runtime, it) }
    }

    private fun replayNightMode(runtime: RuntimeAttachment) {
        val presentation = synchronized(stateLock) { activePresentation } ?: return
        presentation.snapshot().nightMode?.let { applyNightMode(runtime, it) }
    }

    private fun applyNightMode(runtime: RuntimeAttachment, night: Boolean) {
        synchronized(runtime.commandLock) {
            if (runtime.lastAppliedNightMode == night) return
            val sent = runtime.runtime.setNightMode(night)
            if (sent) runtime.lastAppliedNightMode = night
        }
    }

    private fun replaceSurface(
        presentation: DefaultCarPlayPresentation,
        surface: Surface?,
    ) {
        if (!isActive(presentation)) return
        val previous = presentation.replaceSurfaceState(surface) ?: return
        val runtime = synchronized(stateLock) {
            if (closed || activePresentation !== presentation) return
            if (surface == null) pauseFirstFrameWhileDetachedLocked() else armFirstFrameIfDrawableLocked()
            currentRuntime
        } ?: return
        previous.surface?.let { clearSurface(runtime.runtime, it) }
        surface?.let { setSurface(runtime.runtime, it) }
    }

    private fun detachSurface(
        presentation: DefaultCarPlayPresentation,
        surface: Surface,
    ) {
        if (!isActive(presentation) || !presentation.detachSurfaceState(surface)) return
        synchronized(stateLock) {
            if (activePresentation === presentation) pauseFirstFrameWhileDetachedLocked()
            currentRuntime
        }?.let { clearSurface(it.runtime, surface) }
    }

    private fun sendTouch(
        presentation: DefaultCarPlayPresentation,
        contacts: List<AirPlayContact>,
    ): Boolean {
        if (!isActive(presentation)) return false
        return synchronized(stateLock) { currentRuntime }?.runtime?.sendTouch(contacts) ?: false
    }

    private fun setNightMode(
        presentation: DefaultCarPlayPresentation,
        night: Boolean,
    ) {
        if (!isActive(presentation) || !presentation.setNightModeState(night)) return
        synchronized(stateLock) { currentRuntime }?.let { applyNightMode(it, night) }
    }

    private fun setMediaMetricsMonitor(
        presentation: DefaultCarPlayPresentation,
        monitor: MediaMetricsMonitor?,
    ) {
        if (!isActive(presentation) || !presentation.setMetricsMonitorState(monitor)) return
        synchronized(stateLock) { currentRuntime }
            ?.runtime
            ?.setMediaMetricsMonitor(monitor)
    }

    private fun closePresentation(presentation: DefaultCarPlayPresentation) {
        val detached = synchronized(stateLock) {
            if (activePresentation !== presentation) {
                false
            } else {
                activePresentation = null
                pauseFirstFrameWhileDetachedLocked()
                true
            }
        }
        if (detached) presentation.retire(replaced = false)
    }

    private fun retirePresentationState(
        state: PresentationState,
        replaced: Boolean,
    ) {
        val runtime = synchronized(stateLock) { currentRuntime } ?: return
        state.surface?.let { clearSurface(runtime.runtime, it) }
        if (!replaced) runtime.runtime.setMediaMetricsMonitor(null)
    }

    private fun isActive(presentation: DefaultCarPlayPresentation): Boolean =
        synchronized(stateLock) { !closed && activePresentation === presentation }

    private fun setSurface(runtime: CarPlaySessionRuntime, surface: Surface) {
        runtime.setSurface(SCREEN_TYPE_MAIN, surface)
        runtime.setSurface(SCREEN_TYPE_ALTERNATE, surface)
    }

    private fun clearSurface(runtime: CarPlaySessionRuntime, surface: Surface) {
        runtime.clearSurface(SCREEN_TYPE_MAIN, surface)
        runtime.clearSurface(SCREEN_TYPE_ALTERNATE, surface)
    }

    private class DefaultCarPlayPresentation(
        private val session: DefaultCarPlaySession,
        val observer: CarPlaySessionObserver,
    ) : CarPlayPresentation {
        private val stateLock = Any()
        private var closed = false
        private var surface: Surface? = null
        private var nightMode: Boolean? = null
        private var metricsMonitorSet = false
        private var metricsMonitor: MediaMetricsMonitor? = null

        override fun replaceSurface(surface: Surface?) {
            session.replaceSurface(this, surface)
        }

        override fun detachSurface(surface: Surface) {
            session.detachSurface(this, surface)
        }

        override fun sendTouch(contacts: List<AirPlayContact>): Boolean =
            session.sendTouch(this, contacts)

        override fun setNightMode(night: Boolean) {
            session.setNightMode(this, night)
        }

        override fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) {
            session.setMediaMetricsMonitor(this, monitor)
        }

        override fun close() {
            session.closePresentation(this)
        }

        fun replaceSurfaceState(next: Surface?): PresentationState? =
            synchronized(stateLock) {
                if (closed || surface === next) return@synchronized null
                snapshotLocked().also { surface = next }
            }

        fun detachSurfaceState(expected: Surface): Boolean =
            synchronized(stateLock) {
                if (closed || surface !== expected) {
                    false
                } else {
                    surface = null
                    true
                }
            }

        fun setNightModeState(night: Boolean): Boolean =
            synchronized(stateLock) {
                if (closed || nightMode == night) {
                    false
                } else {
                    nightMode = night
                    true
                }
            }

        fun setMetricsMonitorState(monitor: MediaMetricsMonitor?): Boolean =
            synchronized(stateLock) {
                if (closed || metricsMonitorSet && metricsMonitor === monitor) {
                    false
                } else {
                    metricsMonitorSet = true
                    metricsMonitor = monitor
                    true
                }
            }

        fun snapshot(): PresentationState = synchronized(stateLock) { snapshotLocked() }

        fun hasSurface(): Boolean = synchronized(stateLock) { surface != null }

        fun retire(replaced: Boolean) {
            val state = synchronized(stateLock) {
                if (closed) return
                closed = true
                snapshotLocked().also {
                    surface = null
                    metricsMonitorSet = false
                    metricsMonitor = null
                }
            }
            session.retirePresentationState(state, replaced)
        }

        private fun snapshotLocked(): PresentationState =
            PresentationState(
                surface = surface,
                nightMode = nightMode,
                metricsMonitorSet = metricsMonitorSet,
                metricsMonitor = metricsMonitor,
            )
    }

    private class RuntimeAttachment(
        val id: Long,
        var requestRevision: Long,
        var displaySize: DisplaySize,
        val runtime: CarPlaySessionRuntime,
        private val uiAttachment: Closeable,
        private val screenAttachment: Closeable,
        private val decoderFailureAttachment: Closeable,
        private val firstFrameAttachment: Closeable,
    ) {
        val commandLock = Any()
        var lastAppliedNightMode: Boolean? = null
        private val callbacksClosed = AtomicBoolean(false)
        private val controllerCloseStarted = AtomicBoolean(false)
        private val mediaClosed = AtomicBoolean(false)

        fun closeAndAwait(
            warningTimeoutMillis: Long,
            waitPastWarning: Boolean,
            retainNetworkForDisplay: Boolean = false,
        ): CarPlayCloseResult {
            if (callbacksClosed.compareAndSet(false, true)) {
                firstFrameAttachment.close()
                decoderFailureAttachment.close()
                uiAttachment.close()
                screenAttachment.close()
            }
            if (controllerCloseStarted.compareAndSet(false, true)) {
                if (retainNetworkForDisplay) runtime.closeControllerForDisplayChange() else runtime.closeController()
            }
            val completedWithinWarning = runtime.awaitControllerClosed(warningTimeoutMillis)
            val completed =
                completedWithinWarning ||
                    waitPastWarning && runtime.awaitControllerClosed(Long.MAX_VALUE)
            if (completed && mediaClosed.compareAndSet(false, true)) {
                runtime.closeMedia()
            }
            return CarPlayCloseResult(
                completed = completed,
                exceededWarningTimeout = !completedWithinWarning,
            )
        }
    }

    private data class PendingRecovery(
        val runtimeId: Long?,
        val targetRevision: Long,
        val displayOnly: Boolean = false,
        var cancellation: Closeable? = null,
    )

    private data class WiredDisplayChange(
        val runtime: RuntimeAttachment,
        val request: CarPlayLaunchRequest,
        val oldStreams: List<Int>,
        val observer: CarPlaySessionObserver?,
    )

    private data class DesiredRuntime(
        val request: CarPlayLaunchRequest,
        val revision: Long,
    )

    private data class PresentationState(
        val surface: Surface?,
        val nightMode: Boolean?,
        val metricsMonitorSet: Boolean,
        val metricsMonitor: MediaMetricsMonitor?,
    )

    private data class ObservedState(
        val status: CarPlayStatus?,
        val sessionActive: Boolean,
        val activeScreenStreams: List<Int>,
    )

    private companion object {
        const val FIRST_FRAME_TIMEOUT_MILLIS = 15_000L
        const val COMPATIBILITY_RECONNECT_TIMEOUT_MILLIS = 45_000L
        const val SCREEN_TYPE_MAIN = 110
        const val SCREEN_TYPE_ALTERNATE = 111
        const val RECOVERY_DELAY_MILLIS = 2_000L
        const val IAP_TUNNEL_RECOVERY_DELAY_MILLIS = 15_000L
    }
}

private class AndroidCarPlaySessionRuntime(
    private val controller: CarPlayController,
    private val sink: AndroidMediaSink,
) : CarPlaySessionRuntime {
    override fun mediaEvidence() = sink.diagnostics()
    override fun networkEvidence() = controller.networkEvidence()
    private val vehicleInput = CarPlayVehicleInputMapper(
        sendMedia = controller::sendMedia,
        requestVoiceAssistant = controller::requestSiri,
        sendKnob = controller::sendKnob,
    )

    override val hasActiveAirPlayAttachment: Boolean
        get() = controller.hasActiveAirPlayAttachment()

    override fun start() = controller.start()
    override fun updateNavigationAudioOutputPlan(plan: NavigationAudioOutputPlan): Boolean {
        sink.updateNavigationAudioOutputPlan(plan)
        return true
    }

    override fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean {
        sink.updateAudioOutputs(settings)
        return true
    }

    override fun attachUi(
        listener: AirPlaySessionListener,
        reportStatus: (CarPlayStatus) -> Unit,
    ): Closeable = controller.attachUi(listener, reportStatus)

    override fun attachScreenStreamListener(
        listener: (Int, Boolean) -> Unit,
    ): Closeable = sink.attachScreenStreamListener(listener)

    override fun attachVideoDecoderFailureListener(
        listener: (VideoDecoderFailure) -> Unit,
    ): Closeable = sink.attachVideoDecoderFailureListener(listener)

    override fun attachFirstVideoFrameListener(listener: (VideoCodec) -> Unit): Closeable =
        sink.attachFirstVideoFrameListener(listener)

    override fun setSurface(type: Int, surface: Surface) = sink.setSurface(type, surface)
    override fun clearSurface(type: Int, surface: Surface) = sink.clearSurface(type, surface)
    override fun sendTouch(contacts: List<AirPlayContact>): Boolean = controller.sendTouch(contacts)
    override fun submit(input: VehicleInput): Boolean = vehicleInput.submit(input)
    override fun setNightMode(night: Boolean): Boolean = controller.setNightMode(night)
    override fun showViewArea(index: Int): Boolean = controller.showViewArea(index)
    override fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) =
        sink.setMediaMetricsMonitor(monitor)
    override fun closeController() = controller.close()
    override fun closeControllerForDisplayChange() = controller.closeForDisplayChange()
    override fun reconfigureWiredDisplay(display: com.geekplay.airplay.AirPlayDisplayConfig): Boolean =
        controller.reconfigureWiredDisplay(display) { sink.updateVideoSize(display.widthPixels, display.heightPixels) }
    override fun awaitControllerClosed(timeoutMillis: Long): Boolean =
        controller.awaitClosed(timeoutMillis)
    override fun closeMedia() = sink.close()
}
