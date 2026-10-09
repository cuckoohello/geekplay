package com.shilapi.xcertplay

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.session.MediaSession
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.airplay.AirPlayConfig
import com.shilapi.xcertplay.airplay.AirPlayDisplaySettings
import com.shilapi.xcertplay.airplay.AirPlayPhysicalSizeMm
import com.shilapi.xcertplay.airplay.CarPlayDisplayScale
import com.shilapi.xcertplay.airplay.CarPlayUiScale
import com.shilapi.xcertplay.airplay.AirPlayDisplayConfig
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import com.shilapi.xcertplay.airplay.AirPlayIcon
import com.shilapi.xcertplay.airplay.AirPlaySafeArea
import com.shilapi.xcertplay.airplay.AirPlaySession
import com.shilapi.xcertplay.airplay.AirPlaySessionListener
import com.shilapi.xcertplay.airplay.AudioTransportMode
import com.shilapi.xcertplay.airplay.CarPlayMediaEngine
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.location.AndroidCarPlayLocationProvider
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.media.CarPlayNowPlayingSnapshot
import com.shilapi.xcertplay.media.MediaMetricsMonitor
import com.shilapi.xcertplay.media.CarPlayTouchMapper
import com.shilapi.xcertplay.media.NavigationAudioRoute
import com.shilapi.xcertplay.network.CarPlayVpnService
import com.shilapi.xcertplay.network.BluetoothAudioProfileSnapshot
import com.shilapi.xcertplay.network.BluetoothAudioTransportPolicy
import com.shilapi.xcertplay.network.BluetoothAudioTransportResolution
import com.shilapi.xcertplay.network.WirelessBluetoothBackendResolver
import com.shilapi.xcertplay.network.WirelessBluetoothBackendType
import com.shilapi.xcertplay.network.WirelessBluetoothFailureKind
import com.shilapi.xcertplay.network.WirelessNetworkBlocker
import com.shilapi.xcertplay.network.WirelessNetworkObservation
import com.shilapi.xcertplay.network.WirelessNetworkReadiness
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.orchestration.CarPlayRuntimeConfig
import com.shilapi.xcertplay.orchestration.CarPlayStatus
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import com.shilapi.xcertplay.system.E01GocRepairProtocol
import com.shilapi.xcertplay.system.E01GocRepairStage
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver
import com.shilapi.xcertplay.transport.EvChargingConnectors
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import com.shilapi.xcertplay.transport.Iap2LocationProvider
import com.shilapi.xcertplay.transport.IphoneUsbMatcher
import com.shilapi.xcertplay.transport.UsbProjectionTarget
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal fun shouldOfferE01GocFirmwareManagement(status: CarPlayStatus): Boolean =
    status is CarPlayStatus.Failed &&
        status.wirelessBackend == WirelessBluetoothBackendType.GOC &&
        status.wirelessFailure in setOf(
            WirelessBluetoothFailureKind.TRANSPORT_CONNECT,
            WirelessBluetoothFailureKind.IAP2_READY,
        )

internal fun shouldStopCarLifeForCarPlay(launchMode: CarPlayLaunchMode): Boolean =
    launchMode == CarPlayLaunchMode.WIRED || launchMode == CarPlayLaunchMode.WIRELESS

/**
 * Full-screen CarPlay host. It renders decoded video through a TextureView or SurfaceView, forwards
 * touch to the active AirPlay session, and drives the wired bring-up through [CarPlayController].
 *
 * Apple devices are discovered by vendor ID.
 */
class CarPlayHostActivity : ComponentActivity() {
    private val headUnitCapabilities by lazy {
        HeadUnitCapabilityResolver.read(applicationContext)
    }
    private val carPlayDeviceName: String
        get() = advertisedIdentity.vehicleName
    private var connectionPanel: View? = null
    private var reconnectAttempts = 0
    private val connectionRequest: HostConnectionRequest?
        get() = CarPlayBackgroundSession.request.takeIf { CarPlayBackgroundSession.isOwner(this) }
    private var foreground = false
    private var connectionCancelButton: Button? = null
    private val readinessExecutor = Executors.newSingleThreadExecutor()
    private var audioTransportResolution: BluetoothAudioTransportResolution? = null
    private var audioTransportResolutionInProgress = false
    private var audioTransportProbeId = 0
    private var audioTransportProbeFailure: String? = null
    private val waitingPoll = object : Runnable {
        override fun run() {
            if (!foreground || !CarPlayBackgroundSession.isOwner(this)) return
            maybeStartCarPlay()
            mainHandler.postDelayed(this, 2_000)
        }
    }
    private val connectionPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            maybeStartCarPlay()
        }
    private var lastSessionActiveElapsedMs: Long = 0L
    private lateinit var airPlayIdentity: AirPlayIdentity
    private lateinit var advertisedIdentity: CarPlayAdvertisedIdentity
    private var iphoneDetachReceiver: BroadcastReceiver? = null

    private fun createRuntimeConfig(launchMode: CarPlayLaunchMode): CarPlayRuntimeConfig {
        val isGkui = headUnitCapabilities.isGkui
        val wirelessBluetoothAddress = activeWirelessBluetoothAddress()
            .trim()
            .takeIf { it.isNotBlank() }
        val wirelessSsid = AirPlayPersistence.loadManualHotspotSsid(this)
            .takeIf { it.isNotBlank() }
        val wirelessPassphrase = AirPlayPersistence.loadManualHotspotPassphrase(this)
            .takeIf { it.isNotEmpty() }
        val wirelessHotspotMode = AirPlayPersistence.loadWirelessHotspotMode(this)
        val wirelessIdentification = if (launchMode == CarPlayLaunchMode.WIRELESS) {
            com.shilapi.xcertplay.transport.Iap2WirelessIdentification(
                bluetoothMac = requireNotNull(wirelessBluetoothAddress),
                ssid = wirelessSsid ?: PENDING_WIFI_DIRECT_SSID,
            )
        } else {
            null
        }
        return CarPlayRuntimeConfig(
            identification = Iap2IdentificationConfig(
                name = carPlayDeviceName,
                modelIdentifier = advertisedIdentity.modelIdentifier,
                manufacturer = advertisedIdentity.manufacturer,
                serialNumber = "GEEKPLAY-" + GeekPlayBootstrap.deviceId(airPlayIdentity).replace(":", ""),
                firmwareVersion = "0.1.0",
                hardwareVersion = "1.0",
                locationInformationEnabled = locationReportingEnabled,
                vehicleStatusEnabled = isGkui,
                chargingConnectors = EvChargingConnectors.GB_T,
                wireless = wirelessIdentification,
            ),
            label = carPlayDeviceName,
            hostName = "geekplay-" + GeekPlayBootstrap.deviceId(airPlayIdentity).replace(":", "").lowercase(),
            hostMac = GeekPlayBootstrap.deviceId(airPlayIdentity).split(":").map { it.toInt(16).toByte() }.toByteArray(),
            locationReportingEnabled = locationReportingEnabled,
            transport = if (launchMode == CarPlayLaunchMode.WIRELESS) {
                com.shilapi.xcertplay.orchestration.CarPlayTransport.WIRELESS
            } else {
                com.shilapi.xcertplay.orchestration.CarPlayTransport.WIRED
            },
            wirelessSppValidationOnly = isOneClickRepairTest(),
            wirelessHotspotMode = wirelessHotspotMode,
            wirelessBluetoothDeviceAddress = wirelessBluetoothAddress,
            manualHotspotSsid = wirelessSsid,
            manualHotspotPassphrase = wirelessPassphrase,
            manualHotspotBand = AirPlayPersistence.loadManualHotspotBand(this),
            manualHotspotChannel = AirPlayPersistence.loadManualHotspotChannel(this),
            manualHotspotSecurity = AirPlayPersistence.loadManualHotspotSecurity(this),
            hudEnabled = AirPlayPersistence.loadHudEnabled(this),
            softApPreferFiveGhz = isGkui &&
                AirPlayPersistence.loadWifiSoftApPreferFiveGhz(this),
            p2pPreferFiveGhz = isGkui &&
                AirPlayPersistence.loadWifiDirectPreferFiveGhz(this),
        )
    }

    private fun currentLaunchMode(): CarPlayLaunchMode {
        val wiredProjectionMode = AirPlayPersistence.loadEffectiveWiredProjectionMode(this)
        val wiredIphoneAttached =
            wiredProjectionMode.allows(UsbProjectionTarget.CARPLAY) &&
                (getSystemService(Context.USB_SERVICE) as? UsbManager)
                    ?.deviceList
                    ?.values
                    ?.any { device ->
                        device.vendorId == CarPlayRuntimeConfig.APPLE_VENDOR_ID
                    } == true
        val wirelessHotspotMode = AirPlayPersistence.loadWirelessHotspotMode(this)
        val wirelessConfigured = CarPlayTransportPolicy.hasWirelessConfiguration(
            hotspotMode = wirelessHotspotMode,
            bluetoothAddress = activeWirelessBluetoothAddress(),
            hotspotSsid = AirPlayPersistence.loadManualHotspotSsid(this),
            hotspotPassphrase = AirPlayPersistence.loadManualHotspotPassphrase(this),
            hotspotSecurity = AirPlayPersistence.loadManualHotspotSecurity(this),
        )
        if (isCarPlayRepairLaunch()) {
            return CarPlayLaunchMode.WIRELESS
        }
        return CarPlayTransportPolicy.select(
            wiredEnabled =
                AirPlayPersistence.loadWiredEnabled(this) &&
                    wiredProjectionMode.allows(UsbProjectionTarget.CARPLAY),
            wirelessEnabled =
                wirelessCarPlayEnabled() &&
                    WirelessBluetoothBackendResolver.isAvailable(this),
            wiredIphoneAttached = wiredIphoneAttached,
            wirelessConfigured = wirelessConfigured,
        )
    }

    private fun wirelessCarPlayEnabled(): Boolean =
        AirPlayPersistence.loadWirelessEnabled(this) &&
            AirPlayPersistence.loadEffectiveWirelessProjectionMode(this) ==
            WirelessProjectionMode.CARPLAY

    private fun isOneClickRepairTest(): Boolean =
        isCarPlayRepairLaunch() &&
            intent.getBooleanExtra(EXTRA_E01_GOC_REPAIR_TEST, false)

    private fun isCarPlayRepairLaunch(): Boolean =
        headUnitCapabilities.gocFirmwareManagement &&
            intent.getStringExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL) ==
            E01GocRepairProtocol.CARPLAY.name &&
            !intent.getStringExtra(EXTRA_E01_GOC_REPAIR_ADDRESS).isNullOrBlank()

    private fun isRepairFlowLocked(): Boolean =
        isCarPlayRepairLaunch() &&
            E01GocFirmwareManager.repairProgress(applicationContext).inProgress

    private fun activeWirelessBluetoothAddress(): String =
        intent.getStringExtra(EXTRA_E01_GOC_REPAIR_ADDRESS)
            ?.takeIf { isCarPlayRepairLaunch() }
            ?: AirPlayPersistence.loadWirelessBluetoothAddress(this)

    private val vpnConsent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (connectionRequest == null || shuttingDown.get()) return@registerForActivityResult
            awaitingVpnConsent = false
            if (result.resultCode == RESULT_OK) {
                vpnReady = true
                connectionRequest?.vpnReady = true
                maybeStartCarPlay()
            } else {
                setStatus("VPN consent was denied")
            }
        }
    private val microphonePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (connectionRequest == null || shuttingDown.get()) return@registerForActivityResult
            microphoneAvailable = granted
            microphonePermissionResolved = true
            connectionRequest?.microphoneResolved = true
            appendLog(if (granted) "Microphone permission granted" else "Microphone permission denied")
            requestStartupPrerequisites()
        }
    private val locationPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (connectionRequest == null || shuttingDown.get()) return@registerForActivityResult
            awaitingLocationPermission = false
            locationPermissionAvailable = hasFineLocationPermission()
            if (locationPermissionAvailable) {
                appendLog("Location permission granted")
            } else if (locationReportingEnabled) {
                locationReportingEnabled = false
                AirPlayPersistence.saveLocationReportingEnabled(
                    this@CarPlayHostActivity,
                    false,
                )
                val approximateOnly =
                    grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
                appendLog(
                    if (approximateOnly) {
                        "Precise location permission denied; location reporting disabled"
                    } else {
                        "Location permission denied; location reporting disabled"
                    },
                )
            }
            requestStartupPrerequisites()
        }

    private var videoView: View? = null
    private var surfaceVideoView: SurfaceView? = null
    private var contentRoot: FrameLayout? = null
    private var mediaMetricsOverlay: MediaMetricsOverlayView? = null
    private var mediaMetricsMonitor: MediaMetricsMonitor? = null
    private var gestureOverlay: View? = null
    private var stageStatusView: TextView? = null
    private var connectionEyebrowView: TextView? = null
    private var connectionDescriptionView: TextView? = null
    private var connectionModeView: TextView? = null
    private var connectionRecoveryView: TextView? = null
    private var connectionRetryButton: Button? = null
    private var gocFirmwareButton: Button? = null
    private var gocSppFailureDetected = false
    private var connectionStepViews: List<TextView> = emptyList()
    private var connectionStepIndex = 0
    private var sink: AndroidMediaSink? = null
    private var controller: CarPlayController? = null
    private val videoSurfaceOwner = CarPlayVideoSurfaceOwner<Surface>(
        detach = { surface ->
            sink?.clearSurface(SCREEN_TYPE_MAIN, surface)
            sink?.clearSurface(SCREEN_TYPE_ALT, surface)
        },
        release = Surface::release,
    )
    private val currentSurface: Surface?
        get() = videoSurfaceOwner.current
    private var currentSurfaceTexture: SurfaceTexture? = null
    private var activeDisplaySize: DisplaySize? = null
    private var pendingDisplaySize: DisplaySize? = null
    private var displayScaleTenths = CarPlayDisplayScale.DEFAULT_TENTHS
    private var uiScalePercent = CarPlayUiScale.DEFAULT
    private var displayDiagnosticAttempt: String? = null
    private var hevcEnabled = true
    private var hevcSoftwareDecoderEnabled = false
    private var advancedAudioChannelMappingSupported = false
    private var advancedAudioChannelMapping = false
    private var navigationAudioStreamType = NavigationAudioRoute.DEFAULT_STREAM_TYPE
    private var autoStartOnBoot = false
    private var fps = AirPlayDisplaySettings.DEFAULT_FPS
    private var smoothVideo = false
    private var widthPhysicalMm = AirPlayDisplaySettings.DEFAULT_WIDTH_PHYSICAL_MM
    private var physicalSizeBasis = AirPlayDisplaySettings.DEFAULT_PHYSICAL_SIZE_BASIS
    private var maximumDetectedWidthPixels = 0
    private var maximumDetectedHeightPixels = 0
    private var rightHandDrive = false
    private var hideTopBar = true
    private var hideBottomBar = true
    private var safeAreaDrawOutside = true
    private var locationReportingEnabled = false
    private var locationPermissionAvailable = false
    private var microphoneAvailable = false
    private var microphonePermissionResolved = false
    private var awaitingVpnConsent = false
    private var awaitingLocationPermission = false
    private var vpnReady = false
    private var carPlayThemeMode = CarPlayThemeMode.AUTO
    private var darkMode = false
    private var carPlayThemeModePreferenceListener:
        SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var activeLaunchMode: CarPlayLaunchMode? = null
    private var activeAirPlaySession: AirPlaySession? = null
    private var mediaButtonSession: MediaSession? = null
    private var mediaNowPlayingRevision = 0
    private var mediaArtworkTransferId: Int? = null
    private var mediaArtworkBitmap: Bitmap? = null
    private var lastSteeringKeyCode = KeyEvent.KEYCODE_UNKNOWN
    private var lastSteeringKeyEventTime = Long.MIN_VALUE
    private val steeringWheelCommandDeduplicator = SteeringWheelCommandDeduplicator()
    private var e01CenterKeyBridge: E01CenterKeyBridge? = null
    private var navigationAudioFocus: NavigationAudioFocusController? = null
    private val navigationAudioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        mainHandler.post {
            if (!isDestroyed) appendLog("Navigation audio focus changed: $change")
        }
    }
    private val activeScreenStreamTypes = mutableSetOf<Int>()
    private var handshakeResetInProgress = false
    private var startAfterHandshakeReset = false
    private var restartGeneration = 0
    private var reconnectScheduled = false
    private var sessionLog: SessionLogFile? = null
    private var gestureSequenceActive = false
    private var gestureTracking = false
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private val shuttingDown = AtomicBoolean(false)
    private val temporarySppValidationCompleting = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val airPlayCommandExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val applyDisplaySize = Runnable {
        val size = pendingDisplaySize ?: return@Runnable
        pendingDisplaySize = null
        applyDisplaySize(size)
    }

    private val textureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
            val existing = currentSurface
            val surface = if (
                existing != null &&
                currentSurfaceTexture === texture &&
                existing.isValid
            ) {
                existing
            } else {
                Surface(texture).also {
                    videoSurfaceOwner.replace(it, ownedByApplication = true)
                    currentSurfaceTexture = texture
                }
            }
            appendLog(if (existing === surface) "Texture surface reused" else "Texture surface created")
            attachSurface(surface)
            scheduleDisplaySize(width, height)
        }

        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
            scheduleDisplaySize(width, height)
        }

        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
            if (currentSurfaceTexture !== texture) return true
            currentSurface?.let(videoSurfaceOwner::clear)
            currentSurfaceTexture = null
            appendLog("Texture surface destroyed")
            return true
        }

        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    }

    private val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            if (isDestroyed || holder !== surfaceVideoView?.holder) return
            val surface = holder.surface
            currentSurface?.takeIf { it !== surface }?.let(::detachSurfaceAndWait)
            videoSurfaceOwner.replace(surface, ownedByApplication = false)
            appendLog("SurfaceView video surface created valid=${surface.isValid}")
            attachSurface(surface)
            sink?.refreshPicture(SCREEN_TYPE_MAIN)
            scheduleDisplaySize(surfaceVideoView?.width ?: 0, surfaceVideoView?.height ?: 0)
        }

        override fun surfaceChanged(
            holder: SurfaceHolder,
            format: Int,
            width: Int,
            height: Int,
        ) {
            if (holder === surfaceVideoView?.holder) scheduleDisplaySize(width, height)
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            if (holder !== surfaceVideoView?.holder) return
            detachSurfaceAndWait(holder.surface)
            videoSurfaceOwner.clear(holder.surface)
            appendLog("SurfaceView video surface destroyed")
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AirPlayPersistence.loadAppLanguage(newBase).wrap(newBase))
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        handleSteeringWheelKeyEvent(event, source = "activity") ||
            super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        handleSteeringWheelKeyEvent(event, source = "activity") ||
            super.onKeyUp(keyCode, event)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!acceptsLaunch(intent)) { finish(); return }
        if (runCatching { GeekPlayBootstrap.ensure(this) }.isFailure) {
            startActivity(Intent(this, GeekPlayActivity::class.java))
            finish(); return
        }
        val launchMode = currentLaunchMode()
        if (shouldStopCarLifeForCarPlay(launchMode)) {
            ProjectionSessionCoordinator.stopCarLifeForCarPlay()
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        initializeSessionLog()
        initializeNavigationAudioFocus()
        registerIphoneDetachReceiver()
        advancedAudioChannelMappingSupported =
            resources.getBoolean(R.bool.config_advanced_audio_channel_mapping)
        airPlayIdentity = AirPlayPersistence.loadIdentity(this)
        loadPersistedSettings()
        darkMode = resolveCarPlayDarkMode(carPlayThemeMode, resources.configuration.uiMode)
        carPlayThemeModePreferenceListener = AirPlayPersistence.observeCarPlayThemeMode(this) { mode ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                carPlayThemeMode = mode
                refreshCarPlayDarkMode(resources.configuration.uiMode, forceSync = true)
            }
        }
        locationPermissionAvailable = hasFineLocationPermission()
        setContentView(buildContentView())
        initializeMediaButtonSession()
        initializeE01CenterKeyBridge()
        applyFullscreenMode()
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (!isOneClickRepairTest()) showGeekPlayHome()
                }
            },
        )

        appendLog("Host started; MFI target=local software")
        val reusedBackgroundSession = adoptBackgroundSession()
        if (!reusedBackgroundSession) claimConnectionRequest()
        microphoneAvailable =
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        microphonePermissionResolved = microphoneAvailable || (reusedBackgroundSession && microphonePermissionResolved)
        if (reusedBackgroundSession && controller != null) {
            updateDebugOverlays()
        } else if (
            launchMode == CarPlayLaunchMode.DISABLED ||
            launchMode == CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED
        ) {
            microphonePermissionResolved = true
            connectionRequest?.microphoneResolved = true
            maybeStartCarPlay()
        } else if (microphonePermissionResolved) {
            requestStartupPrerequisites()
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
        if (isOneClickRepairTest()) {
            mainHandler.post(::returnToRepairProgress)
        }
    }

    private fun loadPersistedSettings() {
        displayScaleTenths = AirPlayPersistence.loadDisplayScaleTenths(this)
        uiScalePercent = AirPlayPersistence.loadUiScalePercent(this)
        carPlayThemeMode = AirPlayPersistence.loadCarPlayThemeMode(this)
        hevcEnabled = AirPlayPersistence.loadHevcEnabled(this)
        hevcSoftwareDecoderEnabled =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                AirPlayPersistence.loadHevcSoftwareDecoderEnabled(this)
        advancedAudioChannelMapping =
            advancedAudioChannelMappingSupported &&
                AirPlayPersistence.loadAdvancedAudioChannelMapping(this)
        navigationAudioStreamType = AirPlayPersistence.loadNavigationAudioStreamType(this)
        autoStartOnBoot = AirPlayPersistence.loadAutoStartOnBoot(this)
        advertisedIdentity = AirPlayPersistence.loadCarPlayAdvertisedIdentity(this)
        fps = AirPlayPersistence.loadFps(this)
        smoothVideo = AirPlayPersistence.loadSmoothVideo(this)
        widthPhysicalMm = AirPlayPersistence.loadWidthPhysicalMm(this)
        physicalSizeBasis = AirPlayPersistence.loadPhysicalSizeBasis(this)
        AirPlayPersistence.loadMaximumDetectedDisplay(this).let { (width, height) ->
            maximumDetectedWidthPixels = width
            maximumDetectedHeightPixels = height
        }
        rightHandDrive = AirPlayPersistence.loadRightHandDrive(this)
        hideTopBar = AirPlayPersistence.loadHideTopBar(this)
        hideBottomBar = AirPlayPersistence.loadHideBottomBar(this)
        safeAreaDrawOutside = AirPlayPersistence.loadSafeAreaDrawOutside(this)
        locationReportingEnabled = AirPlayPersistence.loadLocationReportingEnabled(this)
        locationPermissionAvailable = hasFineLocationPermission()
    }

    private fun requestStartupPrerequisites() {
        val request = connectionRequest ?: return
        if (shuttingDown.get()) return
        request.microphoneResolved = microphonePermissionResolved
        if (locationReportingEnabled && !locationPermissionAvailable) {
            requestLocationPermission()
            return
        }
        if (currentLaunchMode() == CarPlayLaunchMode.WIRED) {
            requestVpnConsent()
        } else {
            maybeStartCarPlay()
        }
    }

    private fun requestLocationPermission() {
        if (locationPermissionAvailable || awaitingLocationPermission) return
        awaitingLocationPermission = true
        locationPermission.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ),
        )
    }

    private fun hasFineLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestVpnConsent() {
        val consent = CarPlayVpnService.prepare(this)
        if (consent == null) {
            vpnReady = true
            connectionRequest?.vpnReady = true
            maybeStartCarPlay()
        } else {
            awaitingVpnConsent = true
            vpnConsent.launch(consent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (isRepairFlowLocked()) return
        if (!acceptsLaunch(intent)) return
        setIntent(intent)
        if (!CarPlayBackgroundSession.hasSession() || shuttingDown.get()) {
            recreate()
            return
        }
        if (!CarPlayBackgroundSession.isOwner(this)) adoptBackgroundSession()
        maybeStartCarPlay()
    }

    private fun acceptsLaunch(intent: Intent): Boolean {
        if (!CarPlayBackgroundSession.acceptsResume(
                intent.getStringExtra(GeekPlaySessionService.EXTRA_REQUEST_ID),
            )) return false
        val automatic = intent.getStringExtra("automatic_device") ?: return true
        return !CarPlayBackgroundSession.automaticSuppressed(automatic) &&
            wirelessCarPlayEnabled() &&
            automatic.equals(AirPlayPersistence.loadWirelessBluetoothAddress(this).trim(), true)
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        if (!AirPlayPersistence.loadAppLanguage(this).matches(resources.configuration)) {
            recreate()
            return
        }
        if (CarPlayBackgroundSession.isOwner(this)) CarPlayBackgroundSession.projectionForeground = true
        connectionRequest?.let {
            if (it.settingsOpen && it.settingsPaused) {
                it.settingsOpen = false
                it.settingsPaused = false
            }
        }
        locationPermissionAvailable = hasFineLocationPermission()
        if (locationReportingEnabled && !locationPermissionAvailable) {
            requestLocationPermission()
        }
        maybeStartCarPlay()
        mainHandler.removeCallbacks(waitingPoll)
        mainHandler.postDelayed(waitingPoll, 2_000)
        applyFullscreenMode()
        updateMediaMetricsOverlay()
    }

    override fun onPause() {
        foreground = false
        connectionRequest?.let { if (it.settingsOpen) it.settingsPaused = true }
        mainHandler.removeCallbacks(waitingPoll)
        if (CarPlayBackgroundSession.isOwner(this)) CarPlayBackgroundSession.projectionForeground = false
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyFullscreenMode()
    }

    override fun onStop() {
        // The controller, USB/iAP2 link, and VPN attachment intentionally outlive the UI.
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshCarPlayDarkMode(newConfig.uiMode)
        applyFullscreenMode()
        stageStatusView?.maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
        videoView?.post {
            val view = videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    override fun onDestroy() {
        carPlayThemeModePreferenceListener?.let {
            AirPlayPersistence.stopObservingCarPlayThemeMode(this, it)
        }
        carPlayThemeModePreferenceListener = null
        if (CarPlayBackgroundSession.isOwner(this)) sink?.setMediaMetricsMonitor(null)
        mediaMetricsOverlay?.let { contentRoot?.removeView(it) }
        mediaMetricsOverlay = null
        mediaMetricsMonitor = null
        contentRoot = null
        iphoneDetachReceiver?.let { receiver ->
            runCatching { unregisterReceiver(receiver) }
        }
        iphoneDetachReceiver = null
        mainHandler.removeCallbacks(applyDisplaySize)
        mainHandler.removeCallbacks(waitingPoll)
        connectionPanel = null
        surfaceVideoView?.holder?.removeCallback(surfaceCallback)
        currentSurface?.takeIf { surfaceVideoView != null }?.let(::detachSurfaceAndWait)
        videoSurfaceOwner.clear()
        videoView = null
        surfaceVideoView = null
        stageStatusView = null
        connectionEyebrowView = null
        connectionDescriptionView = null
        connectionModeView = null
        connectionRecoveryView = null
        connectionRetryButton = null
        connectionCancelButton = null
        gocFirmwareButton = null
        connectionStepViews = emptyList()
        releaseNavigationAudioFocus()
        navigationAudioFocus = null
        mediaNowPlayingRevision++
        mediaArtworkTransferId = null
        mediaArtworkBitmap = null
        mediaButtonSession?.release()
        mediaButtonSession = null
        e01CenterKeyBridge?.stop()
        e01CenterKeyBridge = null
        currentSurfaceTexture = null
        sessionLog?.append("Activity destroyed")
        sessionLog?.close()
        sessionLog = null
        super.onDestroy()
    }

    private fun buildContentView(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(BG) }
        contentRoot = root
        root.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            mediaMetricsOverlay?.layoutParams = mediaMetricsLayout(right - left, bottom - top)
        }
        val video: View = when (carPlayVideoSurfaceMode(smoothVideo)) {
            CarPlayVideoSurfaceMode.TEXTURE -> TextureView(this).apply {
                isOpaque = true
                surfaceTextureListener = textureListener
            }
            CarPlayVideoSurfaceMode.SURFACE -> SurfaceView(this).apply {
                holder.addCallback(surfaceCallback)
                surfaceVideoView = this
            }
        }
        val gestureLayer = View(this).apply {
            isClickable = true
            setOnTouchListener { view, event -> onHostTouch(view, event) }
        }
        root.addView(video, FrameLayout.LayoutParams(-1, -1))
        root.addView(gestureLayer, FrameLayout.LayoutParams(-1, -1))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            isClickable = true
        }
        val columns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val routeColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(SURFACE)
        }
        val brandGroup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        brandGroup.addView(
            ImageView(this).apply {
                setImageResource(com.shilapi.xcertplay.shared.R.mipmap.ic_launcher)
                contentDescription = getString(R.string.app_name)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            },
            LinearLayout.LayoutParams(dp(64), dp(64)),
        )
        brandGroup.addView(
            TextView(this).apply {
                text = getString(R.string.app_name)
                textSize = 24f
                setTextColor(TEXT)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(12), 0, 0)
                gravity = Gravity.CENTER_HORIZONTAL
            },
        )
        routeColumn.addView(
            brandGroup,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ).apply { gravity = Gravity.CENTER },
        )

        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(40), dp(24), dp(40), dp(24))
        }
        val eyebrow = TextView(this).apply {
            text = getString(R.string.connection_in_progress)
            textSize = 15f
            setTextColor(ACCENT)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        center.addView(eyebrow)
        val stage = TextView(this).apply {
            text = getString(R.string.host_getting_ready)
            textSize = 34f
            setTextColor(TEXT)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, dp(8), 0, 0)
        }
        center.addView(stage)
        val description = TextView(this).apply {
            text = getString(R.string.host_connection_help)
            textSize = 18f
            setTextColor(MUTED)
            setPadding(0, dp(8), 0, dp(30))
        }
        center.addView(description)
        val stepLabels = listOf(
            getString(R.string.connection_step_device),
            getString(R.string.connection_step_network),
            getString(R.string.connection_step_authentication),
            getString(R.string.connection_step_starting),
        )
        val steps = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val stepViews = stepLabels.mapIndexed { index, label ->
            TextView(this).apply {
                text = "${if (index == 0) "●" else "○"}  $label"
                textSize = 15f
                setTextColor(
                    if (index == 0) ACCENT else MUTED,
                )
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(10), dp(8), dp(10))
                steps.addView(
                    this,
                    LinearLayout.LayoutParams(0, dp(52), 1f),
                )
            }
        }
        center.addView(steps)
        center.addView(
            Button(this).apply {
                text = getString(R.string.open_goc_firmware_management)
                isAllCaps = false
                textSize = 17f
                setTextColor(BG)
                backgroundTintList = ColorStateList.valueOf(ACCENT)
                visibility = View.GONE
                setOnClickListener { openGocFirmwareManagement() }
            }.also { gocFirmwareButton = it },
            LinearLayout.LayoutParams(dp(360), dp(56)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(18)
            },
        )

        val detail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(24), dp(28), dp(24))
            setBackgroundColor(SURFACE)
        }
        detail.addView(
            TextView(this).apply {
                text = getString(R.string.current_connection)
                textSize = 18f
                setTextColor(TEXT)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            },
        )
        detail.addView(
            TextView(this).apply {
                text = currentLaunchMode().displayName()
                textSize = 24f
                setTextColor(TEXT)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(16), 0, dp(4))
            }.also { connectionModeView = it },
        )
        detail.addView(
            TextView(this).apply {
                text = getString(R.string.connection_automatic_recovery)
                textSize = 14f
                setTextColor(MUTED)
                setPadding(0, 0, 0, dp(24))
            }.also { connectionRecoveryView = it },
        )
        detail.addView(
            Button(this).apply {
                text = getString(R.string.retry_now)
                isAllCaps = false
                textSize = 18f
                setTextColor(BG)
                background = GradientDrawable().apply {
                    setColor(ACCENT)
                    cornerRadius = dp(8).toFloat()
                }
                visibility = View.GONE
                setOnClickListener { retryConnectionNow() }
            }.also { connectionRetryButton = it },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)).apply {
                bottomMargin = dp(10)
            },
        )
        detail.addView(
            Button(this).apply {
                text = getString(R.string.back_to_geekplay)
                isAllCaps = false
                textSize = 18f
                setTextColor(TEXT)
                backgroundTintList = ColorStateList.valueOf(BORDER)
                visibility = if (isOneClickRepairTest()) View.GONE else View.VISIBLE
                setOnClickListener { showGeekPlayHome() }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)),
        )
        detail.addView(
            Button(this).apply {
                text = getString(R.string.host_cancel_connection)
                isAllCaps = false
                textSize = 17f
                setTextColor(TEXT)
                backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                visibility = View.GONE
                setOnClickListener {
                    if (isOneClickRepairTest()) return@setOnClickListener
                    showGeekPlayHome()
                    shutdown(false, "User cancelled connection")
                    finish()
                }
            }.also { connectionCancelButton = it },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)).apply {
                topMargin = dp(10)
            },
        )

        columns.addView(
            routeColumn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.18f),
        )
        columns.addView(
            center,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.52f),
        )
        columns.addView(
            detail,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.30f),
        )
        panel.addView(
            columns,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        root.addView(panel, FrameLayout.LayoutParams(-1, -1))
        videoView = video
        gestureOverlay = gestureLayer
        connectionEyebrowView = eyebrow
        stageStatusView = stage
        connectionDescriptionView = description
        connectionStepViews = stepViews
        connectionPanel = panel
        updateDebugOverlays()
        return root
    }

    private fun CarPlayLaunchMode.displayName(): String = getString(
        when (this) {
            CarPlayLaunchMode.DISABLED -> R.string.carplay_disabled_short
            CarPlayLaunchMode.WIRED -> R.string.wired_carplay_title
            CarPlayLaunchMode.WIRELESS -> R.string.wireless_carplay_title
            CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED ->
                R.string.wireless_setup_required_short
        },
    )

    private data class CanvasSupport(val supported: Boolean, val reason: String, val details: String)

    private fun largerCanvasSupport(display: AirPlayDisplayConfig): CanvasSupport = try {
        val mime = if (hevcEnabled) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        // Match MediaCodec.createDecoderByType's first suitable decoder; do not silently force
        // an enlarged stream through a software decoder on a slower head unit.
        val decoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
            !it.isEncoder && it.supportedTypes.any { type -> type.equals(mime, ignoreCase = true) }
        }
        if (decoder == null) {
            CanvasSupport(false, "no_decoder", "Decoder capability mime=$mime result=no_decoder")
        } else {
            val hardware = if (Build.VERSION.SDK_INT >= 29) decoder.isHardwareAccelerated
                else !decoder.name.startsWith("OMX.google.") && !decoder.name.startsWith("c2.android.")
            val video = decoder.getCapabilitiesForType(mime).videoCapabilities
            val sizeSupported = video?.isSizeSupported(display.widthPixels, display.heightPixels) == true
            val rateSupported = sizeSupported && video?.areSizeAndRateSupported(
                display.widthPixels, display.heightPixels, display.fps.toDouble()) == true
            val reason = when {
                !hardware -> "software_decoder"
                hevcEnabled && hevcSoftwareDecoderEnabled -> "software_hevc_selected"
                video == null -> "no_video_capabilities"
                !sizeSupported -> "canvas_dimensions_unsupported"
                !rateSupported -> "frame_rate_unsupported"
                else -> "supported"
            }
            CanvasSupport(reason == "supported", reason,
                "Decoder capability codec=${decoder.name} mime=$mime hardware=$hardware " +
                    "sizeSupported=$sizeSupported rateSupported=$rateSupported " +
                    "widths=${video?.supportedWidths} heights=${video?.supportedHeights} " +
                    "alignment=${video?.widthAlignment}x${video?.heightAlignment} " +
                    "fpsRange=${video?.supportedFrameRates} result=$reason")
        }
    } catch (error: Exception) {
        CanvasSupport(false, "capability_query_${error.javaClass.simpleName}",
            "Decoder capability query failed error=${error.javaClass.simpleName}")
    }

    private fun createAirPlayConfig(
        size: DisplaySize,
        audioTransport: BluetoothAudioTransportResolution,
    ): AirPlayConfig {
        val physical = resolvePhysicalSize(size)
        val baseDisplay = AirPlayDisplayConfig(
            widthPixels = size.width,
            heightPixels = size.height,
            widthPhysicalMm = physical.widthMm,
            heightPhysicalMm = physical.heightMm,
            fps = fps,
        )
        val resolutionDisplay = CarPlayDisplayScale.apply(baseDisplay, displayScaleTenths)
        val requestedPercent = uiScalePercent
        var scaledDisplay = CarPlayUiScale.apply(resolutionDisplay, uiScalePercent)
        val candidate = scaledDisplay
        val support = when {
            uiScalePercent >= CarPlayUiScale.DEFAULT -> CanvasSupport(true, "not_enlarging", "Decoder capability enlargement check not required")
            scaledDisplay === resolutionDisplay -> CanvasSupport(false, "canvas_4k_limit", "Decoder capability check skipped: canvas exceeds enlargement limit")
            else -> largerCanvasSupport(scaledDisplay)
        }
        if (!support.supported) {
            scaledDisplay = resolutionDisplay
            uiScalePercent = CarPlayUiScale.DEFAULT
            AirPlayPersistence.saveUiScalePercent(this, uiScalePercent)
            appendLog("Larger CarPlay canvas unavailable reason=${support.reason}; using Default icon and text size")
            runOnUiThread {
                android.widget.Toast.makeText(this,
                    getString(R.string.smaller_size_unsupported),
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
        appendLog("CarPlay size=${CarPlayUiScale.label(uiScalePercent)} canvas=${scaledDisplay.widthPixels}x${scaledDisplay.heightPixels}")
        val display = scaledDisplay.copy(
            safeArea = AirPlaySafeArea.toInsets(
                mapping = AirPlayPersistence.loadSafeAreaRect(this, size.width, size.height),
                activityWidthPixels = size.width,
                activityHeightPixels = size.height,
                displayWidthPixels = scaledDisplay.widthPixels,
                displayHeightPixels = scaledDisplay.heightPixels,
            ),
            safeAreaDrawOutside = safeAreaDrawOutside,
        )
        val requestSummary = "Display request selected=${CarPlayUiScale.label(requestedPercent)} percent=$requestedPercent " +
            "surface=${size.width}x${size.height} resolution=${displayScaleTenths * 10}% " +
            "base=${resolutionDisplay.widthPixels}x${resolutionDisplay.heightPixels} " +
            "candidate=${candidate.widthPixels}x${candidate.heightPixels} fps=$fps " +
            "codec=${if (hevcEnabled) "HEVC" else "H.264"} softwareHevc=$hevcSoftwareDecoderEnabled"
        val effectiveSummary = "Display effective percent=$uiScalePercent " +
            "canvas=${display.widthPixels}x${display.heightPixels} decision=${support.reason} " +
            "physical=${physical.widthMm}x${physical.heightMm}mm safeArea=${display.safeArea} " +
            "drawOutside=${display.safeAreaDrawOutside}"
        displayDiagnosticAttempt = DisplayDiagnosticSnapshot.begin(this, requestSummary, support.details, effectiveSummary)
        appendLog(requestSummary)
        appendLog(support.details)
        appendLog(effectiveSummary)
        return AirPlayConfig(
            deviceName = carPlayDeviceName,
            deviceId = GeekPlayBootstrap.deviceId(airPlayIdentity),
            btMac = GeekPlayBootstrap.deviceId(airPlayIdentity),
            sourceVersion = "950.7.1",
            main = display,
            rightHandDrive = rightHandDrive,
            hevc = hevcEnabled,
            microphone = microphoneAvailable,
            mediaAudioTransport = audioTransport.effectiveMedia,
            phoneAudioTransport = audioTransport.effectivePhone,
            manufacturer = advertisedIdentity.manufacturer,
            model = advertisedIdentity.modelIdentifier,
            oemLabel = advertisedIdentity.oemIconLabel,
            icons = listOf(loadAirPlayIcon()),
        )
    }

    private fun loadAirPlayIcon(): AirPlayIcon {
        val customBytes = try {
            AirPlayPersistence.loadCustomAirPlayIconFile(this)?.readBytes()
        } catch (_: Exception) {
            null
        }
        if (customBytes != null) {
            decodeAirPlayIcon(customBytes)?.let { return it }
            AirPlayPersistence.clearCustomAirPlayIcon(this)
        }
        return decodeAirPlayIcon(defaultAirPlayIconBytes())
            ?: throw IllegalStateException("Packaged AirPlay icon is invalid")
    }

    private fun decodeAirPlayIcon(encoded: ByteArray): AirPlayIcon? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outWidth != bounds.outHeight
        ) {
            return null
        }
        return AirPlayIcon(bounds.outWidth, bounds.outHeight, encoded)
    }

    private fun defaultAirPlayIconBytes(): ByteArray {
        val icon = rasterizeDefaultEmblem()
        return try {
            ByteArrayOutputStream().use { output ->
                check(icon.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    "Packaged AirPlay icon could not be encoded"
                }
                output.toByteArray()
            }
        } finally {
            icon.recycle()
        }
    }

    private fun rasterizeDefaultEmblem(): Bitmap {
        val drawableResource = if (headUnitCapabilities.isGkui) {
            R.drawable.ic_carplay_default_emblem
        } else {
            R.drawable.ic_carplay
        }
        val drawable = androidx.core.content.ContextCompat
            .getDrawable(this, drawableResource)
            ?: throw IllegalStateException("Packaged default CarPlay emblem could not be decoded")
        val size = CARPLAY_DEFAULT_ICON_SIZE_PIXELS
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawColor(NO_VIDEO_BACKGROUND)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bitmap
    }

    private fun resolvePhysicalSize(size: DisplaySize): AirPlayPhysicalSizeMm =
        AirPlayDisplaySettings.resolvePhysicalSizeMm(
            currentWidthPixels = size.width,
            currentHeightPixels = size.height,
            maximumWidthPixels = maxOf(maximumDetectedWidthPixels, size.width),
            maximumHeightPixels = maxOf(maximumDetectedHeightPixels, size.height),
            referenceMillimeters = widthPhysicalMm,
            basis = physicalSizeBasis,
        )

    private fun createMediaSink(
        videoWidth: Int,
        videoHeight: Int,
        controllerGeneration: Int,
        diagnosticAttempt: String,
    ): AndroidMediaSink {
        val diagnosticContext = applicationContext
        return AndroidMediaSink(
            surface = null,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            preferSoftwareHevcDecoder = hevcSoftwareDecoderEnabled,
            advancedAudioChannelMapping = advancedAudioChannelMapping,
            mediaAudioStreamType = AirPlayPersistence.loadMediaAudioStreamType(this),
            phoneAudioStreamType = AirPlayPersistence.loadPhoneAudioStreamType(this),
            assistantAudioStreamType = AirPlayPersistence.loadAssistantAudioStreamType(this),
            navigationAudioStreamType = navigationAudioStreamType,
            onScreenStreamActiveChanged = { type, active ->
                onScreenStreamStateChanged(controllerGeneration, type, active)
            },
            onAudioStreamActiveChanged = { type, active ->
                onAudioStreamStateChanged(controllerGeneration, type, active)
            },
            appContext = diagnosticContext,
            mediaMetricsMonitor = mediaMetricsMonitor,
            audioDiagnostic = createAudioDiagnosticLogger(),
            mainMediaAudioBufferDurationMs =
                AirPlayPersistence.loadMainMediaAudioBufferDurationMs(this),
            audioRouteDiagnostic = { event ->
                CarPlayRuntimeDiagnosticSnapshot.recordAudioRoute(
                    diagnosticContext,
                    diagnosticAttempt,
                    event,
                )
            },
            videoPacingDelayMillis =
                if (smoothVideo) smoothVideoDelayMillis(fps) else 0,
        )
    }

    private fun createMediaEngine(sink: AndroidMediaSink): CarPlayMediaEngine {
        val context = applicationContext
        return CarPlayMediaEngine(
            sink = sink,
            microphoneEnabled = microphoneAvailable,
            audioCaptureDirectory = audioCaptureDirectory(),
            audioDiagnosticsEnabled = { AirPlayPersistence.loadAudioDiagnosticsEnabled(context) },
        )
    }

    private fun createAudioDiagnosticLogger(): (String) -> Unit {
        val context = applicationContext
        val log = sessionLog
        return { message ->
            if (AirPlayPersistence.loadAudioDiagnosticsEnabled(context)) {
                DiagnosticRedactor.redact(message)?.let { log?.append(it) }
            }
        }
    }

    private fun createSessionListener(controllerGeneration: Int): AirPlaySessionListener =
        object : AirPlaySessionListener {
            override fun onSessionActive(session: AirPlaySession) {
                runOnUiThread {
                    if (!ownsGeneration(controllerGeneration)) {
                        return@runOnUiThread
                    }
                    activeAirPlaySession = session
                    CarPlayBackgroundSession.active = true
                    if (activeLaunchMode == CarPlayLaunchMode.WIRELESS) {
                        gocSppFailureDetected = false
                        gocFirmwareButton?.visibility = View.GONE
                    }
                    WirelessCarPlayDeviceRegistry.recordSuccessfulSession(
                        this@CarPlayHostActivity,
                        activeLaunchMode,
                    )
                    mediaButtonSession?.isActive = true
                    lastSessionActiveElapsedMs = SystemClock.elapsedRealtime()
                    connectionRequest?.lastActiveAt = lastSessionActiveElapsedMs
                    updateSessionNotification()
                    syncAirPlayDarkMode()
                    appendLog("AirPlay session active")
                    Log.i(TAG, "AirPlay session active generation=$controllerGeneration")
                }
            }

            override fun onSessionEnded(session: AirPlaySession) {
                runOnUiThread {
                    if (!ownsGeneration(controllerGeneration)) return@runOnUiThread
                    if (activeAirPlaySession === session) activeAirPlaySession = null
                    CarPlayBackgroundSession.active = false
                    if (controllerGeneration == restartGeneration) {
                        releaseNavigationAudioFocus()
                        mediaButtonSession?.isActive = false
                    }
                    if (!ownsGeneration(controllerGeneration)) {
                        return@runOnUiThread
                    }
                    activeScreenStreamTypes.clear()
                    setConnectionStatus(CarPlayStatus.Failed("AirPlay session ended"))
                    val activeDurationMs = if (lastSessionActiveElapsedMs == 0L) -1L
                        else SystemClock.elapsedRealtime() - lastSessionActiveElapsedMs
                    appendLog("AirPlay session ended after ${activeDurationMs}ms; reconnecting from scratch")
                    Log.w(
                        TAG,
                        "AirPlay session ended after ${activeDurationMs}ms; " +
                            "reconnectAttempts=$reconnectAttempts",
                    )
                    reconnectAfterLoss("AirPlay session ended after ${activeDurationMs}ms")
                }
            }

            override fun onTransportError(message: String) {
                runOnUiThread {
                    if (!ownsGeneration(controllerGeneration)) {
                        return@runOnUiThread
                    }
                    releaseNavigationAudioFocus()
                    mediaButtonSession?.isActive = false
                    activeScreenStreamTypes.clear()
                    setConnectionStatus(CarPlayStatus.Failed(message))
                    appendLog("CarPlay transport error: $message; reconnecting from scratch")
                    Log.w(TAG, "CarPlay transport error: $message")
                    reconnectAfterLoss("CarPlay transport error: $message")
                }
            }

            override fun onNowPlaying(snapshot: CarPlayNowPlayingSnapshot) {
                runOnUiThread {
                    if (!ownsGeneration(controllerGeneration)) return@runOnUiThread
                    val revision = ++mediaNowPlayingRevision
                    val artwork = snapshot.artwork
                    if (
                        artwork == null ||
                        artwork.fileTransferId != mediaArtworkTransferId
                    ) {
                        mediaArtworkTransferId = null
                        mediaArtworkBitmap = null
                    }
                    updateMediaSession(snapshot, mediaArtworkBitmap)
                    if (artwork == null || mediaArtworkBitmap != null) return@runOnUiThread
                    val artworkBytes = artwork.bytes()
                    airPlayCommandExecutor.execute {
                        val bitmap = decodeNowPlayingArtwork(artworkBytes)
                        runOnUiThread {
                            if (
                                !ownsGeneration(controllerGeneration) ||
                                revision != mediaNowPlayingRevision
                            ) {
                                return@runOnUiThread
                            }
                            mediaArtworkTransferId = artwork.fileTransferId
                            mediaArtworkBitmap = bitmap
                            updateMediaSession(snapshot, bitmap)
                        }
                    }
                }
            }

            override fun onDebugLog(message: String) {
                if (DiagnosticRedactor.redact(message) == null) return
                runOnUiThread {
                    if (!ownsGeneration(controllerGeneration)) {
                        return@runOnUiThread
                    }
                    DisplayDiagnosticSnapshot.record(this@CarPlayHostActivity, displayDiagnosticAttempt, message)
                    if (message.startsWith(PROTOCOL_TRACE_PREFIX)) {
                        appendFileLog(message)
                    } else {
                        appendLog(message)
                    }
                }
            }
        }

    private fun createStatusReporter(
        controllerGeneration: Int,
    ): (CarPlayStatus) -> Unit = statusReporter@{ status ->
        if (ownsGeneration(controllerGeneration)) {
            val description = status.describe()
            val repairTest = isOneClickRepairTest()
            val temporaryValidationComplete = if (repairTest) {
                val completed = E01GocFirmwareManager.recordTemporaryCarPlayStatus(
                    this@CarPlayHostActivity,
                    status,
                )
                E01GocFirmwareManager.testStageForStatus(status)?.let { stage ->
                    appendLog(
                        "GOC temporary test stage=${stage.name.lowercase(Locale.ROOT)} " +
                            "detail=$description",
                    )
                }
                completed
            } else {
                false
            }
            gocSppFailureDetected =
                headUnitCapabilities.gocFirmwareManagement &&
                    !repairTest &&
                    shouldOfferE01GocFirmwareManagement(status)
            if (gocSppFailureDetected) {
                val failure = (status as CarPlayStatus.Failed).message
                appendLog("GOC SPP/UUID failure: $failure")
            }
            setConnectionStatus(status)
            if (temporaryValidationComplete) {
                completeTemporarySppValidation()
                return@statusReporter
            }
            if (status is CarPlayStatus.Failed) {
                if (repairTest) {
                    failTemporarySppValidation(status.message)
                } else if (failCarPlayRepairReconnect(status.message)) {
                    return@statusReporter
                } else if (status.networkBlocker != null) {
                    status.networkBlocker?.let(::enterConnectionWait)
                } else if (status.wirelessFailure == WirelessBluetoothFailureKind.PERMISSION_REQUIRED) {
                    enterConnectionWait(WirelessNetworkBlocker.PERMISSION)
                } else {
                    reconnectAfterLoss(description)
                }
            } else if (
                status == CarPlayStatus.RunningWirelessControl &&
                shouldCompleteCarPlayRepair()
            ) {
                E01GocFirmwareManager.markOneClickRepairCompleted(
                    applicationContext,
                    E01GocRepairProtocol.CARPLAY,
                    activeWirelessBluetoothAddress(),
                )
            }
        }
    }

    private fun shouldCompleteCarPlayRepair(): Boolean {
        if (isOneClickRepairTest() || !isCarPlayRepairLaunch()) return false
        val repair = E01GocFirmwareManager.repairProgress(applicationContext)
        return repair.protocol == E01GocRepairProtocol.CARPLAY &&
            repair.stage == E01GocRepairStage.RECONNECTING &&
            repair.bluetoothAddress.equals(activeWirelessBluetoothAddress(), ignoreCase = true)
    }

    private fun failCarPlayRepairReconnect(detail: String): Boolean {
        if (isOneClickRepairTest() || !isCarPlayRepairLaunch()) return false
        val failed = E01GocFirmwareManager.markOneClickRepairReconnectFailed(
            applicationContext,
            E01GocRepairProtocol.CARPLAY,
            activeWirelessBluetoothAddress(),
            detail,
        )
        if (!failed) return false
        appendLog("GOC repair reconnect failed: $detail")
        shutdown(terminateProcess = false, reason = "GOC repair reconnect failed") {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                showGocRepair()
                finish()
            }
        }
        return true
    }

    private fun completeTemporarySppValidation() {
        if (!temporarySppValidationCompleting.compareAndSet(false, true)) return
        appendLog("GOC SPP/UUID validation passed; handing off to system installation")
        shutdown(terminateProcess = false, reason = "GOC SPP/UUID validation passed") {
            Thread(
                {
                    val result =
                        E01GocFirmwareManager.requestOneClickRepairHandoff(applicationContext)
                    Log.i(TAG, "GOC one-click repair handoff result=$result")
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        showGocRepair()
                        finish()
                    }
                },
                "geekplay-goc-repair-handoff",
            ).apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun failTemporarySppValidation(detail: String) {
        if (!temporarySppValidationCompleting.compareAndSet(false, true)) return
        appendLog("GOC compatibility test failed: $detail")
        shutdown(terminateProcess = false, reason = "GOC compatibility test failed") {
            Thread(
                {
                    E01GocFirmwareManager.abortOneClickRepair(applicationContext, detail)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        showGocRepair()
                        finish()
                    }
                },
                "geekplay-goc-repair-abort",
            ).apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun ownsGeneration(generation: Int): Boolean =
        CarPlayBackgroundSession.isOwner(this) && generation == restartGeneration &&
            connectionRequest?.generation == generation && !shuttingDown.get()

    private fun claimConnectionRequest(): HostConnectionRequest =
        CarPlayBackgroundSession.claim(
            applicationContext,
            this,
            initial = {
                HostConnectionRequest(
                    activeWirelessBluetoothAddress().trim(),
                    currentLaunchMode(),
                    AirPlayPersistence.loadWirelessHotspotMode(this),
                )
            },
            onChanged = { maybeStartCarPlay() },
            stop = { completion ->
                shutdown(false, "GeekPlay disconnect", completion)
                if (!isDestroyed) finish()
            },
        )

    private fun adoptBackgroundSession(): Boolean {
        val snapshot = CarPlayBackgroundSession.snapshot() ?: return false
        val request = claimConnectionRequest()
        restartGeneration = request.generation
        vpnReady = request.vpnReady
        microphonePermissionResolved = request.microphoneResolved
        reconnectAttempts = request.retryAttempts
        lastSessionActiveElapsedMs = request.lastActiveAt
        connectionStepIndex = request.step
        displayDiagnosticAttempt = DisplayDiagnosticSnapshot.currentAttempt(this)
        controller = snapshot.controller
        sink = snapshot.sink
        snapshot.sink?.setMediaMetricsMonitor(mediaMetricsMonitor)
        snapshot.sink?.setAudioDiagnostic(createAudioDiagnosticLogger())
        activeLaunchMode = snapshot.launchMode
        if (snapshot.width > 0 && snapshot.height > 0) {
            activeDisplaySize = DisplaySize(snapshot.width, snapshot.height)
        }
        val generation = restartGeneration
        snapshot.controller?.attachUi(
            createSessionListener(generation),
            createStatusReporter(generation),
        )
        snapshot.sink?.setScreenStreamActiveChangedListener { type, active ->
            onScreenStreamStateChanged(generation, type, active)
        }
        snapshot.sink?.setAudioStreamActiveChangedListener { type, active ->
            onAudioStreamStateChanged(generation, type, active)
        }
        mediaButtonSession?.isActive = CarPlayBackgroundSession.active
        currentSurface?.let(::attachSurface)
        val serviceReused = snapshot.controller?.hasActiveAirPlayAttachment() == true
        appendLog(
            if (serviceReused) {
                "Reusing existing background CarPlay service"
            } else {
                "Reusing existing background CarPlay session"
            },
        )
        if (request.blocker != null || CarPlayBackgroundSession.cleaning) renderConnectionWait()
        else setConnectionStatus(request.status)
        CarPlayBackgroundSession.scheduleRetry()
        updateDebugOverlays()
        return true
    }

    private fun startCarPlay(size: DisplaySize) {
        if (CarPlayBackgroundSession.hasSession() && !CarPlayBackgroundSession.isOwner(this)) return
        if (shuttingDown.get() || handshakeResetInProgress || controller != null) return
        val controllerGeneration = restartGeneration
        val launchMode = currentLaunchMode()
        when (launchMode) {
            CarPlayLaunchMode.DISABLED -> {
                enterConnectionWait(WirelessNetworkBlocker.CONFIGURATION)
                return
            }
            CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED -> {
                enterConnectionWait(WirelessNetworkBlocker.CONFIGURATION)
                return
            }
            CarPlayLaunchMode.WIRED,
            CarPlayLaunchMode.WIRELESS -> Unit
        }
        val config = createRuntimeConfig(launchMode)
        activeLaunchMode = launchMode
        val audioTransport = checkNotNull(audioTransportResolution) {
            "Audio transport must be resolved before starting CarPlay"
        }
        val airPlayConfig = createAirPlayConfig(size, audioTransport)
        val diagnosticAttempt = CarPlayRuntimeDiagnosticSnapshot.begin(
            context = applicationContext,
            transport = config.transport.name.lowercase(Locale.ROOT),
            resolution = audioTransport,
            advancedAudioMapping = advancedAudioChannelMapping,
            mediaStreamType = AirPlayPersistence.loadMediaAudioStreamType(this),
            phoneStreamType = AirPlayPersistence.loadPhoneAudioStreamType(this),
            assistantStreamType = AirPlayPersistence.loadAssistantAudioStreamType(this),
            navigationStreamType = navigationAudioStreamType,
            profileFailure = audioTransportProbeFailure,
        )
        val diagnosticContext = applicationContext
        val locationProvider: Iap2LocationProvider? =
            if (config.locationReportingEnabled) {
                AndroidCarPlayLocationProvider(this)
            } else {
                null
            }
        appendLog(
            "Starting CarPlay controller at ${size.width}x${size.height} -> " +
                "${airPlayConfig.main.widthPixels}x${airPlayConfig.main.heightPixels} " +
                "(${CarPlayDisplayScale.label(displayScaleTenths)}) " +
                "physical=${airPlayConfig.main.widthPhysicalMm}x" +
                "${airPlayConfig.main.heightPhysicalMm}mm " +
                "video=${if (airPlayConfig.hevc) "HEVC" else "H.264"} " +
                "decoder=${if (airPlayConfig.hevc && hevcSoftwareDecoderEnabled) "software" else "hardware"} " +
                "microphone=${airPlayConfig.microphone} " +
                "mediaAudio=${airPlayConfig.mediaAudioTransport.name.lowercase(Locale.US)} " +
                "phoneAudio=${airPlayConfig.phoneAudioTransport.name.lowercase(Locale.US)} " +
                "smoothVideo=$smoothVideo " +
                "location=${if (config.locationReportingEnabled) "enabled" else "disabled"} " +
                "transport=${config.transport.name.lowercase(Locale.US)} " +
                "hud=${if (config.hudEnabled) "enabled" else "disabled"} " +
                "mfi=local-software",
        )
        Log.i(
            TAG,
            "starting controller display=${size.width}x${size.height} " +
                "negotiated=${airPlayConfig.main.widthPixels}x${airPlayConfig.main.heightPixels} " +
                "scale=${CarPlayDisplayScale.label(displayScaleTenths)} " +
                "hevc=${airPlayConfig.hevc} " +
                "softwareHevc=${airPlayConfig.hevc && hevcSoftwareDecoderEnabled} " +
                "microphone=${airPlayConfig.microphone} " +
                "mediaAudio=${airPlayConfig.mediaAudioTransport.name.lowercase(Locale.US)} " +
                "phoneAudio=${airPlayConfig.phoneAudioTransport.name.lowercase(Locale.US)} " +
                "smoothVideo=$smoothVideo " +
                "location=${config.locationReportingEnabled} " +
                "transport=${config.transport.name.lowercase(Locale.US)} " +
                "hud=${config.hudEnabled} " +
                "mfi=local-software",
        )
        val renderer = createMediaSink(
            videoWidth = airPlayConfig.main.widthPixels,
            videoHeight = airPlayConfig.main.heightPixels,
            controllerGeneration = controllerGeneration,
            diagnosticAttempt = diagnosticAttempt,
        )
        sink = renderer
        currentSurface?.let(::attachSurface)
        val media = createMediaEngine(renderer)
        val pairings = AirPlayPersistence.loadPairings(this) { id, key ->
            AirPlayPersistence.savePairing(this, id, key)
        }
        val next = CarPlayController(
            context = this,
            config = config,
            airPlayConfig = airPlayConfig,
            identity = airPlayIdentity,
            pairings = pairings,
            listener = createSessionListener(controllerGeneration),
            media = media,
            reportStatus = createStatusReporter(controllerGeneration),
            loadPairRecord = { AirPlayPersistence.loadLockdownRecord(this) },
            savePairRecord = { record -> AirPlayPersistence.saveLockdownRecord(this, record) },
            clearPairRecord = { AirPlayPersistence.clearLockdownRecord(this) },
            locationProvider = locationProvider,
            onPhoneDiagnostic = { event ->
                CarPlayRuntimeDiagnosticSnapshot.recordPhone(
                    diagnosticContext,
                    diagnosticAttempt,
                    event,
                )
            },
            onAudioAdvertisement = { advertisement ->
                CarPlayRuntimeDiagnosticSnapshot.recordAudioAdvertisement(
                    diagnosticContext,
                    diagnosticAttempt,
                    advertisement,
                )
            },
        )
        controller = next
        CarPlayBackgroundSession.store(
            next,
            renderer,
            size.width,
            size.height,
            launchMode,
            this,
        ) { completion ->
            runOnUiThread {
                shutdown(terminateProcess = false, reason = "GeekPlay disconnect", completion = completion)
                finish()
            }
        }
        try {
            val serviceIntent = Intent(this, GeekPlaySessionService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
            next.start()
        } catch (error: RuntimeException) {
            appendLog("Connection could not start: ${error.javaClass.simpleName}")
            shutdown(false, "foreground service could not start")
            setConnectionStage("Could not start CarPlay. Return to GeekPlay and check app permissions.")
        }
    }

    private fun refreshCarPlayDarkMode(uiMode: Int, forceSync: Boolean = false) {
        val nextDarkMode = resolveCarPlayDarkMode(carPlayThemeMode, uiMode)
        if (!forceSync && nextDarkMode == darkMode) return
        darkMode = nextDarkMode
        syncAirPlayDarkMode()
    }

    private fun syncAirPlayDarkMode() {
        val session = activeAirPlaySession ?: return
        val night = darkMode
        airPlayCommandExecutor.execute {
            try {
                val sent = session.setNightMode(night)
                Log.i(
                    TAG,
                    "AirPlay dark mode=${if (night) "dark" else "light"} eventChannelReady=$sent",
                )
            } catch (error: Throwable) {
                Log.w(TAG, "Could not send AirPlay dark mode update", error)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun initializeMediaButtonSession() {
        mediaButtonSession = MediaSession(this, MEDIA_SESSION_TAG).apply {
            setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS,
            )
            setPlaybackState(CarPlayMediaSessionState.playbackState(CarPlayNowPlayingSnapshot()))
            setCallback(
                object : MediaSession.Callback() {
                    override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                        val event = mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT) as? KeyEvent
                            ?: return super.onMediaButtonEvent(mediaButtonIntent)
                        return if (
                            handleSteeringWheelKeyEvent(event, source = "media-session")
                        ) {
                            true
                        } else {
                            super.onMediaButtonEvent(mediaButtonIntent)
                        }
                    }
                },
            )
        }
    }

    private fun initializeE01CenterKeyBridge() {
        val bridge = E01CenterKeyBridge(
            context = this,
            onPlayPause = {
                dispatchSteeringWheelCommand(
                    command = SteeringWheelCommand.PLAY_PAUSE,
                    source = "e01-popview",
                    keyCode = E01CenterKeyInterpreter.CENTER_KEY_CODE,
                )
            },
            onDiagnostic = { message ->
                mainHandler.post {
                    if (!isDestroyed) appendLog(message)
                }
            },
        )
        if (bridge.start()) {
            e01CenterKeyBridge = bridge
        }
    }

    private fun updateMediaSession(
        snapshot: CarPlayNowPlayingSnapshot,
        artwork: Bitmap?,
    ) {
        mediaButtonSession?.apply {
            setMetadata(CarPlayMediaSessionState.metadata(snapshot, artwork))
            setPlaybackState(CarPlayMediaSessionState.playbackState(snapshot))
        }
    }

    private fun decodeNowPlayingArtwork(encoded: ByteArray): Bitmap? =
        try {
            CarPlayMediaSessionState.decodeArtwork(encoded)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not decode Now Playing artwork", error)
            null
        }

    @Synchronized
    private fun handleSteeringWheelKeyEvent(
        event: KeyEvent,
        source: String,
    ): Boolean {
        val mappings = AirPlayPersistence.loadSteeringWheelKeyMappings(this)
        if (!CarPlayMediaKeyMapper.handles(event.keyCode, mappings)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                appendLog(
                    "Steering key unmapped source=$source keyCode=${event.keyCode} " +
                        "name=${KeyEvent.keyCodeToString(event.keyCode)}",
                )
            }
            return false
        }
        if (!CarPlayBackgroundSession.active) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                appendLog(
                    "Steering key passed to OEM source=$source keyCode=${event.keyCode} " +
                        "reason=session-inactive",
                )
            }
            return false
        }
        val command = CarPlayMediaKeyMapper.command(
            keyCode = event.keyCode,
            action = event.action,
            repeatCount = event.repeatCount,
            mappings = mappings,
        ) ?: return true
        if (
            event.keyCode == lastSteeringKeyCode &&
            event.eventTime == lastSteeringKeyEventTime
        ) {
            return true
        }
        lastSteeringKeyCode = event.keyCode
        lastSteeringKeyEventTime = event.eventTime
        return dispatchSteeringWheelCommand(
            command = command,
            source = source,
            keyCode = event.keyCode,
        )
    }

    @Synchronized
    private fun dispatchSteeringWheelCommand(
        command: SteeringWheelCommand,
        source: String,
        keyCode: Int,
    ): Boolean {
        if (!CarPlayBackgroundSession.active) {
            appendLog(
                "Steering key passed to OEM source=$source keyCode=$keyCode " +
                    "reason=session-inactive",
            )
            return false
        }
        if (!steeringWheelCommandDeduplicator.shouldDispatch(command, source)) {
            appendLog(
                "Steering key deduplicated source=$source keyCode=$keyCode command=$command",
            )
            return true
        }
        val activeController =
            controller ?: CarPlayBackgroundSession.snapshot()?.controller
        val queued = when (command) {
            SteeringWheelCommand.PREVIOUS_TRACK,
            SteeringWheelCommand.NEXT_TRACK,
            SteeringWheelCommand.PLAY_PAUSE -> {
                CarPlayMediaKeyMapper.mediaIndex(command)?.let { mediaIndex ->
                    activeController?.sendMedia(mediaIndex)
                } == true
            }
            SteeringWheelCommand.SIRI -> activeController?.requestSiri() == true
        }
        if (!queued) {
            steeringWheelCommandDeduplicator.reset(command)
        }
        appendLog(
            "Steering key mapped source=$source keyCode=$keyCode " +
                "name=${KeyEvent.keyCodeToString(keyCode)} command=$command queued=$queued",
        )
        if (!queued) {
            Log.w(TAG, "CarPlay steering command dropped: command=$command no active event channel")
        }
        return true
    }

    private fun audioCaptureDirectory(): File? {
        if (!File(filesDir, AUDIO_CAPTURE_MARKER).isFile) return null
        return File(filesDir, AUDIO_CAPTURE_DIRECTORY)
    }

    private fun scheduleDisplaySize(width: Int, height: Int) {
        if (width <= 0 || height <= 0 || shuttingDown.get()) return
        val size = DisplaySize(width, height)
        if (size == activeDisplaySize || size == pendingDisplaySize) return
        pendingDisplaySize = size
        mainHandler.removeCallbacks(applyDisplaySize)
        mainHandler.postDelayed(applyDisplaySize, DISPLAY_CHANGE_DEBOUNCE_MILLIS)
    }

    private fun applyDisplaySize(size: DisplaySize) {
        if (shuttingDown.get() || size == activeDisplaySize) return
        val previous = activeDisplaySize
        activeDisplaySize = size
        recordDetectedMaximum(size)
        if (previous == null) {
            appendLog("Display detected: ${size.width}x${size.height}")
            maybeStartCarPlay()
        } else if (handshakeResetInProgress) {
            appendLog(
                "Display updated while handshake is reset: " +
                    "${previous.width}x${previous.height} -> ${size.width}x${size.height}",
            )
        } else {
            restartCarPlay(
                "Display changed ${previous.width}x${previous.height} -> ${size.width}x${size.height}",
            )
        }
    }

    private fun recordDetectedMaximum(size: DisplaySize) {
        val width = maxOf(maximumDetectedWidthPixels, size.width)
        val height = maxOf(maximumDetectedHeightPixels, size.height)
        if (width == maximumDetectedWidthPixels && height == maximumDetectedHeightPixels) return
        maximumDetectedWidthPixels = width
        maximumDetectedHeightPixels = height
        AirPlayPersistence.saveMaximumDetectedDisplay(this, width, height)
    }

    private fun maybeStartCarPlay() {
        val request = connectionRequest ?: return
        if (shuttingDown.get() || CarPlayBackgroundSession.active) return
        val target = activeWirelessBluetoothAddress().trim()
        if (request.targetAddress.isBlank()) request.targetAddress = target
        val launch = currentLaunchMode()
        val wirelessTargetInvalid =
            !isCarPlayRepairLaunch() &&
                (
                    !wirelessCarPlayEnabled() ||
                        !target.equals(request.targetAddress, true)
                    )
        if (request.targetAddress.isNotBlank() && request.launchMode == CarPlayLaunchMode.WIRELESS &&
            launch != CarPlayLaunchMode.WIRED &&
            wirelessTargetInvalid
        ) {
            shutdown(false, "Wireless request was disabled or its target was removed")
            return
        }
        val mode = AirPlayPersistence.loadWirelessHotspotMode(this)
        val changedRoute = launch != request.launchMode || mode != request.hotspotMode
        if (changedRoute) {
            if (launch == CarPlayLaunchMode.WIRED) {
                vpnReady = false
                request.vpnReady = false
            }
            request.launchMode = launch
            request.hotspotMode = mode
            request.configRevision++
            request.blocker = null
            request.resumeAfterCleanup = true
            CarPlayBackgroundSession.cancelRetry()
            retireConnection()
        }
        if (controller != null && request.configRevision != request.attemptedConfigRevision) {
            request.resumeAfterCleanup = true
            CarPlayBackgroundSession.cancelRetry()
            retireConnection()
        }
        if (controller != null && request.retryAt == 0L && !request.pendingManual) return
        if (request.observing) return
        request.observing = true
        val revision = request.configRevision
        val generation = request.generation
        readinessExecutor.execute {
            val observation = if (launch == CarPlayLaunchMode.WIRELESS && !isOneClickRepairTest()) {
                WirelessNetworkReadiness.observe(applicationContext, mode)
            } else WirelessNetworkObservation(true, "network-not-required")
            mainHandler.post {
                request.observing = false
                if (connectionRequest !== request || request.generation != generation ||
                    request.configRevision != revision || currentLaunchMode() != launch ||
                    AirPlayPersistence.loadWirelessHotspotMode(this) != mode) {
                    CarPlayBackgroundSession.wake()
                    return@post
                }
                request.observe(observation, missingConnectionPermissions())
                evaluateConnection(request, observation)
            }
        }
    }

    private fun missingConnectionPermissions(): List<String> {
        val wirelessRequested = currentLaunchMode() == CarPlayLaunchMode.WIRELESS
        val bluetoothAudioRequested =
            AirPlayPersistence.loadMediaAudioTransport(this) == AudioTransportMode.BLUETOOTH ||
                AirPlayPersistence.loadPhoneAudioTransport(this) == AudioTransportMode.BLUETOOTH
        if (!wirelessRequested && !bluetoothAudioRequested) return emptyList()
        val required = buildList {
            if (wirelessRequested && !isOneClickRepairTest()) {
                addAll(
                    WirelessWifiPermissions.required(
                        AirPlayPersistence.loadWirelessHotspotMode(this@CarPlayHostActivity),
                    ),
                )
            }
            if (Build.VERSION.SDK_INT >= 31 &&
                WirelessBluetoothBackendResolver.type(this@CarPlayHostActivity) == WirelessBluetoothBackendType.ANDROID_RFCOMM) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        return required.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
    }

    private fun ensureAudioTransportResolution(request: HostConnectionRequest): Boolean {
        if (audioTransportResolution != null) return true
        if (audioTransportResolutionInProgress) return false

        val requestedMedia = AirPlayPersistence.loadMediaAudioTransport(this)
        val requestedPhone = AirPlayPersistence.loadPhoneAudioTransport(this)
        val backendType = WirelessBluetoothBackendResolver.type(this)
        if (
            requestedMedia == AudioTransportMode.CARPLAY &&
            requestedPhone == AudioTransportMode.CARPLAY
        ) {
            audioTransportProbeFailure = null
            audioTransportResolution = BluetoothAudioTransportPolicy.resolve(
                requestedMedia = requestedMedia,
                requestedPhone = requestedPhone,
                preferredAddress = null,
                snapshot = BluetoothAudioProfileSnapshot(backendType),
            ).also { logAudioTransportResolution(it) }
            return true
        }

        audioTransportResolutionInProgress = true
        val probeId = ++audioTransportProbeId
        val requestGeneration = request.generation
        val preferredAddress = activeWirelessBluetoothAddress()
            .trim()
            .takeIf(String::isNotEmpty)
        readinessExecutor.execute {
            var failure: String? = null
            val snapshot = try {
                WirelessBluetoothBackendResolver.resolve(applicationContext).use { backend ->
                    backend.audioProfiles()
                }
            } catch (error: Throwable) {
                if (error is Error) throw error
                failure = error.javaClass.simpleName
                BluetoothAudioProfileSnapshot(backendType)
            }
            val resolution = BluetoothAudioTransportPolicy.resolve(
                requestedMedia = requestedMedia,
                requestedPhone = requestedPhone,
                preferredAddress = preferredAddress,
                snapshot = snapshot,
            )
            mainHandler.post {
                if (
                    probeId != audioTransportProbeId ||
                    connectionRequest !== request ||
                    request.generation != requestGeneration ||
                    shuttingDown.get()
                ) {
                    return@post
                }
                audioTransportResolutionInProgress = false
                audioTransportProbeFailure = failure
                audioTransportResolution = resolution
                logAudioTransportResolution(resolution, failure)
                maybeStartCarPlay()
            }
        }
        return false
    }

    private fun logAudioTransportResolution(
        resolution: BluetoothAudioTransportResolution,
        probeFailure: String? = null,
    ) {
        appendLog(
            "Audio transport requestedMedia=${resolution.requestedMedia.name.lowercase(Locale.US)} " +
                "requestedPhone=${resolution.requestedPhone.name.lowercase(Locale.US)} " +
                "backend=${resolution.backend.label} " +
                "target=${resolution.targetSelection.name.lowercase(Locale.US)} " +
                "profiles(media=${resolution.mediaProfileConnected}," +
                "phone=${resolution.phoneProfileConnected}) " +
                "effectiveMedia=${resolution.effectiveMedia.name.lowercase(Locale.US)} " +
                "effectivePhone=${resolution.effectivePhone.name.lowercase(Locale.US)} " +
                "fallback(media=${resolution.mediaFellBack},phone=${resolution.phoneFellBack})" +
                (probeFailure?.let { " probeFailure=$it" } ?: ""),
        )
    }

    private fun evaluateConnection(request: HostConnectionRequest, observation: WirelessNetworkObservation) {
        val missing = missingConnectionPermissions()
        val invalidConfig = request.launchMode == CarPlayLaunchMode.DISABLED ||
            request.launchMode == CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED
        if (invalidConfig || missing.isNotEmpty()) {
            val reason = if (invalidConfig) WirelessNetworkBlocker.CONFIGURATION else WirelessNetworkBlocker.PERMISSION
            if (request.blocker != reason) enterConnectionWait(reason)
            else renderConnectionWait()
            return
        }
        if (request.retryAt > 0 && request.hotspotMode == WirelessHotspotMode.WIFI_P2P &&
            request.launchMode == CarPlayLaunchMode.WIRELESS && observation.ready == false &&
            !isOneClickRepairTest()) {
            enterConnectionWait(WirelessNetworkBlocker.WIFI_DISABLED)
            return
        }
        if (request.settingsOpen) { renderConnectionWait(); return }
        if (!request.mayResume(observation, missing, request.pendingManual)) {
            request.pendingManual = false
            renderConnectionWait()
            return
        }
        if (request.retryAt > SystemClock.elapsedRealtime() && !request.pendingManual) return
        if (controller != null) {
            request.resumeAfterCleanup = true
            CarPlayBackgroundSession.cancelRetry()
            retireConnection()
        }
        if (CarPlayBackgroundSession.cleaning) {
            request.resumeAfterCleanup = true
            renderConnectionWait()
            return
        }
        val size = activeDisplaySize ?: return
        if (request.launchMode == CarPlayLaunchMode.WIRED && !vpnReady) {
            if (foreground && !awaitingVpnConsent) requestVpnConsent()
            return
        }
        if (!microphonePermissionResolved || (locationReportingEnabled && !locationPermissionAvailable)) return
        if (!ensureAudioTransportResolution(request)) return
        request.vpnReady = vpnReady
        request.microphoneResolved = microphonePermissionResolved
        request.begin(observation, missing)
        restartGeneration = request.generation
        handshakeResetInProgress = false
        reconnectScheduled = false
        setConnectionStatus(request.status)
        updateSessionNotification()
        startCarPlay(size)
    }

    private fun retryConnectionNow() {
        val request = connectionRequest ?: return
        if (controller != null && request.retryAt == 0L) return
        request.pendingManual = true
        CarPlayBackgroundSession.cancelRetry()
        reconnectScheduled = false
        maybeStartCarPlay()
    }

    private fun enterConnectionWait(reason: WirelessNetworkBlocker) {
        val request = connectionRequest ?: return
        val observation = request.lastObservation
        request.waitFor(reason, observation?.let { request.readinessKey(it, missingConnectionPermissions()) })
        if (reason == WirelessNetworkBlocker.WIFI_DISABLED || reason == WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE) {
            request.step = 1
        }
        CarPlayBackgroundSession.cancelRetry()
        reconnectScheduled = false
        retireConnection()
        renderConnectionWait()
        updateSessionNotification()
    }

    private fun retireConnection() {
        val request = connectionRequest ?: return
        restartGeneration = ++request.generation
        audioTransportProbeId += 1
        audioTransportResolutionInProgress = false
        audioTransportResolution = null
        audioTransportProbeFailure = null
        releaseNavigationAudioFocus()
        activeAirPlaySession = null
        activeScreenStreamTypes.clear()
        mediaButtonSession?.isActive = false
        controller = null
        sink = null
        CarPlayBackgroundSession.releaseResources()
    }

    private fun reconnectAfterLoss(reason: String) {
        val request = connectionRequest ?: return
        if (shuttingDown.get() || request.blocker != null || request.retryAt != 0L) return
        reconnectScheduled = true
        val activeDurationMs = if (request.lastActiveAt == 0L) 0L
            else SystemClock.elapsedRealtime() - request.lastActiveAt
        if (activeDurationMs >= STABLE_SESSION_THRESHOLD_MILLIS) {
            request.retryAttempts = 0
        }
        request.lastActiveAt = 0L
        val delayMillis =
            (RECONNECT_DELAY_MILLIS * (1L shl request.retryAttempts.coerceAtMost(4))).coerceAtMost(30_000L)
        request.retryAttempts++
        request.retryAt = SystemClock.elapsedRealtime() + delayMillis
        reconnectAttempts = request.retryAttempts
        appendLog("$reason; retrying in ${delayMillis}ms (attempt=$reconnectAttempts)")
        CarPlayBackgroundSession.scheduleRetry()
        updateSessionNotification()
    }

    /** Full-stack fallback when an AirPlay-only reconnect is unavailable. */
    private fun restartCarPlay(reason: String) {
        val request = connectionRequest ?: return
        if (shuttingDown.get()) return
        appendLog(reason)
        request.resumeAfterCleanup = true
        CarPlayBackgroundSession.cancelRetry()
        retireConnection()
        maybeStartCarPlay()
    }

    private fun showGeekPlayHome(page: String? = null) {
        if (isOneClickRepairTest()) return
        val targetPage = page ?: "settings"
        controller?.sendTouch(emptyList())
        startActivity(Intent(this, GeekPlayActivity::class.java)
            .putExtra("page", targetPage)
            .putExtra("settings_category", "CONNECTION")
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private fun openGocFirmwareManagement() {
        if (!headUnitCapabilities.gocFirmwareManagement) return
        gocFirmwareButton?.isEnabled = false
        val bluetoothAddress = AirPlayPersistence.loadWirelessBluetoothAddress(this)
        val bluetoothName = AirPlayPersistence.loadWirelessBluetoothName(this)
        shutdown(false, "Open GOC firmware repair") {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    E01GocFirmwareManager.requestTemporaryStop(applicationContext)
                    startActivity(
                        Intent(this, E01GocRepairActivity::class.java)
                            .putExtra(EXTRA_E01_GOC_REPAIR_START, true)
                            .putExtra(
                                EXTRA_E01_GOC_REPAIR_PROTOCOL,
                                E01GocRepairProtocol.CARPLAY.name,
                            )
                            .putExtra(EXTRA_E01_GOC_REPAIR_ADDRESS, bluetoothAddress)
                            .putExtra(EXTRA_E01_GOC_REPAIR_NAME, bluetoothName),
                    )
                    finish()
                }
            }
        }
    }

    private fun showGocRepair() {
        if (!headUnitCapabilities.gocFirmwareManagement) {
            showGeekPlayHome("settings")
            return
        }
        startActivity(
            Intent(this, E01GocRepairActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
    }

    private fun returnToRepairProgress() {
        if (!isOneClickRepairTest() || isFinishing || isDestroyed) return
        startActivity(
            Intent(this, E01GocRepairActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION,
                ),
        )
        overridePendingTransition(0, 0)
    }

    private fun registerIphoneDetachReceiver() {
        if (iphoneDetachReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val device = intent.usbDevice() ?: return
                if (!IphoneUsbDetachRouting.shouldReturnHome(intent.action, device.vendorId)) return
                returnToGeekPlayAfterIphoneDetach()
            }
        }
        val filter = IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receiver, filter)
        }
        iphoneDetachReceiver = receiver
    }

    private fun returnToGeekPlayAfterIphoneDetach() {
        if (shuttingDown.get()) return
        appendLog("iPhone USB detached; returning to GeekPlay")
        activeScreenStreamTypes.clear()
        showGeekPlayHome()
        CarPlayBackgroundSession.stop(this)
        finish()
    }

    private fun Intent.usbDevice(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }

    private fun openSettingsMenu() = showGeekPlayHome("settings")

    private fun shutdown(terminateProcess: Boolean, reason: String, completion: () -> Unit = {}) {
        if (shuttingDown.get()) {
            if (CarPlayBackgroundSession.cleaning) CarPlayBackgroundSession.releaseResources(completion)
            else completion()
            return
        }
        if (!CarPlayBackgroundSession.isOwner(this)) { completion(); return }
        shuttingDown.set(true)
        releaseNavigationAudioFocus()
        mediaButtonSession?.isActive = false
        restartGeneration += 1
        mainHandler.removeCallbacks(applyDisplaySize)
        mainHandler.removeCallbacks(waitingPoll)
        controller = null
        sink = null
        activeLaunchMode = null
        Log.i(TAG, "shutdown reason=$reason terminateProcess=$terminateProcess")
        CarPlayBackgroundSession.cancel(applicationContext) {
            airPlayCommandExecutor.shutdown()
            if (terminateProcess) {
                applicationContext.stopService(Intent(applicationContext, CarPlayVpnService::class.java))
            }
            Log.i(TAG, "shutdown cleanup confirmed")
            readinessExecutor.shutdown()
            completion()
            if (terminateProcess) Process.killProcess(Process.myPid())
        }
    }

    private fun attachSurface(surface: Surface) {
        sink?.setSurface(SCREEN_TYPE_MAIN, surface)
        sink?.setSurface(SCREEN_TYPE_ALT, surface)
    }

    private fun detachSurfaceAndWait(surface: Surface) {
        val mainDetached = sink?.clearSurfaceAndWait(SCREEN_TYPE_MAIN, surface) ?: true
        val alternateDetached = sink?.clearSurfaceAndWait(SCREEN_TYPE_ALT, surface) ?: true
        if (!mainDetached || !alternateDetached) {
            appendLog(
                "Surface detach timed out main=$mainDetached alternate=$alternateDetached",
            )
        }
    }

    private fun onHostTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureSequenceActive = false
                gestureTracking = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount == THREE_FINGER_COUNT && !gestureSequenceActive) {
                    gestureSequenceActive = true
                    gestureTracking = true
                    gestureStartX = pointerCentroid(event, horizontal = true)
                    gestureStartY = pointerCentroid(event, horizontal = false)
                    controller?.sendTouch(emptyList())
                    appendLog("Three-finger swipe tracking started")
                    return true
                }
            }
        }

        if (gestureSequenceActive) {
            if (!gestureTracking || event.pointerCount != THREE_FINGER_COUNT) {
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    gestureSequenceActive = false
                    gestureTracking = false
                } else if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                    gestureTracking = false
                }
                return true
            }
            if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                val deltaX = Math.abs(pointerCentroid(event, horizontal = true) - gestureStartX)
                val deltaY = pointerCentroid(event, horizontal = false) - gestureStartY
                if (
                    deltaY >= dp(THREE_FINGER_SWIPE_DISTANCE_DP) &&
                    deltaY >= deltaX * THREE_FINGER_SWIPE_DIRECTION_RATIO
                ) {
                    gestureSequenceActive = false
                    gestureTracking = false
                    openSettingsMenu()
                    return true
                }
            }
            return true
        }

        val contacts = CarPlayTouchMapper.contacts(event, view.width, view.height)
        val queued = controller?.sendTouch(contacts) ?: false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP,
            MotionEvent.ACTION_CANCEL -> Log.i(
                TAG,
                "touch action=${MotionEvent.actionToString(event.actionMasked)} " +
                    "pointers=${event.pointerCount} queued=$queued",
            )
        }
        return true
    }

    private fun pointerCentroid(event: MotionEvent, horizontal: Boolean): Float {
        var total = 0f
        for (index in 0 until event.pointerCount) {
            total += if (horizontal) event.getX(index) else event.getY(index)
        }
        return total / event.pointerCount
    }

    private fun onScreenStreamStateChanged(generation: Int, type: Int, active: Boolean) {
        runOnUiThread {
            if (!ownsGeneration(generation)) return@runOnUiThread
            if (active) {
                activeScreenStreamTypes.add(type)
            } else {
                activeScreenStreamTypes.remove(type)
            }
            updateDebugOverlays()
        }
    }

    private fun onAudioStreamStateChanged(generation: Int, type: Int, active: Boolean) {
        if (type != AUDIO_STREAM_ALTERNATE) return
        runOnUiThread {
            if (!ownsGeneration(generation)) return@runOnUiThread
            if (active) {
                val isGkui = headUnitCapabilities.isGkui
                val duckingEnabled = !isGkui &&
                    AirPlayPersistence.loadNavigationAudioDuckingEnabled(this)
                val mixingStyle = navigationMixingStyle(isGkui, duckingEnabled)
                val focusGain = mixingStyle.focusGain
                val focusResult = if (focusGain == null) {
                    abandonNavigationAudioFocus()
                    null
                } else {
                    runCatching {
                        navigationAudioFocus?.update(
                            navigationAudioStreamType,
                            focusGain,
                        ) ?: NavigationAudioFocusResult.REJECTED
                    }.onFailure {
                        Log.w(TAG, "Navigation audio focus update failed", it)
                    }.getOrDefault(NavigationAudioFocusResult.REJECTED)
                }
                val focusState = when (focusResult) {
                    NavigationAudioFocusResult.GRANTED -> "granted"
                    NavigationAudioFocusResult.REJECTED -> "not granted"
                    null -> "not requested"
                }
                appendLog(
                    "Navigation audio started stream=$navigationAudioStreamType " +
                        "mixingMode=${mixingStyle.originalMode} " +
                        "mixControl=${if (isGkui) "GKUI_SYSTEM" else "APPLICATION"} " +
                        "focusGain=${focusGain ?: "NONE"} " +
                        "focus=$focusState",
                )
            } else {
                appendLog("Navigation audio stopped")
                releaseNavigationAudioFocus()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun initializeNavigationAudioFocus() {
        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        navigationAudioFocus = NavigationAudioFocusController(
            requestFocus = { streamType, focusGain ->
                audioManager.requestAudioFocus(
                    navigationAudioFocusListener,
                    streamType,
                    focusGain.platformValue,
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            },
            abandonFocus = {
                audioManager.abandonAudioFocus(navigationAudioFocusListener)
            },
        )
    }

    private fun abandonNavigationAudioFocus() {
        runCatching { navigationAudioFocus?.deactivate() }
            .onFailure { Log.w(TAG, "Navigation audio focus release failed", it) }
    }

    private fun releaseNavigationAudioFocus() {
        abandonNavigationAudioFocus()
    }

    private fun setStatus(message: String) {
        runOnUiThread {
            setConnectionStage(message)
            appendLog(message)
        }
    }

    private fun setConnectionStage(message: String) {
        val requiresAttention =
            message.contains("failed", true) ||
                message.contains("error", true) ||
                message.contains("denied", true)
        connectionEyebrowView?.text = getString(
            if (requiresAttention) {
                R.string.connection_needs_attention
            } else {
                R.string.connection_in_progress
            },
        )
        connectionEyebrowView?.setTextColor(
            if (requiresAttention) {
                WARNING
            } else {
                ACCENT
            },
        )
        stageStatusView?.text = friendlyStage(message)
        connectionDescriptionView?.text = getString(
            if (requiresAttention) {
                R.string.connection_help_failed
            } else if (currentLaunchMode() == CarPlayLaunchMode.WIRELESS) {
                R.string.connection_help_wireless
            } else {
                R.string.connection_help_wired
            },
        )
        connectionRetryButton?.visibility =
            if (requiresAttention) View.VISIBLE else View.GONE
        gocFirmwareButton?.visibility =
            if (gocSppFailureDetected) View.VISIBLE else View.GONE
        updateConnectionSteps(failed = requiresAttention)
        updateDebugOverlays()
    }

    private fun setConnectionStatus(status: CarPlayStatus) {
        if (status !is CarPlayStatus.Failed) {
            connectionStepIndex = status.connectionStepIndex()
        }
        connectionRequest?.let { it.status = status; it.step = connectionStepIndex }
        connectionEyebrowView?.text = getString(
            if (status is CarPlayStatus.Failed) {
                R.string.connection_needs_attention
            } else {
                R.string.connection_in_progress
            },
        )
        connectionEyebrowView?.setTextColor(
            if (status is CarPlayStatus.Failed) {
                WARNING
            } else {
                ACCENT
            },
        )
        stageStatusView?.text = status.productTitle()
        connectionDescriptionView?.text = status.productDescription()
        connectionRecoveryView?.text = getString(
            if (status is CarPlayStatus.Failed) {
                R.string.connection_retry_scheduled
            } else {
                R.string.connection_automatic_recovery
            },
        )
        connectionRetryButton?.visibility =
            if (status is CarPlayStatus.Failed) View.VISIBLE else View.GONE
        gocFirmwareButton?.visibility =
            if (gocSppFailureDetected) View.VISIBLE else View.GONE
        gocFirmwareButton?.text = getString(R.string.open_goc_firmware_management)
        gocFirmwareButton?.setOnClickListener { openGocFirmwareManagement() }
        connectionCancelButton?.visibility = View.GONE
        styleRetryButton(primary = !gocSppFailureDetected)
        connectionModeView?.text = currentLaunchMode().displayName()
        updateConnectionSteps(failed = status is CarPlayStatus.Failed)
        updateDebugOverlays()
    }

    private fun renderConnectionWait() {
        val request = connectionRequest ?: return
        val cleaning = CarPlayBackgroundSession.cleaning &&
            (request.resumeAfterCleanup || request.blocker == null)
        val blocker = request.blocker
        if (!cleaning && blocker == null) return
        connectionStepIndex = request.step
        connectionEyebrowView?.text = getString(R.string.host_waiting)
        connectionEyebrowView?.setTextColor(ACCENT)
        stageStatusView?.text = getString(
            when {
                cleaning -> R.string.host_cleanup_title
                blocker == WirelessNetworkBlocker.WIFI_DISABLED -> R.string.host_wifi_title
                blocker == WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE -> R.string.host_hotspot_title
                blocker == WirelessNetworkBlocker.PERMISSION -> R.string.host_permission_title
                else -> R.string.host_configuration_title
            },
        )
        val networkWait = blocker == WirelessNetworkBlocker.WIFI_DISABLED ||
            blocker == WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE
        val destinations = if (networkWait && !request.settingsUnavailable) {
            HostNetworkSettings.candidates(this, request.hotspotMode, headUnitCapabilities.legacySoftAp)
        } else emptyList()
        val noShortcut = networkWait && destinations.isEmpty()
        val missing = missingConnectionPermissions()
        connectionDescriptionView?.text = getString(
            when {
                cleaning -> R.string.host_cleanup_help
                noShortcut && blocker == WirelessNetworkBlocker.WIFI_DISABLED -> R.string.host_wifi_manual_help
                noShortcut -> R.string.host_hotspot_manual_help
                blocker == WirelessNetworkBlocker.WIFI_DISABLED -> R.string.host_wifi_help
                blocker == WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE -> R.string.host_hotspot_help
                blocker == WirelessNetworkBlocker.PERMISSION && request.settingsUnavailable -> R.string.host_permission_manual_help
                blocker == WirelessNetworkBlocker.PERMISSION && Manifest.permission.ACCESS_FINE_LOCATION in missing -> R.string.host_location_help
                blocker == WirelessNetworkBlocker.PERMISSION -> R.string.host_nearby_help
                blocker == WirelessNetworkBlocker.UNSUPPORTED -> R.string.host_unsupported_help
                else -> R.string.host_configuration_help
            },
        )
        connectionRecoveryView?.text = getString(
            when {
                cleaning -> R.string.host_cleanup_recovery
                networkWait -> R.string.host_network_recovery
                blocker == WirelessNetworkBlocker.PERMISSION -> R.string.host_permission_recovery
                else -> R.string.host_configuration_recovery
            },
        )
        connectionModeView?.text = request.launchMode.displayName()
        val permanentlyDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            request.permissionRequested &&
            missing.any { !shouldShowRequestPermissionRationale(it) }
        val actionLabel = when {
            cleaning -> null
            networkWait -> destinations.firstOrNull()?.label
            blocker == WirelessNetworkBlocker.PERMISSION && request.settingsUnavailable -> null
            blocker == WirelessNetworkBlocker.PERMISSION ->
                if (permanentlyDenied || missing.isEmpty()) R.string.host_open_app_permissions else R.string.host_allow_permissions
            else -> R.string.wireless_settings
        }
        gocFirmwareButton?.apply {
            visibility = if (actionLabel == null) View.GONE else View.VISIBLE
            isEnabled = true
            actionLabel?.let { text = getString(it) }
            setOnClickListener {
                when {
                    networkWait -> openHostNetworkSettings(destinations)
                    blocker == WirelessNetworkBlocker.PERMISSION -> {
                        if (permanentlyDenied || missing.isEmpty()) {
                            openHostNetworkSettings(listOf(HostNetworkSettings.Destination(
                                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                    .setData(android.net.Uri.parse("package:$packageName")),
                                R.string.host_open_app_permissions,
                            )))
                        } else {
                            request.permissionRequested = true
                            connectionPermissions.launch(missing.toTypedArray())
                        }
                    }
                    else -> {
                        request.settingsOpen = true
                        request.settingsPaused = false
                        showGeekPlayHome("wireless_settings")
                    }
                }
            }
        }
        connectionRetryButton?.visibility = if (networkWait && !cleaning) View.VISIBLE else View.GONE
        styleRetryButton(primary = actionLabel == null)
        connectionCancelButton?.visibility =
            if (isOneClickRepairTest()) View.GONE else View.VISIBLE
        updateConnectionSteps(failed = false)
        updateDebugOverlays()
    }

    private fun styleRetryButton(primary: Boolean) {
        connectionRetryButton?.apply {
            setTextColor(if (primary) BG else TEXT)
            background = GradientDrawable().apply {
                setColor(if (primary) ACCENT else BORDER)
                cornerRadius = dp(8).toFloat()
            }
        }
    }

    private fun openHostNetworkSettings(destinations: List<HostNetworkSettings.Destination>) {
        val request = connectionRequest ?: return
        request.settingsOpen = true
        request.settingsPaused = false
        if (!HostNetworkSettings.open(destinations) { startActivity(it) }) {
            request.settingsOpen = false
            request.settingsUnavailable = true
            renderConnectionWait()
        }
    }

    private fun updateSessionNotification() {
        if (!CarPlayBackgroundSession.hasSession()) return
        try {
            val serviceIntent = Intent(applicationContext, GeekPlaySessionService::class.java)
            if (Build.VERSION.SDK_INT >= 26) applicationContext.startForegroundService(serviceIntent)
            else applicationContext.startService(serviceIntent)
        } catch (error: RuntimeException) {
            appendLog("Connection notification unavailable: ${error.javaClass.simpleName}")
        }
    }

    private fun showConnectionUnavailable(title: String, description: String) {
        connectionEyebrowView?.text = getString(R.string.connection_needs_attention)
        connectionEyebrowView?.setTextColor(Color.rgb(255, 196, 128))
        stageStatusView?.text = title
        connectionDescriptionView?.text = description
        connectionRecoveryView?.text = getString(R.string.connection_open_settings)
        connectionRetryButton?.visibility = View.GONE
        gocSppFailureDetected = false
        gocFirmwareButton?.visibility = View.GONE
        connectionModeView?.text = currentLaunchMode().displayName()
        updateConnectionSteps(failed = false, enabled = false)
        updateDebugOverlays()
    }

    private fun updateConnectionSteps(
        failed: Boolean,
        enabled: Boolean = true,
    ) {
        connectionStepViews.forEachIndexed { index, view ->
            val prefix = when {
                !enabled -> "○"
                failed && index == connectionStepIndex -> "!"
                index < connectionStepIndex -> "✓"
                index == connectionStepIndex -> "●"
                else -> "○"
            }
            val label = getString(
                when (index) {
                    0 -> R.string.connection_step_device
                    1 -> R.string.connection_step_network
                    2 -> R.string.connection_step_authentication
                    else -> R.string.connection_step_starting
                },
            )
            view.text = "$prefix  $label"
            view.setTextColor(
                when {
                    failed && index == connectionStepIndex -> WARNING
                    index <= connectionStepIndex && enabled -> ACCENT
                    else -> MUTED
                },
            )
        }
    }

    private fun CarPlayStatus.connectionStepIndex(): Int = when (this) {
        CarPlayStatus.DiscoveringMfi,
        CarPlayStatus.MfiReady,
        CarPlayStatus.DiscoveringIphone,
        CarPlayStatus.WaitingForIphone,
        CarPlayStatus.RequestingIphonePermission,
        CarPlayStatus.WaitingForWirelessSpp,
        CarPlayStatus.WaitingForReenumeration,
        CarPlayStatus.SelectingConfiguration -> 0
        CarPlayStatus.OpeningDataPaths,
        CarPlayStatus.AttachingNetwork -> 1
        CarPlayStatus.Pairing,
        CarPlayStatus.ConnectingControl -> 2
        CarPlayStatus.RunningControl,
        CarPlayStatus.RunningWirelessControl,
        CarPlayStatus.ControlEnded -> 3
        is CarPlayStatus.Failed -> connectionStepIndex
    }

    private fun CarPlayStatus.productTitle(): String = getString(
        when (this) {
            CarPlayStatus.DiscoveringIphone,
            CarPlayStatus.WaitingForIphone -> R.string.stage_connect_usb
            CarPlayStatus.RequestingIphonePermission -> R.string.stage_connection_permission
            CarPlayStatus.WaitingForWirelessSpp -> R.string.stage_connecting_wireless_device
            CarPlayStatus.DiscoveringMfi,
            CarPlayStatus.MfiReady -> R.string.host_getting_ready
            CarPlayStatus.WaitingForReenumeration,
            CarPlayStatus.SelectingConfiguration -> R.string.stage_connect_usb
            CarPlayStatus.Pairing,
            CarPlayStatus.ConnectingControl -> R.string.stage_authenticating_iphone
            CarPlayStatus.OpeningDataPaths,
            CarPlayStatus.AttachingNetwork -> R.string.stage_preparing_carplay_network
            CarPlayStatus.RunningControl,
            CarPlayStatus.RunningWirelessControl -> R.string.stage_opening_carplay
            CarPlayStatus.ControlEnded -> R.string.stage_connection_interrupted
            is CarPlayStatus.Failed -> R.string.stage_connection_interrupted
        },
    )

    private fun CarPlayStatus.productDescription(): String = getString(
        when (this) {
            CarPlayStatus.DiscoveringIphone,
            CarPlayStatus.WaitingForIphone -> R.string.connection_help_wired
            CarPlayStatus.WaitingForWirelessSpp -> R.string.connection_help_wireless
            CarPlayStatus.RequestingIphonePermission -> R.string.connection_help_permission
            CarPlayStatus.DiscoveringMfi,
            CarPlayStatus.MfiReady -> R.string.connection_help_preparing
            CarPlayStatus.WaitingForReenumeration,
            CarPlayStatus.SelectingConfiguration -> R.string.connection_help_wired
            CarPlayStatus.Pairing,
            CarPlayStatus.ConnectingControl -> R.string.connection_help_authentication
            CarPlayStatus.OpeningDataPaths,
            CarPlayStatus.AttachingNetwork -> R.string.connection_help_network
            CarPlayStatus.RunningControl,
            CarPlayStatus.RunningWirelessControl -> R.string.connection_help_starting
            CarPlayStatus.ControlEnded,
            is CarPlayStatus.Failed -> R.string.connection_help_failed
        },
    )

    private fun updateDebugOverlays() {
        val carPlayVisible = activeScreenStreamTypes.isNotEmpty()
        connectionPanel?.visibility = if (carPlayVisible) View.GONE else View.VISIBLE
        applyFullscreenMode()
        updateMediaMetricsOverlay()
    }

    private fun updateMediaMetricsOverlay() {
        val root = contentRoot ?: return
        if (!AirPlayPersistence.loadMediaMetricsEnabled(this)) {
            sink?.setMediaMetricsMonitor(null)
            mediaMetricsOverlay?.let(root::removeView)
            mediaMetricsOverlay = null
            mediaMetricsMonitor = null
            return
        }
        val monitor = mediaMetricsMonitor ?: MediaMetricsMonitor().also { mediaMetricsMonitor = it }
        sink?.setMediaMetricsMonitor(monitor)
        val overlay = mediaMetricsOverlay ?: MediaMetricsOverlayView(this, monitor, { fps.toFloat() }).also {
            mediaMetricsOverlay = it
            root.addView(it, mediaMetricsLayout(root.width, root.height))
        }
        overlay.visibility = if (activeScreenStreamTypes.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun mediaMetricsLayout(width: Int, height: Int): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(
            (width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) / 3,
            (height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels) / 3,
            Gravity.TOP or Gravity.START,
        )

    private fun friendlyStage(message: String): String = when {
        message.contains("Allow precise Location", true) -> getString(R.string.stage_location_permission)
        message.contains("denied", true) || message.contains("permission", true) -> getString(R.string.stage_connection_permission)
        message.contains("Failed", true) || message.contains("error", true) -> getString(R.string.stage_connection_interrupted)
        message.contains("Waiting for iPhone", true) || message.contains("Discovering iPhone", true) -> getString(R.string.stage_connect_usb)
        message.contains("reconnect", true) || message.contains("ended", true) -> getString(R.string.stage_reconnecting)
        message.contains("active", true) || message.contains("running", true) -> getString(R.string.stage_opening_carplay)
        else -> getString(R.string.host_getting_ready)
    }

    private fun appendLog(message: String) {
        val safe = DiagnosticRedactor.redact(message) ?: return
        sessionLog?.append(formattedLogLine(safe, System.currentTimeMillis()))
    }

    private fun appendFileLog(message: String) {
        sessionLog?.append(formattedLogLine(message, System.currentTimeMillis()))
    }

    private fun formattedLogLine(message: String, nowMillis: Long): String =
        "${SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(nowMillis))}  $message"

    private fun initializeSessionLog() {
        val logFile = File(File(filesDir, "logs"), "geekplay.log")
        val activeLog = SessionLogFile(logFile)
        runCatching {
            activeLog.reset(
                "GeekPlay log started " +
                    "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())} " +
                    "pid=${Process.myPid()} path=${logFile.absolutePath}",
            )
        }
        sessionLog = activeLog
    }

    private fun applyFullscreenMode() {
        applyProjectionSystemBars(
            window = window,
            hideTopBar = hideTopBar,
            hideBottomBar = hideBottomBar,
            visibleBarColor = BG,
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun CarPlayStatus.describe(): String = when (this) {
        CarPlayStatus.DiscoveringMfi -> "Preparing MFi authentication"
        CarPlayStatus.MfiReady -> "MFi authentication ready"
        CarPlayStatus.DiscoveringIphone -> "Discovering iPhone"
        CarPlayStatus.WaitingForIphone -> "Waiting for iPhone over USB"
        CarPlayStatus.RequestingIphonePermission -> "Requesting iPhone USB permission"
        CarPlayStatus.WaitingForReenumeration -> "Waiting for iPhone re-enumeration"
        CarPlayStatus.SelectingConfiguration -> "Selecting CarPlay configuration"
        CarPlayStatus.OpeningDataPaths -> "Opening USB data paths"
        CarPlayStatus.Pairing -> "Pairing with iPhone"
        CarPlayStatus.ConnectingControl -> "Connecting iAP2 control"
        CarPlayStatus.AttachingNetwork -> "Attaching NCM/AirPlay network"
        CarPlayStatus.RunningControl -> "CarPlay control running"
        CarPlayStatus.ControlEnded -> "CarPlay control window ended"
        CarPlayStatus.WaitingForWirelessSpp -> "Opening wireless SPP transport"
        CarPlayStatus.RunningWirelessControl -> "Wireless CarPlay control running"
        is CarPlayStatus.Failed -> "Failed: ${message}"
    }

    private companion object {
        const val TAG = "xcertplay-usb"
        const val SCREEN_TYPE_MAIN = 110
        const val SCREEN_TYPE_ALT = 111
        const val AUDIO_STREAM_ALTERNATE = 101
        const val MEDIA_SESSION_TAG = "GeekPlayCarPlay"
        const val DISPLAY_CHANGE_DEBOUNCE_MILLIS = 500L
        const val RECONNECT_DELAY_MILLIS = 5_000L
        const val STABLE_SESSION_THRESHOLD_MILLIS = 15_000L
        const val AUDIO_CAPTURE_MARKER = "audio-capture.enabled"
        const val AUDIO_CAPTURE_DIRECTORY = "audio-captures"
        const val PROTOCOL_TRACE_PREFIX = "TRACE "
        const val PENDING_WIFI_DIRECT_SSID = "DIRECT-GeekPlay"
        const val CARPLAY_DEFAULT_ICON_SIZE_PIXELS = 192
        const val THREE_FINGER_COUNT = 3
        const val THREE_FINGER_SWIPE_DISTANCE_DP = 72
        const val THREE_FINGER_SWIPE_DIRECTION_RATIO = 1.15f
        val NO_VIDEO_BACKGROUND = GeekPlayTheme.BACKGROUND

        // Aligned with GeekPlayActivity so the CarPlay host shares the same palette.
        val BG = GeekPlayTheme.BACKGROUND
        val SURFACE = GeekPlayTheme.SURFACE
        val BORDER = GeekPlayTheme.BORDER
        val ACCENT = GeekPlayTheme.ACCENT
        val TEXT = GeekPlayTheme.TEXT
        val MUTED = GeekPlayTheme.MUTED
        val WARNING = GeekPlayTheme.WARNING
    }

    private data class DisplaySize(val width: Int, val height: Int)
}
