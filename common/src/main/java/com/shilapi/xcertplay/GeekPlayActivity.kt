// SPDX-License-Identifier: AGPL-3.0-only
// UI copy and visual language adapted from DiAuto. See docs/THIRD_PARTY_NOTICES.md.
package com.shilapi.xcertplay

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.usb.UsbManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.location.GpsStatusFormatter
import com.shilapi.xcertplay.location.GpsStatusMonitor
import com.shilapi.xcertplay.location.GpsStatusSnapshot
import com.shilapi.xcertplay.location.GpsStatusState
import com.shilapi.xcertplay.location.GpsStatusSubscription
import com.shilapi.xcertplay.media.AudioOutputRoute
import com.shilapi.xcertplay.media.NavigationAudioRoute
import com.shilapi.xcertplay.airplay.AudioTransportMode
import com.shilapi.xcertplay.carlife.CarLifeUsbTransition
import com.shilapi.xcertplay.network.WirelessBluetoothBackendResolver
import com.shilapi.xcertplay.network.WirelessBluetoothBackendType
import com.shilapi.xcertplay.network.WirelessBluetoothDevice
import com.shilapi.xcertplay.network.hasBluetoothConnectPermission
import com.shilapi.xcertplay.orchestration.ManualHotspotValidation
import com.shilapi.xcertplay.orchestration.ManualHotspotValidationIssue
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier
import com.shilapi.xcertplay.transport.UsbProjectionTarget
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import com.shilapi.xcertplay.system.E01GocFirmwareSnapshot
import com.shilapi.xcertplay.system.E01GocOperationResult
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver
import com.shilapi.xcertplay.update.AppUpdateCheckResult
import com.shilapi.xcertplay.update.AppUpdateDecision
import com.shilapi.xcertplay.update.AppUpdateDownloadResult
import com.shilapi.xcertplay.update.AppUpdateFailureKind
import com.shilapi.xcertplay.update.AppUpdateInstallAction
import com.shilapi.xcertplay.update.AppUpdateManager
import com.shilapi.xcertplay.update.AppUpdateRelease
import com.shilapi.xcertplay.update.EmbeddedReleaseNotesStore
import com.shilapi.xcertplay.vehicle.E01DaytimeRunningLightController
import com.shilapi.xcertplay.vehicle.E01DaytimeRunningLightSnapshot
import com.shilapi.xcertplay.vehicle.E01DaytimeRunningLightState
import com.shilapi.xcertplay.vehicle.E01DaytimeRunningLightUpdateStatus
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin

internal fun settingsNavigationWidthDp(screenWidthDp: Int): Int =
    (screenWidthDp * 16 / 100).coerceIn(
        minimumValue = 176,
        maximumValue = 288,
    )

/** DiAuto's visual language, with a connection flow for an independent CarPlay receiver. */
class GeekPlayActivity : ComponentActivity() {
    private enum class SettingsCategory {
        CONNECTION,
        DRIVING,
        DISPLAY,
        AUDIO,
        SYSTEM,
    }

    private enum class SystemBarsMode(
        val hideTopBar: Boolean,
        val hideBottomBar: Boolean,
        val labelResource: Int,
    ) {
        HIDE_BOTH(true, true, R.string.system_bars_hide_both),
        SHOW_TOP(false, true, R.string.system_bars_show_top),
        SHOW_BOTTOM(true, false, R.string.system_bars_show_bottom),
        SHOW_BOTH(false, false, R.string.system_bars_show_both),
        ;

        companion object {
            fun fromPreferences(hideTopBar: Boolean, hideBottomBar: Boolean): SystemBarsMode =
                entries.first {
                    it.hideTopBar == hideTopBar && it.hideBottomBar == hideBottomBar
                }
        }
    }

    private enum class AutomaticLookupState {
        IDLE,
        LOADING,
        READY,
        FAILED,
    }

    private enum class SoftwareUpdateState {
        IDLE,
        CHECKING,
        UP_TO_DATE,
        AVAILABLE,
        UNSUPPORTED,
        DOWNLOADING,
        READY_TO_INSTALL,
        PERMISSION_REQUIRED,
        FAILED,
    }

    private data class RememberedWirelessDeviceRow(
        val address: String,
        val name: String,
    )

    private val handler = Handler(Looper.getMainLooper())
    private var page = "settings"
    private var settingsCategory = SettingsCategory.CONNECTION
    private var iphoneLookupState = AutomaticLookupState.IDLE
    private var hotspotLookupState = AutomaticLookupState.IDLE
    private var connectedIphoneCandidates: List<WirelessBluetoothDevice> = emptyList()
    private var selectedWirelessCandidateAddress: String? = null
    private var selectedWirelessCarLifeCandidateAddress: String? = null
    private var iphoneLookupGeneration = 0
    private var wirelessBluetoothReceiverRegistered = false
    private var bluetoothPermissionContinuation = WirelessPermissionContinuation.NONE
    private var wifiPermissionContinuation = WirelessPermissionContinuation.NONE
    private var setupError: String? = null
    private var lastConnectionUiFingerprint: String? = null
    private var initialLaunch = true
    private var exportInProgress = false
    private var exportButton: Button? = null
    private var headUnitInfoSnapshot: HeadUnitInfoSnapshot? = null
    private var headUnitInfoLoading = false
    private var headUnitInfoFailed = false
    private var microphoneHealthSnapshot: MicrophoneHealthSnapshot? = null
    private var microphoneHealthRunning = false
    private var microphoneHealthFailed = false
    private var microphoneHealthPendingPermission = false
    private var gocFirmwareSnapshot: E01GocFirmwareSnapshot? = null
    private var gocFirmwareLoading = false
    private var gocFirmwareOperationInProgress = false
    private var gocFirmwareOperationDetail: String? = null
    private var gocFirmwareOperationFailed = false
    private var daytimeRunningLightSnapshot: E01DaytimeRunningLightSnapshot? = null
    private var daytimeRunningLightProbeCompleted = false
    private var daytimeRunningLightReadInProgress = false
    private var daytimeRunningLightUpdateInProgress = false
    private var locationReportingSwitch: Switch? = null
    private var gpsStatusView: TextView? = null
    private var gpsStatusSubscription: GpsStatusSubscription? = null
    private var navigationTestTrack: AudioTrack? = null
    private var audioChannelPreview: AudioChannelPreview? = null
    private var safeAreaEditorActive = false
    private var navigationTestFocus: NavigationAudioFocusController? = null
    private var softwareUpdateState = SoftwareUpdateState.IDLE
    private var softwareUpdateRelease: AppUpdateRelease? = null
    private var softwareUpdateApk: File? = null
    private var softwareUpdateFailure: AppUpdateFailureKind? = null
    private var softwareUpdateProgress = 0
    private var softwareUpdateGeneration = 0
    private val headUnitCapabilities by lazy {
        HeadUnitCapabilityResolver.read(applicationContext)
    }
    private val appUpdateManager by lazy {
        AppUpdateManager(applicationContext)
    }
    private val installedReleaseNotes by lazy {
        EmbeddedReleaseNotesStore.load(
            context = applicationContext,
            versionName = version(),
            preferredLanguage = when (AirPlayPersistence.loadAppLanguage(this)) {
                AppLanguage.SIMPLIFIED_CHINESE -> "zh-CN"
                AppLanguage.ENGLISH -> "en"
            },
        )
    }
    private val daytimeRunningLightController by lazy {
        E01DaytimeRunningLightController()
    }
    private val stopNavigationTest = Runnable { stopNavigationAudioTest() }
    private val navigationTestFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS ||
            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) {
            handler.post { stopNavigationAudioTest() }
        }
    }
    private val wirelessBluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!WirelessBluetoothConnectionBroadcasts.isKnownAction(intent.action)) return
            scheduleWirelessCandidateRefresh()
        }
    }
    private val refreshWirelessCandidates = Runnable {
        if (
            page == PAGE_WIRELESS_SETTINGS ||
            (page == "settings" && settingsCategory == SettingsCategory.CONNECTION)
        ) {
            iphoneLookupGeneration += 1
            iphoneLookupState = AutomaticLookupState.IDLE
            connectedIphoneCandidates = emptyList()
            render()
        }
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        connect()
    }
    private val bluetoothPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val continuation = bluetoothPermissionContinuation
            bluetoothPermissionContinuation = WirelessPermissionContinuation.NONE
            iphoneLookupGeneration += 1
            iphoneLookupState = AutomaticLookupState.IDLE
            connectedIphoneCandidates = emptyList()
            if (!continuation.resume(granted, ::connect, ::openWirelessCarLife)) render()
        }
    private val wirelessWifiPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            val continuation = wifiPermissionContinuation
            wifiPermissionContinuation = WirelessPermissionContinuation.NONE
            val mode = when (continuation) {
                WirelessPermissionContinuation.CARPLAY ->
                    AirPlayPersistence.loadWirelessHotspotMode(this)
                WirelessPermissionContinuation.CARLIFE ->
                    AirPlayPersistence.loadWirelessCarLifeNetworkMode(this)
                WirelessPermissionContinuation.NONE -> null
            }
            val granted = mode != null && WirelessWifiPermissions.hasRequired(this, mode)
            if (!continuation.resume(granted, ::connect, ::openWirelessCarLife)) {
                render()
                if (continuation != WirelessPermissionContinuation.NONE && !granted) {
                    toast(getString(R.string.wifi_direct_permission_required))
                }
            }
        }
    private val locationPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (!hasFineLocationPermission()) {
                AirPlayPersistence.saveLocationReportingEnabled(this, false)
                locationReportingSwitch?.isChecked = false
            }
            GpsStatusMonitor.refresh(this)
        }
    private val microphoneDiagnosticPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (!microphoneHealthPendingPermission) return@registerForActivityResult
            microphoneHealthPendingPermission = false
            startMicrophoneHealthCheck()
        }
    private val tick = object : Runnable {
        override fun run() { refreshStatus(); handler.postDelayed(this, 1000) }
    }
    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) exportDiagnostics(uri)
    }
    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            imageCrop.launch(
                Intent(this, ImageCropActivity::class.java)
                    .setData(uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }
    }
    private val imageCrop =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) render()
        }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AirPlayPersistence.loadAppLanguage(newBase).wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showSystemStatusBar()
        setupError = runCatching { GeekPlayBootstrap.ensure(this) }.exceptionOrNull()?.let {
            getString(R.string.setup_error)
        }
        E01GocFirmwareManager.clearStateIfUnsupported(this)
        page = savedInstanceState?.getString("page") ?: intent.getStringExtra("page") ?: "settings"
        settingsCategory = savedInstanceState
            ?.getString(STATE_SETTINGS_CATEGORY)
            ?.let(::restoreSettingsCategory)
            ?: intent.getStringExtra(STATE_SETTINGS_CATEGORY)?.let(::restoreSettingsCategory)
            ?: SettingsCategory.CONNECTION
        selectedWirelessCandidateAddress = savedInstanceState
            ?.getString(STATE_SELECTED_WIRELESS_ADDRESS)
            ?: AirPlayPersistence.loadWirelessBluetoothAddress(this).takeIf { it.isNotBlank() }
        selectedWirelessCarLifeCandidateAddress = savedInstanceState
            ?.getString(STATE_SELECTED_WIRELESS_CARLIFE_ADDRESS)
            ?: AirPlayPersistence.loadWirelessCarLifeBluetoothAddress(this)
                .takeIf { it.isNotBlank() }
        render()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (safeAreaEditorActive) {
                    safeAreaEditorActive = false
                    render()
                } else if (page == "about") {
                    page = "settings"
                    settingsCategory = SettingsCategory.SYSTEM
                    render()
                } else if (settingsCategoryForSubpage(page) != null) {
                    settingsCategory = requireNotNull(settingsCategoryForSubpage(page))
                    page = "settings"
                    render()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent)
        page = intent.getStringExtra("page") ?: "settings"
        intent.getStringExtra(STATE_SETTINGS_CATEGORY)?.let(::restoreSettingsCategory)?.let {
            settingsCategory = it
        }
        render()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", page)
        outState.putString(STATE_SETTINGS_CATEGORY, settingsCategory.name)
        selectedWirelessCandidateAddress?.let {
            outState.putString(STATE_SELECTED_WIRELESS_ADDRESS, it)
        }
        selectedWirelessCarLifeCandidateAddress?.let {
            outState.putString(STATE_SELECTED_WIRELESS_CARLIFE_ADDRESS, it)
        }
        super.onSaveInstanceState(outState)
    }

    private fun restoreSettingsCategory(saved: String): SettingsCategory? =
        SettingsCategory.entries.firstOrNull { it.name == saved }

    private fun settingsCategoryForSubpage(targetPage: String): SettingsCategory? =
        when (targetPage) {
            PAGE_WIRELESS_SETTINGS -> SettingsCategory.CONNECTION
            PAGE_DISPLAY_CALIBRATION -> SettingsCategory.DISPLAY
            PAGE_ADVANCED_AUDIO -> SettingsCategory.AUDIO
            PAGE_CARPLAY_IDENTITY,
            PAGE_DIAGNOSTICS_MAINTENANCE,
            PAGE_HEAD_UNIT_INFO,
            -> SettingsCategory.SYSTEM
            else -> null
        }

    private fun isWideSettingsPage(): Boolean =
        page == "settings" || settingsCategoryForSubpage(page) != null

    private fun isDiagnosticsMaintenancePage(): Boolean =
        page == PAGE_DIAGNOSTICS_MAINTENANCE

    private fun isDrivingSettingsPage(): Boolean =
        page == "settings" && settingsCategory == SettingsCategory.DRIVING

    override fun onConfigurationChanged(newConfig: Configuration) { super.onConfigurationChanged(newConfig); render() }
    override fun onResume() {
        super.onResume()
        showSystemStatusBar()
        if (
            headUnitCapabilities.gocFirmwareManagement &&
            E01GocFirmwareManager.repairProgress(applicationContext).reconnectPending &&
            !hasProjectionSession()
        ) {
            startActivity(Intent(this, E01GocRepairActivity::class.java))
            return
        }
        registerWirelessBluetoothReceiver()
        handler.removeCallbacks(tick)
        handler.post(tick)
        if (page == PAGE_HEAD_UNIT_INFO) {
            startGpsStatusUpdates()
            GpsStatusMonitor.refresh(this)
        }
        if (isDrivingSettingsPage()) {
            refreshDaytimeRunningLight(force = true)
        }
        if (headUnitCapabilities.gocFirmwareManagement && isDiagnosticsMaintenancePage()) {
            gocFirmwareSnapshot = null
            refreshGocFirmwareInfo()
        }
        if (
            softwareUpdateState == SoftwareUpdateState.PERMISSION_REQUIRED &&
            (
                Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                    packageManager.canRequestPackageInstalls()
                )
        ) {
            softwareUpdateState = SoftwareUpdateState.READY_TO_INSTALL
            if (page == "settings" && settingsCategory == SettingsCategory.SYSTEM) {
                render()
            }
        }
        if (initialLaunch) {
            initialLaunch = false
            if (
                !hasProjectionSession() &&
                intent.getStringExtra("page") == null
            ) {
                when {
                    shouldAutoStartWirelessCarLife() ->
                        handler.post(::openWirelessCarLife)
                    setupError == null && GeekPlayPreferences.autoConnect(this) ->
                        handler.post(::connect)
                }
            }
        }
    }
    override fun onPause() {
        handler.removeCallbacks(tick)
        handler.removeCallbacks(refreshWirelessCandidates)
        stopGpsStatusUpdates()
        stopNavigationAudioTest()
        stopAudioChannelPreview()
        unregisterWirelessBluetoothReceiver()
        super.onPause()
    }

    override fun onDestroy() {
        softwareUpdateGeneration += 1
        super.onDestroy()
    }

    private fun showSystemStatusBar() {
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            show(WindowInsetsCompat.Type.statusBars())
        }
    }

    private fun render() {
        stopGpsStatusUpdates()
        lastConnectionUiFingerprint = null
        locationReportingSwitch = null
        gpsStatusView = null
        exportButton = null
        if (isWideSettingsPage()) {
            settingsCategoryForSubpage(page)?.let { settingsCategory = it }
            setContentView(buildWideSettingsScreen())
            refreshStatus()
            if (page == PAGE_HEAD_UNIT_INFO && headUnitInfoSnapshot == null &&
                !headUnitInfoLoading && !headUnitInfoFailed
            ) {
                refreshHeadUnitInfo()
            }
            if (headUnitCapabilities.gocFirmwareManagement &&
                isDiagnosticsMaintenancePage() && gocFirmwareSnapshot == null &&
                !gocFirmwareLoading
            ) {
                refreshGocFirmwareInfo()
            }
            if (isDrivingSettingsPage() && headUnitCapabilities.isGkui &&
                !daytimeRunningLightProbeCompleted && !daytimeRunningLightReadInProgress
            ) {
                refreshDaytimeRunningLight()
            }
            return
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; clipToPadding = false }
        val content = column().apply { setPadding(dp(32), dp(24), dp(32), dp(32)) }
        scroll.addView(content)
        when (page) {
            "about" -> about(content)
            else -> {
                page = "settings"
                setContentView(buildWideSettingsScreen())
                refreshStatus()
                return
            }
        }
        setContentView(scroll)
        refreshStatus()
    }

    private fun buildWideSettingsScreen(): View {
        val root = column().apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(BG)
        }

        val body = row()
        val navigation = column().apply {
            setPadding(dp(12), dp(16), dp(12), dp(16))
            setBackgroundColor(SURFACE)
        }
        val categoryNavigation = column()
        listOf(
            SettingsCategory.CONNECTION to R.string.settings_category_carplay,
            SettingsCategory.DRIVING to R.string.settings_category_advanced,
            SettingsCategory.DISPLAY to R.string.settings_category_display,
            SettingsCategory.AUDIO to R.string.settings_category_audio,
            SettingsCategory.SYSTEM to R.string.settings_category_diagnostics,
        ).forEach { (category, title) ->
            categoryNavigation.addView(
                settingsNavigationItem(getString(title), category),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(SETTINGS_NAVIGATION_ITEM_HEIGHT_DP),
                ).apply { bottomMargin = dp(6) },
            )
        }
        navigation.addView(
            categoryNavigation,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ),
        )
        if (page != "settings") {
            navigation.addView(
                button(getString(R.string.back), false) {
                    settingsCategoryForSubpage(page)?.let { settingsCategory = it }
                    page = "settings"
                    render()
                }.apply {
                    isEnabled = !gocFirmwareOperationBlocksNavigation()
                    alpha = if (isEnabled) 1f else 0.52f
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(56),
                ).apply { topMargin = dp(8) },
            )
        }

        val workspaceContent = column().apply { setPadding(dp(40), dp(24), dp(56), dp(32)) }
        when (page) {
            PAGE_HEAD_UNIT_INFO -> buildHeadUnitInfo(workspaceContent)
            PAGE_WIRELESS_SETTINGS -> buildWideWirelessSettings(workspaceContent)
            PAGE_DISPLAY_CALIBRATION -> buildWideDisplayCalibrationSettings(workspaceContent)
            PAGE_ADVANCED_AUDIO -> buildWideAdvancedAudioSettings(workspaceContent)
            PAGE_CARPLAY_IDENTITY -> buildWideCarPlayIdentitySettings(workspaceContent)
            PAGE_DIAGNOSTICS_MAINTENANCE ->
                buildWideDiagnosticsMaintenanceSettings(workspaceContent)
            else -> buildWideSettingsCategory(workspaceContent)
        }
        val workspace: View = if (
            page == "settings" &&
            settingsCategory == SettingsCategory.CONNECTION &&
            resources.configuration.screenWidthDp >= COMPACT_CONNECTION_BREAKPOINT_DP
        ) {
            FrameLayout(this).apply {
                addView(
                    workspaceContent,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
        } else {
            ScrollView(this).apply {
                isFillViewport = true
                clipToPadding = false
                addView(workspaceContent)
            }
        }

        body.addView(
            navigation,
            LinearLayout.LayoutParams(
                dp(settingsNavigationWidthDp(resources.configuration.screenWidthDp)),
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        body.addView(
            workspace,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f),
        )
        root.addView(
            body,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        return root
    }

    private fun settingsNavigationItem(
        title: String,
        category: SettingsCategory,
    ): View = TextView(this).apply {
        val selected = settingsCategory == category
        text = title
        textSize = 17f
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), 0, dp(12), 0)
        setTextColor(if (selected) ACCENT else MUTED)
        typeface = Typeface.create(
            if (selected) "sans-serif-medium" else "sans-serif",
            Typeface.NORMAL,
        )
        val marker = GradientDrawable().apply {
            setColor(if (selected) ACCENT else Color.TRANSPARENT)
            cornerRadius = dp(2).toFloat()
            setBounds(0, 0, dp(4), dp(28))
        }
        setCompoundDrawables(marker, null, null, null)
        compoundDrawablePadding = dp(10)
        background = GradientDrawable().apply {
            setColor(if (selected) BG else Color.TRANSPARENT)
            cornerRadius = dp(6).toFloat()
        }
        contentDescription = title
        isEnabled = !gocFirmwareOperationBlocksNavigation()
        alpha = if (isEnabled) 1f else 0.52f
        isClickable = isEnabled
        isFocusable = true
        setOnClickListener {
            if (gocFirmwareOperationBlocksNavigation()) return@setOnClickListener
            if (settingsCategory != category || page != "settings") {
                settingsCategory = category
                page = "settings"
                render()
            }
        }
    }

    private fun buildWideSettingsCategory(parent: LinearLayout) {
        when (settingsCategory) {
            SettingsCategory.CONNECTION -> buildWideConnectionSettings(parent)
            SettingsCategory.DRIVING -> buildWideDrivingSettings(parent)
            SettingsCategory.DISPLAY -> buildWideDisplaySettings(parent)
            SettingsCategory.AUDIO -> buildWideAudioSettings(parent)
            SettingsCategory.SYSTEM -> buildWideSystemSettings(parent)
        }
    }

    private fun buildWideConnectionSettings(parent: LinearLayout) {
        val wirelessBackend = WirelessBluetoothBackendResolver.type(this)
        val wirelessCarPlayAvailable =
            wirelessBackend != WirelessBluetoothBackendType.UNAVAILABLE
        val wirelessPermissionGranted =
            wirelessBackend != WirelessBluetoothBackendType.ANDROID_RFCOMM ||
                hasBluetoothConnectPermission(this)
        val protocolMode = AirPlayPersistence.loadProjectionProtocolMode(this)
        val wiredEnabled = AirPlayPersistence.loadWiredEnabled(this)
        val wiredMode = AirPlayPersistence.loadEffectiveWiredProjectionMode(this)
        val wirelessEnabled = AirPlayPersistence.loadWirelessEnabled(this)
        val wirelessProjectionMode =
            AirPlayPersistence.loadEffectiveWirelessProjectionMode(this)
        val wirelessCarLifeNetworkMode =
            AirPlayPersistence.loadWirelessCarLifeNetworkMode(this)
        val wirelessCarLifeP2pAvailable = wirelessCarPlayAvailable
        val wiredTarget = wiredProjectionTarget()
        val wiredAttached = wiredTarget != UsbProjectionTarget.NONE
        if (wirelessEnabled) {
            when (wirelessProjectionMode) {
                WirelessProjectionMode.CARPLAY -> if (
                    wirelessCarPlayAvailable &&
                    wirelessPermissionGranted
                ) {
                    startWirelessLookupsIfNeeded(
                        AirPlayPersistence.loadWirelessHotspotMode(this),
                    )
                }
                WirelessProjectionMode.CARLIFE -> if (
                    wirelessCarLifeNetworkMode == WirelessHotspotMode.WIFI_P2P &&
                    wirelessCarLifeP2pAvailable
                ) {
                    startWirelessLookupsIfNeeded(WirelessHotspotMode.WIFI_P2P)
                }
            }
        }
        val session = CarPlayBackgroundSession.snapshot()
        val carLifeRequest = CarLifeBackgroundSession.request
        val hasSession = hasProjectionSession()
        val wiredOwnsSession =
            session?.launchMode == CarPlayLaunchMode.WIRED ||
                carLifeRequest?.transport == com.shilapi.xcertplay.carlife.CarLifeTransport.USB_AOA
        val wirelessOwnsSession =
            session?.launchMode == CarPlayLaunchMode.WIRELESS ||
                carLifeRequest?.transport in setOf(
                    com.shilapi.xcertplay.carlife.CarLifeTransport.WIFI_HOTSPOT,
                    com.shilapi.xcertplay.carlife.CarLifeTransport.WIFI_DIRECT,
                )
        val activeSession = CarPlayBackgroundSession.active || CarLifeBackgroundSession.active
        val compactLayout =
            resources.configuration.screenWidthDp < COMPACT_CONNECTION_BREAKPOINT_DP

        val columns = if (compactLayout) {
            column()
        } else {
            row().apply { gravity = Gravity.FILL_VERTICAL }
        }
        val wired = column().apply {
            setPadding(dp(8), dp(8), dp(if (compactLayout) 8 else 28), dp(8))
        }
        connectionMethodHeader(
            wired,
            title = getString(
                when (protocolMode) {
                    ProjectionProtocolMode.CARPLAY_ONLY -> R.string.wired_carplay_title
                    ProjectionProtocolMode.CARLIFE_ONLY -> R.string.wired_carlife_title
                    ProjectionProtocolMode.BOTH -> R.string.wired_projection_title
                },
            ),
            enabled = wiredEnabled,
        ) { enabled ->
            AirPlayPersistence.saveWiredEnabled(this, enabled)
            render()
        }
        if (protocolMode == ProjectionProtocolMode.BOTH) {
            wiredProjectionModeSelectorCompact(
                parent = wired,
                currentMode = wiredMode,
                enabled =
                    wiredEnabled &&
                        !hasSession,
            )
        }
        val wiredStatus = when {
            !wiredEnabled -> R.string.common_disabled
            wiredOwnsSession && activeSession ->
                if (carLifeRequest != null) {
                    R.string.status_carlife_connected
                } else {
                    R.string.status_carplay_connected
                }
            wiredOwnsSession ->
                if (carLifeRequest != null) {
                    R.string.status_connecting_carlife
                } else {
                    R.string.status_connecting_iphone
                }
            hasSession -> R.string.connection_in_use
            wiredTarget == UsbProjectionTarget.CARPLAY -> R.string.wired_iphone_detected
            wiredTarget == UsbProjectionTarget.CARLIFE ->
                R.string.wired_carlife_phone_detected
            else -> when (wiredMode) {
                WiredProjectionMode.BOTH -> R.string.wired_waiting_for_iphone
                WiredProjectionMode.CARPLAY_ONLY -> R.string.wired_waiting_for_carplay
                WiredProjectionMode.CARLIFE_ONLY -> R.string.wired_waiting_for_carlife
            }
        }
        wired.addView(
            centeredConnectionStatus(
                getString(wiredStatus),
                if (wiredEnabled && !hasSession && !wiredAttached) {
                    getString(R.string.wired_connect_instruction)
                } else {
                    null
                },
                emphasized = wiredOwnsSession,
            ),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ),
        )
        when {
            wiredOwnsSession -> connectionSessionActions(wired)
            wiredEnabled && !hasSession && wiredAttached -> wired.addView(
                button(getString(R.string.common_connect), true, ::connect)
                    .apply {
                        isEnabled = setupError == null
                        alpha = if (isEnabled) 1f else 0.52f
                    },
                matchButton(0, 60),
            )
        }

        val wireless = column().apply {
            setPadding(dp(if (compactLayout) 8 else 28), dp(8), dp(8), dp(8))
        }
        connectionMethodHeader(
            wireless,
            title = getString(
                when (protocolMode) {
                    ProjectionProtocolMode.CARPLAY_ONLY -> R.string.wireless_carplay_title
                    ProjectionProtocolMode.CARLIFE_ONLY -> R.string.wireless_carlife_title
                    ProjectionProtocolMode.BOTH -> R.string.wireless_projection_title
                },
            ),
            enabled = wirelessEnabled,
            available =
                protocolMode != ProjectionProtocolMode.CARPLAY_ONLY ||
                    wirelessCarPlayAvailable,
            settingsAction = if (
                wirelessProjectionMode == WirelessProjectionMode.CARPLAY ||
                (
                    wirelessProjectionMode == WirelessProjectionMode.CARLIFE &&
                        wirelessCarLifeNetworkMode == WirelessHotspotMode.WIFI_P2P
                    )
            ) {
                {
                    page = PAGE_WIRELESS_SETTINGS
                    render()
                }
            } else {
                null
            },
        ) { enabled ->
            AirPlayPersistence.saveWirelessEnabled(this, enabled)
            when {
                !enabled -> render()
                wirelessProjectionMode == WirelessProjectionMode.CARLIFE &&
                    wirelessCarLifeNetworkMode ==
                    WirelessHotspotMode.HEAD_UNIT_HOTSPOT &&
                    headUnitCapabilities.legacySoftAp ->
                    openWirelessCarLife()
                !wirelessPermissionGranted ->
                    requestBluetoothConnectPermission(WirelessPermissionContinuation.NONE)
                else -> render()
            }
        }
        if (protocolMode == ProjectionProtocolMode.BOTH) {
            wirelessProjectionModeSelectorCompact(
                parent = wireless,
                currentMode = wirelessProjectionMode,
                enabled = !hasSession,
            )
        }
        when (wirelessProjectionMode) {
            WirelessProjectionMode.CARPLAY -> {
                if (wirelessCarPlayAvailable) {
                    wirelessModeSelectorCompact(
                        wireless,
                        AirPlayPersistence.loadWirelessHotspotMode(this),
                        enabled = !hasSession && wirelessEnabled,
                        onSelected = { mode ->
                            selectWirelessHotspotMode(mode, enabled = true)
                        },
                    )
                }
                val selectedDevice = selectedWirelessCandidate()
                val wirelessStatus = when {
                    !wirelessCarPlayAvailable ->
                        getString(R.string.wireless_bluetooth_unavailable)
                    !wirelessEnabled -> getString(R.string.common_disabled)
                    !wirelessPermissionGranted ->
                        getString(R.string.stage_connection_permission)
                    wirelessOwnsSession && activeSession ->
                        getString(R.string.status_carplay_connected)
                    wirelessOwnsSession -> getString(R.string.status_connecting_iphone)
                    hasSession -> getString(R.string.connection_in_use)
                    iphoneLookupState == AutomaticLookupState.IDLE ||
                        iphoneLookupState == AutomaticLookupState.LOADING ->
                        getString(R.string.paired_iphone_detecting)
                    iphoneLookupState == AutomaticLookupState.FAILED ->
                        getString(R.string.paired_iphone_lookup_failed)
                    selectedDevice != null -> selectedDevice.name.ifBlank {
                        getString(R.string.unnamed_iphone)
                    }
                    connectedIphoneCandidates.size > 1 ->
                        getString(R.string.select_iphone_to_connect)
                    else -> getString(R.string.connect_iphone_to_vehicle_bluetooth)
                }
                val wirelessHint = if (
                    wirelessCarPlayAvailable &&
                    wirelessPermissionGranted &&
                    wirelessEnabled &&
                    !hasSession &&
                    selectedDevice == null &&
                    connectedIphoneCandidates.isEmpty() &&
                    iphoneLookupState == AutomaticLookupState.READY
                ) {
                    getString(R.string.bluetooth_connection_required)
                } else {
                    null
                }
                wireless.addView(
                    centeredConnectionStatus(
                        wirelessStatus,
                        wirelessHint,
                        emphasized = wirelessOwnsSession,
                    ),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1f,
                    ),
                )
                when {
                    wirelessOwnsSession -> connectionSessionActions(wireless)
                    wirelessCarPlayAvailable && wirelessEnabled &&
                        !wirelessPermissionGranted ->
                        wireless.addView(
                            button(getString(R.string.grant_bluetooth_permission), true) {
                                requestBluetoothConnectPermission(
                                    WirelessPermissionContinuation.NONE,
                                )
                            },
                            matchButton(0, 60),
                        )
                    wirelessCarPlayAvailable && wirelessEnabled && !hasSession &&
                        connectedIphoneCandidates.size > 1 -> {
                        wireless.addView(
                            button(getString(R.string.choose_iphone), false) {
                                showWirelessDevicePicker()
                            },
                            matchButton(0, 56),
                        )
                        addWirelessConnectAction(wireless, selectedDevice, topMargin = 10)
                    }
                    wirelessCarPlayAvailable && wirelessEnabled && !hasSession ->
                        addWirelessConnectAction(wireless, selectedDevice)
                }
            }
            WirelessProjectionMode.CARLIFE -> {
                wirelessModeSelectorCompact(
                    wireless,
                    wirelessCarLifeNetworkMode,
                    enabled = !hasSession && wirelessEnabled,
                    onSelected = ::selectWirelessCarLifeNetworkMode,
                )
                when (wirelessCarLifeNetworkMode) {
                    WirelessHotspotMode.HEAD_UNIT_HOTSPOT ->
                        buildWirelessCarLifeHotspot(
                            parent = wireless,
                            wirelessEnabled = wirelessEnabled,
                            connectionInUse = hasSession,
                            ownsSession =
                                carLifeRequest?.transport ==
                                    com.shilapi.xcertplay.carlife.CarLifeTransport.WIFI_HOTSPOT,
                        )
                    WirelessHotspotMode.WIFI_P2P ->
                        buildWirelessCarLifeP2p(
                            parent = wireless,
                            wirelessEnabled = wirelessEnabled,
                            connectionInUse = hasSession,
                            ownsSession =
                                carLifeRequest?.transport ==
                                    com.shilapi.xcertplay.carlife.CarLifeTransport.WIFI_DIRECT,
                            available = wirelessCarLifeP2pAvailable,
                            permissionGranted = wirelessPermissionGranted,
                        )
                }
            }
        }

        if (compactLayout) {
            columns.addView(
                wired,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(COMPACT_CONNECTION_PANEL_HEIGHT_DP),
                ),
            )
            columns.addView(
                divider(),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(1),
                ).apply {
                    topMargin = dp(12)
                    bottomMargin = dp(12)
                },
            )
            columns.addView(
                wireless,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(COMPACT_CONNECTION_PANEL_HEIGHT_DP),
                ),
            )
            parent.addView(
                columns,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        } else {
            columns.addView(
                wired,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.44f),
            )
            columns.addView(
                divider(),
                LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT),
            )
            columns.addView(
                wireless,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.56f),
            )
            parent.addView(
                columns,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ),
            )
        }
    }

    private fun connectionMethodHeader(
        parent: LinearLayout,
        title: String,
        enabled: Boolean,
        available: Boolean = true,
        settingsAction: (() -> Unit)? = null,
        onChanged: (Boolean) -> Unit,
    ) {
        parent.addView(
            row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    label(title, 22, if (available) TEXT else MUTED, true),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                settingsAction?.let { openSettings ->
                    addView(
                        ImageButton(this@GeekPlayActivity).apply {
                            setImageResource(R.drawable.ic_settings)
                            imageTintList = ColorStateList.valueOf(TEXT)
                            contentDescription = getString(R.string.wireless_settings)
                            scaleType = ImageView.ScaleType.CENTER_INSIDE
                            setPadding(dp(16), dp(16), dp(16), dp(16))
                            background = android.graphics.drawable.RippleDrawable(
                                ColorStateList.valueOf(0x335CD692),
                                rounded(SURFACE, BORDER, radiusDp = 8),
                                null,
                            )
                            stateListAnimator = null
                            isFocusable = true
                            setOnClickListener { openSettings() }
                        },
                        LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                            marginEnd = dp(12)
                        },
                    )
                }
                addView(
                    Switch(this@GeekPlayActivity).apply {
                        contentDescription = title
                        isChecked = enabled
                        isEnabled = available && !hasProjectionSession()
                        alpha = if (isEnabled) 1f else 0.5f
                        minHeight = dp(56)
                        val thumbColors = ColorStateList(
                            arrayOf(
                                intArrayOf(android.R.attr.state_checked),
                                intArrayOf(),
                            ),
                            intArrayOf(ACCENT, MUTED),
                        )
                        val trackColors = ColorStateList(
                            arrayOf(
                                intArrayOf(android.R.attr.state_checked),
                                intArrayOf(),
                            ),
                            intArrayOf(Color.argb(120, 92, 214, 146), BORDER),
                        )
                        thumbDrawable?.mutate()?.let { drawable ->
                            DrawableCompat.setTintList(drawable, thumbColors)
                        }
                        trackDrawable?.mutate()?.let { drawable ->
                            DrawableCompat.setTintList(drawable, trackColors)
                        }
                        setOnCheckedChangeListener { _, checked -> onChanged(checked) }
                    },
                )
            },
        )
    }

    private fun centeredConnectionStatus(
        title: String,
        description: String?,
        emphasized: Boolean,
    ): View = column().apply {
        gravity = Gravity.CENTER
        addView(
            label(title, 20, if (emphasized) ACCENT else TEXT, true).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            },
        )
        description?.let {
            addView(
                label(it, 14, MUTED).apply {
                    gravity = Gravity.CENTER
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    setPadding(0, dp(8), 0, 0)
                },
            )
        }
    }

    private fun buildWirelessCarLifeHotspot(
        parent: LinearLayout,
        wirelessEnabled: Boolean,
        connectionInUse: Boolean,
        ownsSession: Boolean,
    ) {
        val automatic = headUnitCapabilities.legacySoftAp
        val manualConfigured =
            AirPlayPersistence.loadManualHotspotSsid(this).isNotBlank()
        val status = when {
            !wirelessEnabled -> getString(R.string.common_disabled)
            ownsSession && CarLifeBackgroundSession.active ->
                getString(R.string.status_carlife_connected)
            ownsSession -> getString(R.string.status_connecting_carlife)
            connectionInUse -> getString(R.string.connection_in_use)
            automatic -> getString(R.string.wireless_carlife_hotspot_ready)
            manualConfigured ->
                getString(R.string.wireless_carlife_hotspot_manual_ready)
            else -> getString(R.string.wireless_carlife_hotspot_setup_required)
        }
        val detail = when {
            !wirelessEnabled || connectionInUse -> null
            automatic ->
                getString(R.string.wireless_carlife_hotspot_instruction)
            else -> getString(R.string.wireless_carlife_hotspot_manual_instruction)
        }
        parent.addView(
            centeredConnectionStatus(status, detail, emphasized = false),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ),
        )
        if (ownsSession) {
            connectionSessionActions(parent)
            return
        }
        if (!wirelessEnabled || connectionInUse) return
        if (!automatic) {
            val actions = row()
            actions.addView(
                button(getString(R.string.open_network_settings), false) {
                    openSystem(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                },
                LinearLayout.LayoutParams(0, dp(52), 1f),
            )
            actions.addView(
                button(getString(R.string.edit_hotspot_information), false) {
                    showManualCarLifeHotspotDialog()
                },
                LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                    marginStart = dp(8)
                },
            )
            parent.addView(actions)
        }
        if (automatic || manualConfigured) {
            parent.addView(
                button(getString(R.string.wireless_carlife_start_hotspot), true) {
                    openWirelessCarLife()
                },
                matchButton(if (automatic) 0 else 8, 60),
            )
        }
    }

    private fun buildWirelessCarLifeP2p(
        parent: LinearLayout,
        wirelessEnabled: Boolean,
        connectionInUse: Boolean,
        ownsSession: Boolean,
        available: Boolean,
        permissionGranted: Boolean,
    ) {
        val selectedDevice = selectedWirelessCarLifeCandidate()
        val status = when {
            !available -> getString(R.string.wireless_bluetooth_unavailable)
            !permissionGranted -> getString(R.string.host_nearby_help)
            !wirelessEnabled -> getString(R.string.common_disabled)
            ownsSession && CarLifeBackgroundSession.active ->
                getString(R.string.status_carlife_connected)
            ownsSession -> getString(R.string.status_connecting_carlife)
            connectionInUse -> getString(R.string.connection_in_use)
            iphoneLookupState == AutomaticLookupState.IDLE ||
                iphoneLookupState == AutomaticLookupState.LOADING ->
                getString(R.string.wireless_carlife_phone_detecting)
            iphoneLookupState == AutomaticLookupState.FAILED ->
                getString(R.string.wireless_carlife_phone_lookup_failed)
            selectedDevice != null -> selectedDevice.name.ifBlank {
                getString(R.string.unnamed_android_phone)
            }
            connectedIphoneCandidates.size > 1 ->
                getString(R.string.select_android_phone_to_connect)
            else -> getString(R.string.connect_android_phone_to_vehicle_bluetooth)
        }
        val detail = if (
            available &&
            wirelessEnabled &&
            !connectionInUse &&
            selectedDevice == null &&
            connectedIphoneCandidates.isEmpty() &&
            iphoneLookupState == AutomaticLookupState.READY
        ) {
            getString(R.string.android_bluetooth_connection_required)
        } else {
            null
        }
        parent.addView(
            centeredConnectionStatus(status, detail, emphasized = false),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ),
        )
        if (ownsSession) {
            connectionSessionActions(parent)
            return
        }
        if (!available || !wirelessEnabled || connectionInUse) return
        if (!permissionGranted) {
            parent.addView(
                button(getString(R.string.grant_bluetooth_permission), true) {
                    requestBluetoothConnectPermission(WirelessPermissionContinuation.NONE)
                },
                matchButton(0, 60),
            )
            return
        }
        if (connectedIphoneCandidates.size > 1) {
            parent.addView(
                button(getString(R.string.choose_android_phone), false) {
                    showWirelessCarLifeDevicePicker()
                },
                matchButton(0, 56),
            )
            addWirelessCarLifeConnectAction(parent, selectedDevice, topMargin = 8)
        } else {
            addWirelessCarLifeConnectAction(parent, selectedDevice)
        }
    }

    private fun connectionSessionActions(parent: LinearLayout) {
        parent.addView(
            button(
                getString(
                    if (CarLifeBackgroundSession.hasSession()) {
                        R.string.open_carlife
                    } else {
                        R.string.open_carplay
                    },
                ),
                true,
                ::openActiveProjection,
            ),
            matchButton(0, 60),
        )
        parent.addView(
            button(getString(R.string.disconnect), false) {
                stopActiveProjection { runOnUiThread { render() } }
            },
            matchButton(10, 56),
        )
    }

    private fun addWirelessConnectAction(
        parent: LinearLayout,
        device: WirelessBluetoothDevice?,
        topMargin: Int = 0,
    ) {
        if (device == null) return
        val ready = wirelessConfigurationReady(
            AirPlayPersistence.loadWirelessHotspotMode(this),
            device.address,
        )
        if (!ready) return
        parent.addView(
            button(getString(R.string.connect_selected_iphone), true) {
                AirPlayPersistence.saveWirelessBluetoothAddress(this, device.address)
                AirPlayPersistence.saveWirelessBluetoothName(this, device.name)
                connect()
            }.apply {
                isEnabled = setupError == null
                alpha = if (isEnabled) 1f else 0.52f
            },
            matchButton(topMargin, 60),
        )
    }

    private fun addWirelessCarLifeConnectAction(
        parent: LinearLayout,
        device: WirelessBluetoothDevice?,
        topMargin: Int = 0,
    ) {
        if (device == null) return
        parent.addView(
            button(getString(R.string.connect_selected_android_phone), true) {
                AirPlayPersistence.saveWirelessCarLifeBluetoothAddress(
                    this,
                    device.address,
                )
                AirPlayPersistence.saveWirelessCarLifeBluetoothName(this, device.name)
                openWirelessCarLife()
            },
            matchButton(topMargin, 60),
        )
    }

    private fun selectedWirelessCandidate(): WirelessBluetoothDevice? {
        return CarPlayTransportPolicy.selectWirelessCandidate(
            connectedDevices = connectedIphoneCandidates,
            selectedAddress = selectedWirelessCandidateAddress,
            rememberedAddress = AirPlayPersistence.loadWirelessBluetoothAddress(this),
        )
    }

    private fun selectedWirelessCarLifeCandidate(): WirelessBluetoothDevice? =
        CarPlayTransportPolicy.selectWirelessCandidate(
            connectedDevices = connectedIphoneCandidates,
            selectedAddress = selectedWirelessCarLifeCandidateAddress,
            rememberedAddress =
                AirPlayPersistence.loadWirelessCarLifeBluetoothAddress(this),
        )

    private fun showWirelessDevicePicker() {
        if (connectedIphoneCandidates.size <= 1) return
        val selected = selectedWirelessCandidate()
        val labels = connectedIphoneCandidates.map { device ->
            getString(
                R.string.bluetooth_connected_device_summary,
                device.name.ifBlank { getString(R.string.unnamed_iphone) },
            )
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.choose_iphone)
            .setSingleChoiceItems(
                labels.toTypedArray(),
                connectedIphoneCandidates.indexOf(selected),
            ) { dialog, index ->
                selectedWirelessCandidateAddress = connectedIphoneCandidates[index].address
                dialog.dismiss()
                render()
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    private fun showWirelessCarLifeDevicePicker() {
        if (connectedIphoneCandidates.size <= 1) return
        val selected = selectedWirelessCarLifeCandidate()
        val labels = connectedIphoneCandidates.map { device ->
            getString(
                R.string.bluetooth_connected_device_summary,
                device.name.ifBlank { getString(R.string.unnamed_android_phone) },
            )
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.choose_android_phone)
            .setSingleChoiceItems(
                labels.toTypedArray(),
                connectedIphoneCandidates.indexOf(selected),
            ) { dialog, index ->
                selectedWirelessCarLifeCandidateAddress =
                    connectedIphoneCandidates[index].address
                dialog.dismiss()
                render()
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    private fun wirelessModeSelectorCompact(
        parent: LinearLayout,
        currentMode: WirelessHotspotMode,
        enabled: Boolean,
        onSelected: (WirelessHotspotMode) -> Unit,
    ) {
        parent.addView(
            label(getString(R.string.wireless_network_mode), 13, MUTED).apply {
                setPadding(0, dp(16), 0, dp(8))
            },
        )
        val choices = row()
        val availableModes = listOf(
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT to R.string.fixed_head_unit_hotspot,
            WirelessHotspotMode.WIFI_P2P to R.string.wifi_direct,
        )
        availableModes.forEachIndexed { index, (mode, title) ->
            val selected = mode == currentMode
            choices.addView(
                button(getString(title), selected) {
                    onSelected(mode)
                }.apply {
                    isEnabled = enabled
                    alpha = if (enabled) 1f else 0.52f
                },
                LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                    if (index > 0) marginStart = dp(8)
                },
            )
        }
        parent.addView(choices)
    }

    private fun wirelessProjectionModeSelectorCompact(
        parent: LinearLayout,
        currentMode: WirelessProjectionMode,
        enabled: Boolean,
    ) {
        parent.addView(
            label(getString(R.string.wireless_projection_mode), 13, MUTED).apply {
                setPadding(0, dp(16), 0, dp(8))
            },
        )
        val choices = row()
        val modes = listOf(
            WirelessProjectionMode.CARPLAY to
                R.string.wireless_projection_mode_carplay,
            WirelessProjectionMode.CARLIFE to
                R.string.wireless_projection_mode_carlife,
        )
        modes.forEachIndexed { index, (mode, title) ->
            val selected = mode == currentMode
            choices.addView(
                button(getString(title), selected) {
                    selectWirelessProjectionMode(mode)
                }.apply {
                    isEnabled = enabled
                    alpha = if (enabled) 1f else 0.52f
                },
                LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                    if (index > 0) marginStart = dp(8)
                },
            )
        }
        parent.addView(choices)
    }

    private fun selectWirelessProjectionMode(mode: WirelessProjectionMode) {
        if (mode == AirPlayPersistence.loadWirelessProjectionMode(this)) return
        AirPlayPersistence.saveWirelessProjectionMode(this, mode)
        if (!AirPlayPersistence.loadWirelessEnabled(this)) {
            render()
            return
        }
        when (mode) {
            WirelessProjectionMode.CARLIFE -> {
                if (
                    AirPlayPersistence.loadWirelessCarLifeNetworkMode(this) ==
                    WirelessHotspotMode.HEAD_UNIT_HOTSPOT &&
                    headUnitCapabilities.legacySoftAp
                ) {
                    openWirelessCarLife()
                } else {
                    render()
                }
            }
            WirelessProjectionMode.CARPLAY -> {
                if (
                    WirelessBluetoothBackendResolver.type(this) ==
                    WirelessBluetoothBackendType.ANDROID_RFCOMM &&
                    !hasBluetoothConnectPermission(this)
                ) {
                    requestBluetoothConnectPermission(WirelessPermissionContinuation.NONE)
                } else {
                    render()
                }
            }
        }
    }

    private fun selectWirelessCarLifeNetworkMode(mode: WirelessHotspotMode) {
        if (mode == AirPlayPersistence.loadWirelessCarLifeNetworkMode(this)) return
        AirPlayPersistence.saveWirelessCarLifeNetworkMode(this, mode)
        if (
            mode == WirelessHotspotMode.HEAD_UNIT_HOTSPOT &&
            AirPlayPersistence.loadWirelessEnabled(this) &&
            headUnitCapabilities.legacySoftAp
        ) {
            openWirelessCarLife()
        } else {
            render()
        }
    }

    private fun wiredProjectionModeSelectorCompact(
        parent: LinearLayout,
        currentMode: WiredProjectionMode,
        enabled: Boolean,
    ) {
        parent.addView(
            label(getString(R.string.wired_projection_mode), 13, MUTED).apply {
                setPadding(0, dp(16), 0, dp(8))
            },
        )
        val choices = row()
        val modes = listOf(
            WiredProjectionMode.BOTH to R.string.wired_projection_mode_both,
            WiredProjectionMode.CARPLAY_ONLY to R.string.wired_projection_mode_carplay,
            WiredProjectionMode.CARLIFE_ONLY to R.string.wired_projection_mode_carlife,
        )
        modes.forEach { (mode, title) ->
            val selected = mode == currentMode
            choices.addView(
                button(getString(title), selected) {
                    if (!enabled || mode == currentMode) return@button
                    AirPlayPersistence.saveWiredProjectionMode(this, mode)
                    render()
                }.apply {
                    isEnabled = enabled
                    alpha = if (enabled) 1f else 0.52f
                },
                LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                    marginEnd = if (mode == WiredProjectionMode.CARLIFE_ONLY) 0 else dp(8)
                },
            )
        }
        parent.addView(choices)
        parent.addView(
            label(getString(R.string.wired_projection_mode_description), 12, MUTED).apply {
                setPadding(0, dp(8), 0, 0)
            },
        )
    }

    private fun projectionProtocolModeSelector(
        parent: LinearLayout,
        currentMode: ProjectionProtocolMode,
    ) {
        val enabled = !hasProjectionSession()
        val choices = row()
        val modes = listOf(
            ProjectionProtocolMode.CARPLAY_ONLY to
                R.string.projection_protocol_mode_carplay_only,
            ProjectionProtocolMode.CARLIFE_ONLY to
                R.string.projection_protocol_mode_carlife_only,
            ProjectionProtocolMode.BOTH to
                R.string.projection_protocol_mode_both,
        )
        modes.forEachIndexed { index, (mode, title) ->
            choices.addView(
                button(getString(title), mode == currentMode) {
                    if (!enabled || mode == currentMode) return@button
                    AirPlayPersistence.saveProjectionProtocolMode(this, mode)
                    render()
                }.apply {
                    isEnabled = enabled
                    alpha = if (enabled) 1f else 0.52f
                },
                LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                    if (index > 0) marginStart = dp(8)
                },
            )
        }
        parent.addView(choices)
        parent.addView(
            label(getString(R.string.projection_protocol_mode_description), 14, MUTED).apply {
                setPadding(0, dp(8), 0, 0)
            },
        )
    }

    private fun selectWirelessHotspotMode(mode: WirelessHotspotMode, enabled: Boolean) {
        if (!enabled) return
        if (
            mode == WirelessHotspotMode.HEAD_UNIT_HOTSPOT &&
            !headUnitCapabilities.legacySoftAp
        ) {
            showManualHeadUnitHotspotDialog()
            return
        }
        if (
            mode == WirelessHotspotMode.HEAD_UNIT_HOTSPOT &&
            headUnitCapabilities.legacySoftAp
        ) {
            if (mode != AirPlayPersistence.loadWirelessHotspotMode(this)) {
                AirPlayPersistence.saveWirelessHotspotMode(this, mode)
            }
            hotspotLookupState = AutomaticLookupState.IDLE
            render()
            return
        }
        if (mode == AirPlayPersistence.loadWirelessHotspotMode(this)) return
        AirPlayPersistence.saveWirelessHotspotMode(this, mode)
        render()
    }

    private fun showManualHeadUnitHotspotDialog() {
        if (headUnitCapabilities.legacySoftAp) return
        showManualHotspotDialog { ssid, passphrase ->
            AirPlayPersistence.saveAndSelectManualHeadUnitHotspot(
                this,
                ssid,
                passphrase,
            )
        }
    }

    private fun showManualCarLifeHotspotDialog() {
        if (headUnitCapabilities.legacySoftAp) return
        showManualHotspotDialog { ssid, passphrase ->
            AirPlayPersistence.saveAndSelectManualCarLifeHotspot(
                this,
                ssid,
                passphrase,
            )
        }
    }

    private fun showManualHotspotDialog(
        saveConfiguration: (ssid: String, passphrase: String) -> Unit,
    ) {
        val content = column().apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(
                label(getString(R.string.manual_user_hotspot_description), 14, MUTED).apply {
                    setPadding(0, 0, 0, dp(16))
                },
            )
        }
        val ssidInput = EditText(this).apply {
            hint = getString(R.string.hotspot_ssid)
            contentDescription = getString(R.string.hotspot_ssid)
            setText(AirPlayPersistence.loadManualHotspotSsid(this@GeekPlayActivity))
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setSelectAllOnFocus(true)
        }
        val passphraseInput = EditText(this).apply {
            hint = getString(R.string.hotspot_password)
            contentDescription = getString(R.string.hotspot_password)
            setText(AirPlayPersistence.loadManualHotspotPassphrase(this@GeekPlayActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setSelectAllOnFocus(true)
        }
        content.addView(
            label(getString(R.string.hotspot_ssid), 14, TEXT, true).apply {
                setPadding(0, 0, 0, dp(4))
            },
        )
        content.addView(
            ssidInput,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)),
        )
        content.addView(
            label(getString(R.string.hotspot_password), 14, TEXT, true).apply {
                setPadding(0, dp(12), 0, dp(4))
            },
        )
        content.addView(
            passphraseInput,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)),
        )
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.manual_hotspot_dialog_title)
            .setView(content)
            .setPositiveButton(R.string.common_save, null)
            .setNegativeButton(R.string.common_cancel, null)
            .setNeutralButton(R.string.open_network_settings, null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            openSystem(Intent(Settings.ACTION_WIRELESS_SETTINGS))
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            ssidInput.error = null
            passphraseInput.error = null
            val ssid = ssidInput.text.toString()
            val passphrase = passphraseInput.text.toString()
            when (ManualHotspotValidation.issue(ssid, passphrase)) {
                ManualHotspotValidationIssue.SSID_REQUIRED ->
                    ssidInput.error = getString(R.string.hotspot_name_required)
                ManualHotspotValidationIssue.SSID_TOO_LONG ->
                    ssidInput.error = getString(R.string.hotspot_name_too_long)
                ManualHotspotValidationIssue.INVALID_CHARACTER -> {
                    val message = getString(R.string.hotspot_invalid_character)
                    ssidInput.error = message
                    passphraseInput.error = message
                }
                ManualHotspotValidationIssue.PASSPHRASE_LENGTH ->
                    passphraseInput.error =
                        getString(R.string.hotspot_password_invalid_length)
                null -> {
                    saveConfiguration(ssid, passphrase)
                    dialog.dismiss()
                    render()
                }
            }
        }
    }

    private fun buildWideDrivingSettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.settings_category_advanced))
        wideSection(parent, getString(R.string.carplay_controls)) {
            if (headUnitCapabilities.geelyVoiceKey) {
                toggle(
                    it,
                    getString(R.string.steering_wheel_siri),
                    getString(R.string.steering_wheel_siri_description),
                    AirPlayPersistence.loadSteeringWheelSiriEnabled(this),
                ) { enabled ->
                    AirPlayPersistence.saveSteeringWheelSiriEnabled(this, enabled)
                }
            }
            toggle(
                it,
                getString(R.string.right_hand_drive),
                getString(R.string.right_hand_drive_description),
                AirPlayPersistence.loadRightHandDrive(this),
            ) { enabled ->
                AirPlayPersistence.saveRightHandDrive(this, enabled)
            }
        }
        if (headUnitCapabilities.isGkui) {
            daytimeRunningLightSnapshot?.let { snapshot ->
                wideSection(parent, getString(R.string.vehicle_lighting)) {
                    daytimeRunningLightControl(it, snapshot)
                }
            }
        }
        wideSection(parent, getString(R.string.projection_integration)) {
            toggle(
                it,
                getString(R.string.hud_navigation),
                getString(R.string.hud_navigation_description),
                AirPlayPersistence.loadHudEnabled(this),
            ) { enabled ->
                AirPlayPersistence.saveHudEnabled(this, enabled)
                toast(getString(R.string.applies_next_connection))
            }
            it.addView(
                divider(),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)),
            )
            locationSettings(it)
        }
        wideSection(parent, getString(R.string.steering_wheel_controls)) {
            steeringWheelControls(it)
        }
    }

    private fun daytimeRunningLightControl(
        parent: LinearLayout,
        snapshot: E01DaytimeRunningLightSnapshot,
    ) {
        val description = when {
            daytimeRunningLightUpdateInProgress ->
                getString(R.string.daytime_running_lights_updating)
            snapshot.accState == null ->
                getString(R.string.daytime_running_lights_acc_unavailable)
            !snapshot.canModify ->
                getString(R.string.daytime_running_lights_acc_required)
            else ->
                getString(R.string.daytime_running_lights_description)
        }
        toggle(
            parent = parent,
            title = getString(R.string.daytime_running_lights),
            description = description,
            value = snapshot.state == E01DaytimeRunningLightState.ON,
        ) { enabled ->
            updateDaytimeRunningLight(
                if (enabled) {
                    E01DaytimeRunningLightState.ON
                } else {
                    E01DaytimeRunningLightState.OFF
                },
            )
        }.apply {
            isEnabled = snapshot.canModify && !daytimeRunningLightUpdateInProgress
            alpha = if (isEnabled) 1f else 0.5f
        }
    }

    private fun refreshDaytimeRunningLight(force: Boolean = false) {
        if (!headUnitCapabilities.isGkui) {
            daytimeRunningLightSnapshot = null
            daytimeRunningLightProbeCompleted = true
            return
        }
        if (daytimeRunningLightReadInProgress || daytimeRunningLightUpdateInProgress) return
        if (!force && daytimeRunningLightProbeCompleted) return
        daytimeRunningLightReadInProgress = true
        Thread(
            {
                val snapshot = runCatching {
                    daytimeRunningLightController.read()
                }.getOrNull()
                runOnUiThread {
                    daytimeRunningLightReadInProgress = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    daytimeRunningLightSnapshot = snapshot
                    daytimeRunningLightProbeCompleted = true
                    if (isDrivingSettingsPage()) render()
                }
            },
            "geekplay-drl-read",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun updateDaytimeRunningLight(target: E01DaytimeRunningLightState) {
        val current = daytimeRunningLightSnapshot ?: return
        if (!headUnitCapabilities.isGkui || daytimeRunningLightUpdateInProgress) return
        if (!current.canModify) {
            toast(getString(R.string.daytime_running_lights_acc_required))
            return
        }
        daytimeRunningLightUpdateInProgress = true
        if (isDrivingSettingsPage()) render()
        Thread(
            {
                val result = runCatching {
                    daytimeRunningLightController.update(target)
                }.getOrNull()
                runOnUiThread {
                    daytimeRunningLightUpdateInProgress = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    daytimeRunningLightProbeCompleted = true
                    daytimeRunningLightSnapshot = result?.snapshot
                    when (result?.status) {
                        E01DaytimeRunningLightUpdateStatus.APPLIED,
                        E01DaytimeRunningLightUpdateStatus.ALREADY_APPLIED -> Unit
                        E01DaytimeRunningLightUpdateStatus.ACC_NOT_READY ->
                            toast(getString(R.string.daytime_running_lights_acc_required))
                        E01DaytimeRunningLightUpdateStatus.RPC_REJECTED ->
                            toast(getString(R.string.daytime_running_lights_write_rejected))
                        E01DaytimeRunningLightUpdateStatus.NOT_CONFIRMED ->
                            toast(getString(R.string.daytime_running_lights_not_confirmed))
                        E01DaytimeRunningLightUpdateStatus.UNAVAILABLE, null ->
                            toast(getString(R.string.daytime_running_lights_unavailable))
                    }
                    if (isDrivingSettingsPage()) render()
                }
            },
            "geekplay-drl-update",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun buildWideDisplaySettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.settings_category_display))
        wideSection(parent, getString(R.string.projection_window)) {
            val themeModes = CarPlayThemeMode.entries
            choice(
                it,
                getString(R.string.carplay_theme_mode),
                themeModes.map { mode ->
                    getString(
                        when (mode) {
                            CarPlayThemeMode.AUTO -> R.string.carplay_theme_auto
                            CarPlayThemeMode.LIGHT -> R.string.carplay_theme_light
                            CarPlayThemeMode.DARK -> R.string.carplay_theme_dark
                        },
                    )
                },
                themeModes.indexOf(AirPlayPersistence.loadCarPlayThemeMode(this)),
                reconnectOnChange = false,
            ) { selection ->
                AirPlayPersistence.saveCarPlayThemeMode(this, themeModes[selection])
            }
            val systemBarsModes = SystemBarsMode.entries
            val currentSystemBarsMode = SystemBarsMode.fromPreferences(
                hideTopBar = AirPlayPersistence.loadHideTopBar(this),
                hideBottomBar = AirPlayPersistence.loadHideBottomBar(this),
            )
            choice(
                it,
                getString(R.string.system_bars),
                systemBarsModes.map { mode -> getString(mode.labelResource) },
                systemBarsModes.indexOf(currentSystemBarsMode),
            ) { selection ->
                val selectedMode = systemBarsModes[selection]
                AirPlayPersistence.saveHideTopBar(this, selectedMode.hideTopBar)
                AirPlayPersistence.saveHideBottomBar(this, selectedMode.hideBottomBar)
            }
        }
        wideSection(parent, getString(R.string.carplay_display)) {
            iconSizeControl(it)
            val resolutionScales = (
                com.shilapi.xcertplay.airplay.CarPlayDisplayScale.MIN_TENTHS..
                    com.shilapi.xcertplay.airplay.CarPlayDisplayScale.MAX_TENTHS
                ).toList()
            choice(
                it,
                getString(R.string.resolution),
                resolutionScales.map { scale ->
                    if (scale == 10) getString(R.string.resolution_native) else "${scale * 10}%"
                },
                resolutionScales.indexOf(
                    AirPlayPersistence.loadDisplayScaleTenths(this),
                ).coerceAtLeast(0),
            ) { selection ->
                AirPlayPersistence.saveDisplayScaleTenths(this, resolutionScales[selection])
            }
            val frameRates = (
                com.shilapi.xcertplay.airplay.AirPlayDisplaySettings.MIN_FPS..
                    com.shilapi.xcertplay.airplay.AirPlayDisplaySettings.MAX_FPS
                step com.shilapi.xcertplay.airplay.AirPlayDisplaySettings.FPS_STEP
                ).toList()
            choice(
                it,
                getString(R.string.frame_rate),
                frameRates.map { fps -> "$fps fps" },
                frameRates.indexOf(AirPlayPersistence.loadFps(this)).coerceAtLeast(0),
            ) { selection ->
                AirPlayPersistence.saveFps(this, frameRates[selection])
            }
            toggle(
                it,
                getString(R.string.smooth_video),
                getString(R.string.smooth_video_description),
                AirPlayPersistence.loadSmoothVideo(this),
            ) { enabled ->
                val changed = enabled != AirPlayPersistence.loadSmoothVideo(this)
                AirPlayPersistence.saveSmoothVideo(this, enabled)
                if (changed && CarPlayBackgroundSession.hasSession()) connect()
            }
            toggle(
                it,
                getString(R.string.efficient_video),
                getString(R.string.efficient_video_description),
                AirPlayPersistence.loadHevcEnabled(this),
            ) { enabled ->
                AirPlayPersistence.saveHevcEnabled(this, enabled)
            }
        }
        settingsSubpageEntry(
            parent = parent,
            title = R.string.display_calibration,
            description = R.string.display_calibration_description,
            targetPage = PAGE_DISPLAY_CALIBRATION,
        )
    }

    private fun buildWideAudioSettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.settings_category_audio))
        wideSection(parent, getString(R.string.projection_navigation_audio)) {
            navigationAudioPolicyControl(it)
        }
        wideSection(parent, getString(R.string.carplay_audio_transport)) {
            val transports = AudioTransportMode.entries
            val transportLabels = transports.map { transport ->
                getString(
                    when (transport) {
                        AudioTransportMode.CARPLAY -> R.string.audio_transport_carplay
                        AudioTransportMode.BLUETOOTH -> R.string.audio_transport_bluetooth
                    },
                )
            }
            choice(
                it,
                getString(R.string.media_audio_transport),
                transportLabels,
                transports.indexOf(AirPlayPersistence.loadMediaAudioTransport(this)),
                reconnectOnChange = true,
            ) { selection ->
                AirPlayPersistence.saveMediaAudioTransport(this, transports[selection])
            }
            choice(
                it,
                getString(R.string.phone_audio_transport),
                transportLabels,
                transports.indexOf(AirPlayPersistence.loadPhoneAudioTransport(this)),
                reconnectOnChange = true,
            ) { selection ->
                AirPlayPersistence.savePhoneAudioTransport(this, transports[selection])
            }
            it.addView(label(getString(R.string.audio_transport_description), 14, MUTED))
        }
        settingsSubpageEntry(
            parent = parent,
            title = R.string.audio_advanced,
            description = R.string.advanced_audio_description,
            targetPage = PAGE_ADVANCED_AUDIO,
        )
    }

    private fun buildWideAdvancedAudioSettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.audio_advanced))
        wideSection(parent, getString(R.string.projection_audio_output_channels)) {
            audioOutputSetting(
                it,
                R.string.media_output_channel,
                AudioOutputRoute.DEFAULT_MEDIA_STREAM_TYPE,
                loadStreamType = { AirPlayPersistence.loadMediaAudioStreamType(this) },
                saveStreamType = { streamType ->
                    AirPlayPersistence.saveMediaAudioStreamType(this, streamType)
                },
                previewStream = ::previewAudioStream,
            )
            audioOutputSetting(
                it,
                R.string.assistant_output_channel,
                AudioOutputRoute.DEFAULT_ASSISTANT_STREAM_TYPE,
                loadStreamType = { AirPlayPersistence.loadAssistantAudioStreamType(this) },
                saveStreamType = { streamType ->
                    AirPlayPersistence.saveAssistantAudioStreamType(this, streamType)
                },
                previewStream = { streamType ->
                    previewAudioStream(streamType, requestTransientFocus = true)
                },
            )
            audioOutputSetting(
                it,
                R.string.navigation_channel,
                AudioOutputRoute.DEFAULT_NAVIGATION_STREAM_TYPE,
                loadStreamType = { AirPlayPersistence.loadNavigationAudioStreamType(this) },
                saveStreamType = { streamType ->
                    AirPlayPersistence.saveNavigationAudioStreamType(this, streamType)
                },
                previewStream = ::testNavigationAudio,
                showDivider = false,
            )
        }
        wideSection(parent, getString(R.string.carplay_phone_audio)) {
            audioOutputSetting(
                it,
                R.string.phone_output_channel,
                AudioOutputRoute.DEFAULT_PHONE_STREAM_TYPE,
                loadStreamType = { AirPlayPersistence.loadPhoneAudioStreamType(this) },
                saveStreamType = { streamType ->
                    AirPlayPersistence.savePhoneAudioStreamType(this, streamType)
                },
                previewStream = { streamType ->
                    previewAudioStream(streamType, requestTransientFocus = true)
                },
                showDivider = false,
            )
        }
        wideSection(parent, getString(R.string.carplay_media_tuning)) {
            val buffer = com.shilapi.xcertplay.media.MainMediaAudioBuffer
            val durations = (buffer.MIN_DURATION_MS..buffer.MAX_DURATION_MS step buffer.STEP_DURATION_MS).toList()
            choice(it, getString(R.string.main_media_audio_buffer),
                durations.map { millis -> "$millis ms" },
                durations.indexOf(AirPlayPersistence.loadMainMediaAudioBufferDurationMs(this)),
            ) { index ->
                AirPlayPersistence.saveMainMediaAudioBufferDurationMs(this, durations[index])
            }
            it.addView(label(getString(R.string.main_media_audio_buffer_description), 14, MUTED))
            if (resources.getBoolean(R.bool.config_advanced_audio_channel_mapping)) {
                it.addView(
                    divider(),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        topMargin = dp(16)
                    },
                )
                toggle(
                    it,
                    getString(R.string.advanced_audio_mapping),
                    getString(R.string.advanced_audio_mapping_description),
                    AirPlayPersistence.loadAdvancedAudioChannelMapping(this),
                ) { enabled ->
                    AirPlayPersistence.saveAdvancedAudioChannelMapping(this, enabled)
                }
            }
        }
    }

    private fun buildWideDisplayCalibrationSettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.display_calibration))
        wideSection(parent, getString(R.string.display_geometry)) {
            displayCalibrationControls(it)
        }
        wideSection(parent, getString(R.string.safe_area)) {
            safeAreaControls(it)
        }
    }

    private fun displayCalibrationControls(parent: LinearLayout) {
        val physicalBases = listOf(
            com.shilapi.xcertplay.airplay.AirPlayPhysicalSizeBasis.WIDTH,
            com.shilapi.xcertplay.airplay.AirPlayPhysicalSizeBasis.HEIGHT,
        )
        choice(
            parent,
            getString(R.string.physical_size_basis),
            listOf(getString(R.string.widest_width), getString(R.string.longest_height)),
            physicalBases.indexOf(
                AirPlayPersistence.loadPhysicalSizeBasis(this),
            ).coerceAtLeast(0),
        ) { selection ->
            AirPlayPersistence.savePhysicalSizeBasis(this, physicalBases[selection])
        }
        val physicalLengths = (
            com.shilapi.xcertplay.airplay.AirPlayDisplaySettings.MIN_WIDTH_PHYSICAL_MM..
                com.shilapi.xcertplay.airplay.AirPlayDisplaySettings.MAX_WIDTH_PHYSICAL_MM
            step com.shilapi.xcertplay.airplay.AirPlayDisplaySettings.WIDTH_PHYSICAL_MM_STEP
            ).toList()
        choice(
            parent,
            getString(R.string.physical_length),
            physicalLengths.map { value -> "$value mm" },
            physicalLengths.indexOf(
                AirPlayPersistence.loadWidthPhysicalMm(this),
            ).coerceAtLeast(0),
        ) { selection ->
            AirPlayPersistence.saveWidthPhysicalMm(this, physicalLengths[selection])
        }
        toggle(
            parent,
            getString(R.string.draw_outside_safe_area),
            getString(R.string.draw_outside_safe_area_description),
            AirPlayPersistence.loadSafeAreaDrawOutside(this),
        ) { enabled ->
            AirPlayPersistence.saveSafeAreaDrawOutside(this, enabled)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            toggle(
                parent,
                getString(R.string.hevc_software_decoder),
                getString(R.string.hevc_software_content_description),
                AirPlayPersistence.loadHevcSoftwareDecoderEnabled(this),
            ) { enabled ->
                AirPlayPersistence.saveHevcSoftwareDecoderEnabled(this, enabled)
            }
        } else {
            parent.addView(
                label(
                    getString(R.string.android_legacy_compatibility_description),
                    14,
                    MUTED,
                ).apply { setPadding(0, dp(12), 0, 0) },
            )
        }
    }

    private fun buildWideSystemSettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.settings_category_diagnostics))
        wideSection(parent, getString(R.string.projection_protocols)) {
            projectionProtocolModeSelector(
                parent = it,
                currentMode = AirPlayPersistence.loadProjectionProtocolMode(this),
            )
        }
        settingsSubpageEntry(
            parent = parent,
            title = R.string.head_info_title,
            description = R.string.head_info_description,
            targetPage = PAGE_HEAD_UNIT_INFO,
        ) {
            headUnitInfoSnapshot = null
            headUnitInfoFailed = false
        }
        settingsSubpageEntry(
            parent = parent,
            title = R.string.carplay_identity,
            description = R.string.carplay_identity_description,
            targetPage = PAGE_CARPLAY_IDENTITY,
        )
        settingsSubpageEntry(
            parent = parent,
            title = R.string.diagnostics_maintenance,
            description = R.string.diagnostics_maintenance_description,
            targetPage = PAGE_DIAGNOSTICS_MAINTENANCE,
        )
        wideSection(parent, getString(R.string.startup_behavior)) { content ->
            toggle(
                content,
                getString(R.string.open_after_car_starts),
                getString(R.string.open_after_car_starts_description),
                AirPlayPersistence.loadAutoStartOnBoot(this),
            ) { enabled ->
                AirPlayPersistence.saveAutoStartOnBoot(this, enabled)
            }
            content.addView(
                divider(),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)),
            )
            toggle(
                content,
                getString(R.string.connect_when_open),
                getString(R.string.connect_when_open_description),
                GeekPlayPreferences.autoConnect(this),
            ) { enabled ->
                GeekPlayPreferences.saveAutoConnect(this, enabled)
            }
        }
        wideSection(parent, getString(R.string.language_section)) {
            val languages = listOf(AppLanguage.SIMPLIFIED_CHINESE, AppLanguage.ENGLISH)
            choice(
                it,
                getString(R.string.app_language),
                listOf(
                    getString(R.string.language_simplified_chinese),
                    getString(R.string.language_english),
                ),
                languages.indexOf(AirPlayPersistence.loadAppLanguage(this)).coerceAtLeast(0),
                reconnectOnChange = false,
            ) { selection ->
                AirPlayPersistence.saveAppLanguage(this, languages[selection])
                refreshSessionNotification()
                recreate()
            }
        }
        wideSection(parent, getString(R.string.permissions_and_connection_help)) {
            it.addView(label(getString(R.string.permissions_description), 16, MUTED))
            it.addView(
                button(getString(R.string.app_permissions), false) {
                    openSystem(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:$packageName"),
                        ),
                    )
                },
                matchButton(16, 60),
            )
        }
        wideSection(parent, getString(R.string.software_update)) {
            buildSoftwareUpdateControls(it)
        }
        wideSection(parent, getString(R.string.about_and_diagnostics)) {
            it.addView(
                button(getString(R.string.about_geekplay), false) {
                    page = "about"
                    render()
                },
                matchButton(0, 60),
            )
        }
        wideSection(parent, getString(R.string.system_summary)) {
            detailValue(it, getString(R.string.version_label), version())
            detailValue(
                it,
                getString(R.string.session_label),
                getString(
                    when {
                        CarLifeBackgroundSession.active ->
                            R.string.status_carlife_connected
                        CarLifeBackgroundSession.hasSession() ->
                            R.string.status_connecting_carlife
                        CarPlayBackgroundSession.active -> R.string.status_carplay_connected
                        CarPlayBackgroundSession.hasSession() -> R.string.status_connecting_iphone
                        else -> R.string.status_ready
                    },
                ),
            )
            setupError?.let { error ->
                it.addView(label(error, 15, WARNING).apply {
                    setPadding(0, dp(16), 0, 0)
                })
            }
            it.addView(
                button(getString(R.string.exit_application), false) {
                    stopActiveProjection {
                        runOnUiThread { finishAndRemoveTask() }
                    }
                },
                matchButton(20, 56),
            )
        }
    }

    private fun buildSoftwareUpdateControls(parent: LinearLayout) {
        detailValue(
            parent,
            getString(R.string.software_update_installed_version),
            getString(
                R.string.software_update_version_value,
                version(),
                installedVersionCode(),
            ),
        )
        installedReleaseNotes?.let { release ->
            parent.addView(
                label(
                    getString(R.string.software_update_installed_changes),
                    15,
                    TEXT,
                    true,
                ).apply { setPadding(0, dp(16), 0, 0) },
            )
            parent.addView(
                label(release.releaseNotes, 14, MUTED).apply {
                    setPadding(0, dp(8), 0, 0)
                },
            )
        }
        val updateEnabled = appUpdateManager.isEnabled
        val status = when {
            !updateEnabled -> getString(R.string.software_update_not_configured)
            softwareUpdateState == SoftwareUpdateState.IDLE ->
                getString(R.string.software_update_ready)
            softwareUpdateState == SoftwareUpdateState.CHECKING ->
                getString(R.string.software_update_checking)
            softwareUpdateState == SoftwareUpdateState.UP_TO_DATE ->
                getString(R.string.software_update_up_to_date)
            softwareUpdateState == SoftwareUpdateState.AVAILABLE ->
                getString(
                    R.string.software_update_available,
                    softwareUpdateRelease?.versionName.orEmpty(),
                )
            softwareUpdateState == SoftwareUpdateState.UNSUPPORTED ->
                getString(
                    R.string.software_update_unsupported,
                    softwareUpdateRelease?.versionName.orEmpty(),
                )
            softwareUpdateState == SoftwareUpdateState.DOWNLOADING ->
                getString(R.string.software_update_downloading, softwareUpdateProgress)
            softwareUpdateState == SoftwareUpdateState.READY_TO_INSTALL ->
                getString(
                    R.string.software_update_downloaded,
                    softwareUpdateRelease?.versionName.orEmpty(),
                )
            softwareUpdateState == SoftwareUpdateState.PERMISSION_REQUIRED ->
                getString(R.string.software_update_permission_required)
            else -> getString(
                when (softwareUpdateFailure) {
                    AppUpdateFailureKind.NETWORK ->
                        R.string.software_update_network_error
                    AppUpdateFailureKind.INVALID_RESPONSE ->
                        R.string.software_update_invalid_response
                    AppUpdateFailureKind.INVALID_APK ->
                        R.string.software_update_invalid_apk
                    null -> R.string.software_update_invalid_response
                },
            )
        }
        val statusColor = when (softwareUpdateState) {
            SoftwareUpdateState.AVAILABLE,
            SoftwareUpdateState.READY_TO_INSTALL,
            -> ACCENT
            SoftwareUpdateState.FAILED,
            SoftwareUpdateState.UNSUPPORTED,
            SoftwareUpdateState.PERMISSION_REQUIRED,
            -> WARNING
            else -> MUTED
        }
        parent.addView(
            label(status, 16, statusColor).apply {
                setPadding(0, dp(12), 0, 0)
            },
        )
        softwareUpdateRelease
            ?.takeIf {
                softwareUpdateState == SoftwareUpdateState.AVAILABLE &&
                    it.releaseNotes.isNotBlank()
            }
            ?.let { release ->
                parent.addView(
                    label(release.releaseNotes, 14, MUTED).apply {
                        setPadding(0, dp(8), 0, 0)
                    },
                )
            }

        val actionTitle = when (softwareUpdateState) {
            SoftwareUpdateState.AVAILABLE -> R.string.software_update_download
            SoftwareUpdateState.READY_TO_INSTALL -> R.string.software_update_install
            SoftwareUpdateState.PERMISSION_REQUIRED ->
                R.string.software_update_allow_installation
            SoftwareUpdateState.UP_TO_DATE,
            SoftwareUpdateState.UNSUPPORTED,
            SoftwareUpdateState.FAILED,
            -> R.string.software_update_check_again
            else -> R.string.software_update_check
        }
        val actionEnabled = updateEnabled &&
            softwareUpdateState != SoftwareUpdateState.CHECKING &&
            softwareUpdateState != SoftwareUpdateState.DOWNLOADING
        parent.addView(
            button(getString(actionTitle), false) {
                when (softwareUpdateState) {
                    SoftwareUpdateState.AVAILABLE -> confirmSoftwareUpdateDownload()
                    SoftwareUpdateState.READY_TO_INSTALL,
                    SoftwareUpdateState.PERMISSION_REQUIRED,
                    -> installDownloadedSoftwareUpdate()
                    else -> checkForSoftwareUpdate()
                }
            }.apply {
                isEnabled = actionEnabled
                alpha = if (actionEnabled) 1f else 0.52f
            },
            matchButton(16, 60),
        )
    }

    private fun checkForSoftwareUpdate() {
        if (
            !appUpdateManager.isEnabled ||
            softwareUpdateState == SoftwareUpdateState.CHECKING ||
            softwareUpdateState == SoftwareUpdateState.DOWNLOADING
        ) {
            return
        }
        softwareUpdateGeneration += 1
        val generation = softwareUpdateGeneration
        softwareUpdateState = SoftwareUpdateState.CHECKING
        softwareUpdateRelease = null
        softwareUpdateApk = null
        softwareUpdateFailure = null
        softwareUpdateProgress = 0
        renderSoftwareUpdateIfVisible()
        val language = when (AirPlayPersistence.loadAppLanguage(this)) {
            AppLanguage.SIMPLIFIED_CHINESE -> "zh-CN"
            AppLanguage.ENGLISH -> "en"
        }
        Thread(
            {
                val result = appUpdateManager.check(language)
                runOnUiThread {
                    if (
                        generation != softwareUpdateGeneration ||
                        isFinishing ||
                        isDestroyed
                    ) {
                        return@runOnUiThread
                    }
                    when (result) {
                        AppUpdateCheckResult.Disabled -> {
                            softwareUpdateState = SoftwareUpdateState.IDLE
                        }
                        is AppUpdateCheckResult.Success -> when (val decision = result.decision) {
                            is AppUpdateDecision.Available -> {
                                softwareUpdateRelease = decision.release
                                softwareUpdateState = SoftwareUpdateState.AVAILABLE
                            }
                            is AppUpdateDecision.UpToDate -> {
                                softwareUpdateRelease = decision.release
                                softwareUpdateState = SoftwareUpdateState.UP_TO_DATE
                            }
                            is AppUpdateDecision.Unsupported -> {
                                softwareUpdateRelease = decision.release
                                softwareUpdateState = SoftwareUpdateState.UNSUPPORTED
                            }
                        }
                        is AppUpdateCheckResult.Failure -> {
                            softwareUpdateFailure = result.kind
                            softwareUpdateState = SoftwareUpdateState.FAILED
                        }
                    }
                    renderSoftwareUpdateIfVisible()
                }
            },
            "geekplay-update-check",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun confirmSoftwareUpdateDownload() {
        val release = softwareUpdateRelease ?: return
        val detail = buildString {
            if (release.releaseNotes.isNotBlank()) {
                appendLine(release.releaseNotes)
                appendLine()
            }
            append(
                getString(
                    R.string.software_update_download_size,
                    release.sizeBytes / (1024.0 * 1024.0),
                ),
            )
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.software_update_dialog_title, release.versionName))
            .setMessage(detail)
            .setPositiveButton(R.string.software_update_download) { _, _ ->
                downloadSoftwareUpdate(release)
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    private fun downloadSoftwareUpdate(release: AppUpdateRelease) {
        softwareUpdateGeneration += 1
        val generation = softwareUpdateGeneration
        softwareUpdateState = SoftwareUpdateState.DOWNLOADING
        softwareUpdateApk = null
        softwareUpdateFailure = null
        softwareUpdateProgress = 0
        renderSoftwareUpdateIfVisible()
        Thread(
            {
                var lastReportedProgress = -10
                val result = appUpdateManager.download(release) { downloaded, expected ->
                    val progress = if (expected <= 0) {
                        0
                    } else {
                        ((downloaded * 100L) / expected).toInt().coerceIn(0, 100)
                    }
                    if (progress == 100 || progress >= lastReportedProgress + 10) {
                        lastReportedProgress = progress
                        runOnUiThread {
                            if (
                                generation == softwareUpdateGeneration &&
                                softwareUpdateState == SoftwareUpdateState.DOWNLOADING &&
                                !isFinishing &&
                                !isDestroyed
                            ) {
                                softwareUpdateProgress = progress
                                renderSoftwareUpdateIfVisible()
                            }
                        }
                    }
                }
                runOnUiThread {
                    if (
                        generation != softwareUpdateGeneration ||
                        isFinishing ||
                        isDestroyed
                    ) {
                        return@runOnUiThread
                    }
                    when (result) {
                        is AppUpdateDownloadResult.Success -> {
                            softwareUpdateApk = result.apk
                            softwareUpdateProgress = 100
                            softwareUpdateState = SoftwareUpdateState.READY_TO_INSTALL
                        }
                        is AppUpdateDownloadResult.Failure -> {
                            softwareUpdateFailure = result.kind
                            softwareUpdateState = SoftwareUpdateState.FAILED
                        }
                    }
                    renderSoftwareUpdateIfVisible()
                }
            },
            "geekplay-update-download",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun installDownloadedSoftwareUpdate() {
        val apk = softwareUpdateApk ?: run {
            softwareUpdateFailure = AppUpdateFailureKind.INVALID_APK
            softwareUpdateState = SoftwareUpdateState.FAILED
            renderSoftwareUpdateIfVisible()
            return
        }
        when (val action = appUpdateManager.installAction(apk)) {
            is AppUpdateInstallAction.LaunchInstaller -> {
                runCatching { startActivity(action.intent) }.onFailure {
                    softwareUpdateFailure = AppUpdateFailureKind.INVALID_APK
                    softwareUpdateState = SoftwareUpdateState.FAILED
                    renderSoftwareUpdateIfVisible()
                }
            }
            is AppUpdateInstallAction.RequestUnknownSourcesPermission -> {
                softwareUpdateState = SoftwareUpdateState.PERMISSION_REQUIRED
                renderSoftwareUpdateIfVisible()
                runCatching { startActivity(action.intent) }.onFailure {
                    softwareUpdateFailure = AppUpdateFailureKind.INVALID_APK
                    softwareUpdateState = SoftwareUpdateState.FAILED
                    renderSoftwareUpdateIfVisible()
                }
            }
            is AppUpdateInstallAction.Failure -> {
                softwareUpdateFailure = AppUpdateFailureKind.INVALID_APK
                softwareUpdateState = SoftwareUpdateState.FAILED
                renderSoftwareUpdateIfVisible()
            }
        }
    }

    private fun renderSoftwareUpdateIfVisible() {
        if (
            page == "settings" &&
            settingsCategory == SettingsCategory.SYSTEM &&
            !isFinishing &&
            !isDestroyed
        ) {
            render()
        }
    }

    private fun buildWideCarPlayIdentitySettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.carplay_identity))
        wideSection(parent, getString(R.string.carplay_vehicle_name)) {
            editableSetting(
                it,
                getString(R.string.carplay_vehicle_name),
                AirPlayPersistence.loadCarPlayVehicleName(this),
            ) { value ->
                AirPlayPersistence.saveCarPlayVehicleName(this, value)
            }
        }
        wideSection(parent, getString(R.string.carplay_vehicle_icon)) {
            carPlayVehicleIconControls(it)
        }
    }

    private fun buildWideDiagnosticsMaintenanceSettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.diagnostics_maintenance))
        wideSection(parent, getString(R.string.carplay_diagnostics)) {
            toggle(
                it,
                getString(R.string.media_metrics),
                getString(R.string.media_metrics_description),
                AirPlayPersistence.loadMediaMetricsEnabled(this),
            ) { enabled -> AirPlayPersistence.saveMediaMetricsEnabled(this, enabled) }
            toggle(
                it,
                getString(R.string.audio_diagnostics),
                getString(R.string.audio_diagnostics_description),
                AirPlayPersistence.loadAudioDiagnosticsEnabled(this),
            ) { enabled -> AirPlayPersistence.saveAudioDiagnosticsEnabled(this, enabled) }
        }
        if (headUnitCapabilities.gocFirmwareManagement) {
            wideSection(parent, getString(R.string.head_unit_diagnostics)) {
                rootProbeControl(it)
            }
        }
        if (
            headUnitCapabilities.gocFirmwareManagement &&
            (gocFirmwareSnapshot?.canRestore == true || gocFirmwareOperationDetail != null)
        ) {
            wideSection(parent, getString(R.string.maintenance)) {
                if (gocFirmwareSnapshot?.canRestore == true) {
                    it.addView(
                        button(getString(R.string.goc_restore_button), false) {
                            confirmGocRestore()
                        }.apply {
                            isEnabled = !gocFirmwareOperationInProgress &&
                                !hasProjectionSession()
                            alpha = if (isEnabled) 1f else 0.52f
                        },
                        matchButton(0, 60),
                    )
                    it.addView(
                        label(getString(R.string.goc_restore_description), 14, MUTED).apply {
                            setPadding(0, dp(8), 0, 0)
                        },
                    )
                }
                gocFirmwareOperationDetail?.let { detail ->
                    it.addView(
                        label(
                            getString(
                                if (gocFirmwareOperationFailed) {
                                    R.string.goc_operation_failed
                                } else {
                                    R.string.goc_operation_success
                                },
                                detail,
                            ),
                            14,
                            if (gocFirmwareOperationFailed) WARNING else ACCENT,
                        ).apply { setPadding(0, dp(8), 0, 0) },
                    )
                }
            }
        }
        wideSection(parent, getString(R.string.diagnostic_report)) {
            exportButton = button(
                getString(
                    if (exportInProgress) R.string.saving_report else R.string.save_diagnostic_report,
                ),
                false,
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    exportDiagnostics()
                } else {
                    chooseReportDestination()
                }
            }.apply { isEnabled = !exportInProgress }
            it.addView(exportButton, matchButton(0, 60))
        }
    }

    private fun settingsSubpageEntry(
        parent: LinearLayout,
        title: Int,
        description: Int,
        targetPage: String,
        beforeOpen: () -> Unit = {},
    ) {
        parent.addView(
            button(getString(title), false) {
                beforeOpen()
                page = targetPage
                render()
            },
            matchButton(0, 60),
        )
        parent.addView(label(getString(description), 14, MUTED).apply {
            setPadding(0, dp(8), 0, dp(12))
        })
        parent.addView(
            divider(),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1),
            ).apply { bottomMargin = dp(12) },
        )
    }

    private fun carPlayVehicleIconControls(parent: LinearLayout) {
        detailValue(
            parent,
            getString(R.string.carplay_vehicle_icon),
            getString(
                if (AirPlayPersistence.loadCustomAirPlayIconFile(this) != null) {
                    R.string.custom_icon_status
                } else {
                    R.string.default_icon_status
                },
            ),
        )
        parent.addView(
            button(getString(R.string.choose_image), false) {
                imagePicker.launch("image/*")
            },
            matchButton(8, 56),
        )
        parent.addView(
            button(getString(R.string.default_icon), false) {
                AirPlayPersistence.clearCustomAirPlayIcon(this)
                render()
            },
            matchButton(8, 56),
        )
    }

    private fun safeAreaControls(parent: LinearLayout) {
        parent.addView(
            button(getString(R.string.safe_area), false) {
                openSafeAreaEditor()
            },
            matchButton(0, 56),
        )
        parent.addView(
            button(getString(R.string.reset_safe_area), false) {
                resetSafeArea()
            },
            matchButton(8, 56),
        )
    }

    private fun openSafeAreaEditor() {
        val detected = AirPlayPersistence.loadMaximumDetectedDisplay(this)
        val width = detected.first.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val height = detected.second.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        if (width <= 0 || height <= 0) return
        safeAreaEditorActive = true
        val editor = SafeAreaEditorView(this)
        val initial = AirPlayPersistence.loadSafeAreaRect(this, width, height)
            ?: com.shilapi.xcertplay.airplay.AirPlaySafeArea.default(width, height)
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(
                editor,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        val controls = row().apply {
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(12), dp(24), dp(16))
            addView(
                button(getString(R.string.common_cancel), false) {
                    safeAreaEditorActive = false
                    render()
                },
                LinearLayout.LayoutParams(0, dp(56), 1f),
            )
            addView(
                button(getString(R.string.common_save), true) {
                    val rect = editor.currentRectForSource() ?: return@button
                    AirPlayPersistence.saveSafeAreaRect(this@GeekPlayActivity, width, height, rect)
                    safeAreaEditorActive = false
                    render()
                },
                LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(12) },
            )
        }
        root.addView(
            controls,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
        setContentView(root)
        editor.post { editor.setRect(initial, width, height) }
    }

    private fun resetSafeArea() {
        val detected = AirPlayPersistence.loadMaximumDetectedDisplay(this)
        val width = detected.first.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val height = detected.second.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        if (width <= 0 || height <= 0) return
        AirPlayPersistence.clearSafeAreaRect(this, width, height)
        toast(getString(R.string.safe_area_reset))
    }


    private fun buildWideWirelessSettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.wireless_settings))
        if (headUnitCapabilities.isGkui) {
            lateinit var softApSwitch: Switch
            softApSwitch = toggle(
                parent,
                getString(R.string.wifi_softap_prefer_5ghz),
                getString(R.string.wifi_softap_prefer_5ghz_description),
                AirPlayPersistence.loadWifiSoftApPreferFiveGhz(this),
            ) { enabled ->
                if (enabled) {
                    verifyWifi5GhzSwitch(
                        control = softApSwitch,
                        probe = {
                            val verifyResult = com.shilapi.xcertplay.network
                                .E01SoftApBandOverride(applicationContext).verify()
                            when (verifyResult) {
                                com.shilapi.xcertplay.network.E01SoftApBandOverride.VerifyResult.Supported ->
                                    Wifi5GhzVerify.Supported
                                com.shilapi.xcertplay.network.E01SoftApBandOverride.VerifyResult.NotGkui ->
                                    Wifi5GhzVerify.Failed("non-GKUI")
                                is com.shilapi.xcertplay.network.E01SoftApBandOverride.VerifyResult.Failed ->
                                    Wifi5GhzVerify.Failed(verifyResult.reason)
                            }
                        },
                        onResolved = { supported ->
                            AirPlayPersistence.saveWifiSoftApPreferFiveGhz(this, supported)
                        },
                    )
                } else {
                    AirPlayPersistence.saveWifiSoftApPreferFiveGhz(this, false)
                    toast(getString(R.string.wifi_5ghz_disabled_toast))
                }
            }
            lateinit var p2pSwitch: Switch
            p2pSwitch = toggle(
                parent,
                getString(R.string.wifi_direct_prefer_5ghz),
                getString(R.string.wifi_direct_prefer_5ghz_description),
                AirPlayPersistence.loadWifiDirectPreferFiveGhz(this),
            ) { enabled ->
                if (enabled) {
                    verifyWifi5GhzSwitch(
                        control = p2pSwitch,
                        probe = {
                            val verifyResult = com.shilapi.xcertplay.network
                                .E01P2pBandOverride(applicationContext).verify()
                            when (verifyResult) {
                                com.shilapi.xcertplay.network.E01P2pBandOverride.VerifyResult.Supported ->
                                    Wifi5GhzVerify.Supported
                                com.shilapi.xcertplay.network.E01P2pBandOverride.VerifyResult.NotGkui ->
                                    Wifi5GhzVerify.Failed("non-GKUI")
                                is com.shilapi.xcertplay.network.E01P2pBandOverride.VerifyResult.Failed ->
                                    Wifi5GhzVerify.Failed(verifyResult.reason)
                            }
                        },
                        onResolved = { supported ->
                            AirPlayPersistence.saveWifiDirectPreferFiveGhz(this, supported)
                        },
                    )
                } else {
                    AirPlayPersistence.saveWifiDirectPreferFiveGhz(this, false)
                    toast(getString(R.string.wifi_5ghz_disabled_toast))
                }
            }
        }
        if (
            AirPlayPersistence.loadEffectiveWirelessProjectionMode(this) ==
            WirelessProjectionMode.CARLIFE
        ) {
            val networkMode =
                AirPlayPersistence.loadWirelessCarLifeNetworkMode(this)
            val bluetoothBackend = WirelessBluetoothBackendResolver.type(this)
            val unavailable =
                networkMode == WirelessHotspotMode.WIFI_P2P &&
                    bluetoothBackend == WirelessBluetoothBackendType.UNAVAILABLE
            val permissionRequired =
                networkMode == WirelessHotspotMode.WIFI_P2P &&
                    bluetoothBackend == WirelessBluetoothBackendType.ANDROID_RFCOMM &&
                    !hasBluetoothConnectPermission(this)
            val message = when (networkMode) {
                WirelessHotspotMode.HEAD_UNIT_HOTSPOT ->
                    if (headUnitCapabilities.legacySoftAp) {
                        R.string.wireless_carlife_hotspot_instruction
                    } else {
                        R.string.wireless_carlife_hotspot_manual_instruction
                    }
                WirelessHotspotMode.WIFI_P2P ->
                    when {
                        unavailable -> R.string.wireless_bluetooth_unavailable
                        permissionRequired -> R.string.host_nearby_help
                        else -> R.string.android_bluetooth_connection_required
                    }
            }
            parent.addView(
                label(
                    getString(message),
                    15,
                    if (unavailable) WARNING else MUTED,
                ),
            )
            if (networkMode == WirelessHotspotMode.WIFI_P2P) {
                if (!unavailable) {
                    parent.addView(
                        label(
                            getString(
                                R.string.wireless_bluetooth_backend,
                                bluetoothBackend.label,
                            ),
                            14,
                            MUTED,
                        ).apply { setPadding(0, dp(12), 0, 0) },
                    )
                    if (permissionRequired) {
                        parent.addView(
                            button(getString(R.string.grant_bluetooth_permission), true) {
                                requestBluetoothConnectPermission(
                                    WirelessPermissionContinuation.NONE,
                                )
                            },
                            matchButton(16, 60),
                        )
                    } else {
                        detectConnectedIphoneCandidates()
                    }
                }
                rememberedWirelessCarLifeDeviceList(parent)
            }
            return
        }
        val bluetoothBackend = WirelessBluetoothBackendResolver.type(this)
        if (bluetoothBackend == WirelessBluetoothBackendType.UNAVAILABLE) {
            parent.addView(label(getString(R.string.wireless_bluetooth_unavailable), 18, WARNING, true))
            parent.addView(label(getString(R.string.wireless_bluetooth_unavailable_detail), 15, MUTED).apply {
                setPadding(0, dp(10), 0, 0)
            })
            return
        }
        parent.addView(
            label(
                getString(R.string.wireless_bluetooth_backend, bluetoothBackend.label),
                14,
                MUTED,
            ),
        )
        if (
            bluetoothBackend == WirelessBluetoothBackendType.ANDROID_RFCOMM &&
            !hasBluetoothConnectPermission(this)
        ) {
            parent.addView(
                button(getString(R.string.grant_bluetooth_permission), true) {
                    requestBluetoothConnectPermission(WirelessPermissionContinuation.NONE)
                },
                matchButton(16, 60),
            )
            return
        }
        val hotspotMode = AirPlayPersistence.loadWirelessHotspotMode(this)
        startWirelessLookupsIfNeeded(hotspotMode)

        when (hotspotMode) {
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT -> if (
                headUnitCapabilities.legacySoftAp
            ) {
                automaticLookupStatus(
                    parent = parent,
                    state = hotspotLookupState,
                    loadingText = R.string.head_unit_hotspot_detecting,
                    readyText = R.string.head_unit_hotspot_detected,
                    failedText = R.string.head_unit_hotspot_not_found,
                )
            } else {
                parent.addView(
                    label(
                        getString(R.string.manual_user_hotspot_description),
                        14,
                        MUTED,
                    ).apply { setPadding(0, dp(12), 0, dp(8)) },
                )
                parent.addView(
                    button(getString(R.string.open_network_settings), false) {
                        openSystem(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                    },
                    matchButton(0, 56),
                )
                parent.addView(
                    button(getString(R.string.edit_hotspot_information), false) {
                        showManualHeadUnitHotspotDialog()
                    },
                    matchButton(10, 56),
                )
            }
            WirelessHotspotMode.WIFI_P2P -> parent.addView(
                label(getString(R.string.wifi_direct_persistent_description), 14, MUTED).apply {
                    setPadding(0, dp(12), 0, 0)
                },
            )
        }
        rememberedWirelessCarPlayDeviceList(parent)
    }

    private fun wirelessConfigurationReady(
        hotspotMode: WirelessHotspotMode,
        bluetoothAddress: String,
    ): Boolean {
        val backend = WirelessBluetoothBackendResolver.type(this)
        if (backend == WirelessBluetoothBackendType.UNAVAILABLE) return false
        if (
            backend == WirelessBluetoothBackendType.ANDROID_RFCOMM &&
            !hasBluetoothConnectPermission(this)
        ) {
            return false
        }
        if (
            hotspotMode == WirelessHotspotMode.HEAD_UNIT_HOTSPOT &&
            headUnitCapabilities.legacySoftAp &&
            hotspotLookupState == AutomaticLookupState.LOADING
        ) {
            return false
        }
        val wirelessConfigured = CarPlayTransportPolicy.hasWirelessConfiguration(
            hotspotMode = hotspotMode,
            bluetoothAddress = bluetoothAddress,
            hotspotSsid = AirPlayPersistence.loadManualHotspotSsid(this),
            hotspotPassphrase = AirPlayPersistence.loadManualHotspotPassphrase(this),
            hotspotSecurity = AirPlayPersistence.loadManualHotspotSecurity(this),
        )
        return CarPlayTransportPolicy.select(
            wiredEnabled = AirPlayPersistence.loadWiredEnabled(this),
            wirelessEnabled = true,
            wiredIphoneAttached = wiredProjectionTarget() != UsbProjectionTarget.NONE,
            wirelessConfigured = wirelessConfigured,
        ) == CarPlayLaunchMode.WIRELESS
    }

    private fun wiredProjectionTarget(): UsbProjectionTarget {
        val mode = AirPlayPersistence.loadEffectiveWiredProjectionMode(this)
        val targets = (getSystemService(Context.USB_SERVICE) as? UsbManager)
            ?.deviceList
            ?.values
            ?.map {
                UsbProjectionDeviceClassifier.classifyAttachment(
                    device = it,
                    routingMode = mode.routingMode(),
                    expectedAccessoryTarget = when {
                        CarLifeUsbTransition.isExpected(this) ->
                            UsbProjectionTarget.CARLIFE
                        else -> UsbProjectionTarget.NONE
                    },
                )
            }
            .orEmpty()
            .filter(mode::allows)
        return when {
            UsbProjectionTarget.CARPLAY in targets -> UsbProjectionTarget.CARPLAY
            UsbProjectionTarget.CARLIFE in targets -> UsbProjectionTarget.CARLIFE
            else -> UsbProjectionTarget.NONE
        }
    }

    private fun wirelessCandidateRow(
        parent: LinearLayout,
        device: WirelessBluetoothDevice,
    ) {
        val selected = selectedWirelessCandidateAddress == device.address
        val remembered = AirPlayPersistence.loadWirelessCarPlayDevices(this)
            .any { it.address == device.address }
        val line = row().apply {
            isSelected = selected
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(66)
            setPadding(dp(12), dp(8), dp(14), dp(8))
            background = rounded(
                if (selected) SURFACE else BG,
                if (selected) ACCENT else BORDER,
                radiusDp = 8,
            )
            isClickable = true
            isFocusable = true
            setOnClickListener {
                selectedWirelessCandidateAddress = device.address
                render()
            }
        }
        line.addView(
            RadioButton(this).apply {
                isChecked = selected
                isClickable = false
                isFocusable = false
                buttonTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(ACCENT, MUTED),
                )
            },
            LinearLayout.LayoutParams(dp(42), dp(48)),
        )
        line.addView(
            column().apply {
                addView(
                    label(
                        device.name.ifBlank { getString(R.string.unnamed_iphone) },
                        17,
                        if (selected) ACCENT else TEXT,
                        true,
                    ),
                )
                addView(label(device.address, 12, MUTED))
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        if (remembered) {
            line.addView(label(getString(R.string.remembered_device), 12, ACCENT, true))
        }
        parent.addView(
            line,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) },
        )
    }

    private fun rememberedWirelessCarPlayDeviceList(parent: LinearLayout) {
        val devices = AirPlayPersistence.loadWirelessCarPlayDevices(this)
            .map { RememberedWirelessDeviceRow(it.address, it.name) }
        rememberedWirelessDeviceList(
            parent = parent,
            title = R.string.remembered_iphones,
            description = R.string.remembered_iphones_description,
            empty = R.string.no_remembered_iphones,
            unnamed = R.string.unnamed_iphone,
            devices = devices,
        ) { address ->
            AirPlayPersistence.forgetWirelessCarPlayDevice(this, address)
            if (selectedWirelessCandidateAddress == address) {
                selectedWirelessCandidateAddress = null
            }
        }
    }

    private fun rememberedWirelessCarLifeDeviceList(parent: LinearLayout) {
        val devices = AirPlayPersistence.loadWirelessCarLifeDevices(this)
            .map { RememberedWirelessDeviceRow(it.address, it.name) }
        rememberedWirelessDeviceList(
            parent = parent,
            title = R.string.remembered_android_phones,
            description = R.string.remembered_android_phones_description,
            empty = R.string.no_remembered_android_phones,
            unnamed = R.string.unnamed_android_phone,
            devices = devices,
        ) { address ->
            AirPlayPersistence.forgetWirelessCarLifeDevice(this, address)
            if (selectedWirelessCarLifeCandidateAddress == address) {
                selectedWirelessCarLifeCandidateAddress = null
            }
        }
    }

    private fun rememberedWirelessDeviceList(
        parent: LinearLayout,
        title: Int,
        description: Int,
        empty: Int,
        unnamed: Int,
        devices: List<RememberedWirelessDeviceRow>,
        forget: (String) -> Unit,
    ) {
        parent.addView(label(getString(title), 15, TEXT, true).apply {
            setPadding(0, dp(22), 0, dp(4))
        })
        parent.addView(
            label(getString(description), 13, MUTED).apply {
                setPadding(0, 0, 0, dp(8))
            },
        )
        if (devices.isEmpty()) {
            parent.addView(label(getString(empty), 13, MUTED))
            return
        }
        devices.forEach { device ->
            val address = device.address
            val name = device.name
            val connected = connectedIphoneCandidates.any {
                it.address.equals(address, ignoreCase = true)
            }
            val line = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(64)
                setPadding(dp(14), dp(8), dp(10), dp(8))
                background = rounded(BG, BORDER, radiusDp = 8)
            }
            line.addView(
                column().apply {
                    addView(
                        label(
                            name.ifBlank { getString(unnamed) },
                            17,
                            TEXT,
                            true,
                        ),
                    )
                    addView(
                        label(
                            getString(
                                if (connected) {
                                    R.string.bluetooth_connected_device_summary
                                } else {
                                    R.string.bluetooth_saved_device_summary
                                },
                                address,
                            ),
                            12,
                            if (connected) ACCENT else MUTED,
                        ),
                    )
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            line.addView(
                button(getString(R.string.forget_device), false) {
                    forget(address)
                    render()
                },
                LinearLayout.LayoutParams(dp(112), dp(48)),
            )
            parent.addView(
                line,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(8) },
            )
        }
    }

    private fun automaticLookupStatus(
        parent: LinearLayout,
        state: AutomaticLookupState,
        loadingText: Int,
        readyText: Int,
        failedText: Int,
    ) {
        val text = when (state) {
            AutomaticLookupState.IDLE,
            AutomaticLookupState.LOADING -> loadingText
            AutomaticLookupState.READY -> readyText
            AutomaticLookupState.FAILED -> failedText
        }
        val color = when (state) {
            AutomaticLookupState.READY -> ACCENT
            AutomaticLookupState.FAILED -> WARNING
            else -> MUTED
        }
        parent.addView(
            label(getString(text), 13, color).apply {
                setPadding(0, dp(8), 0, 0)
            },
        )
    }

    private fun editableSetting(
        parent: LinearLayout,
        title: String,
        value: String,
        password: Boolean = false,
        numeric: Boolean = false,
        editable: Boolean = true,
        save: (String) -> Unit,
    ) {
        parent.addView(label(title, 14, MUTED).apply { setPadding(0, dp(12), 0, dp(6)) })
        val input = EditText(this).apply {
            setText(value)
            setTextColor(TEXT)
            setHintTextColor(MUTED)
            textSize = 17f
            setSingleLine(true)
            setPadding(dp(12), 0, dp(12), 0)
            background = rounded(BG, BORDER, radiusDp = 8)
            isEnabled = editable
            alpha = if (editable) 1f else 0.76f
            if (password) {
                inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else if (numeric) {
                inputType = InputType.TYPE_CLASS_NUMBER
            }
            addTextChangedListener(
                object : android.text.TextWatcher {
                    override fun beforeTextChanged(
                        text: CharSequence?,
                        start: Int,
                        count: Int,
                        after: Int,
                    ) = Unit

                    override fun onTextChanged(
                        text: CharSequence?,
                        start: Int,
                        before: Int,
                        count: Int,
                    ) = Unit

                    override fun afterTextChanged(text: android.text.Editable?) {
                        save(text?.toString().orEmpty())
                    }
                },
            )
        }
        parent.addView(
            input,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)),
        )
    }

    private fun startWirelessLookupsIfNeeded(hotspotMode: WirelessHotspotMode) {
        detectConnectedIphoneCandidates()
        if (
            hotspotMode == WirelessHotspotMode.HEAD_UNIT_HOTSPOT &&
            headUnitCapabilities.legacySoftAp
        ) {
            detectHeadUnitHotspot()
        }
    }

    private fun detectConnectedIphoneCandidates() {
        val backend = WirelessBluetoothBackendResolver.type(this)
        if (
            backend == WirelessBluetoothBackendType.ANDROID_RFCOMM &&
            !hasBluetoothConnectPermission(this)
        ) {
            iphoneLookupState = AutomaticLookupState.IDLE
            connectedIphoneCandidates = emptyList()
            return
        }
        if (iphoneLookupState != AutomaticLookupState.IDLE) return
        iphoneLookupState = AutomaticLookupState.LOADING
        val generation = ++iphoneLookupGeneration
        Thread(
            {
                val result = runCatching {
                    WirelessBluetoothBackendResolver.resolve(this).use { it.devices() }
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (generation != iphoneLookupGeneration) return@runOnUiThread
                    val devices = result.getOrNull()
                    if (devices == null) {
                        iphoneLookupState = AutomaticLookupState.FAILED
                        connectedIphoneCandidates = emptyList()
                    } else {
                        iphoneLookupState = AutomaticLookupState.READY
                        connectedIphoneCandidates = devices
                        selectedWirelessCandidateAddress =
                            CarPlayTransportPolicy.selectWirelessCandidate(
                                connectedDevices = devices,
                                selectedAddress = selectedWirelessCandidateAddress,
                                rememberedAddress =
                                    AirPlayPersistence.loadWirelessBluetoothAddress(this),
                            )?.address
                        selectedWirelessCarLifeCandidateAddress =
                            CarPlayTransportPolicy.selectWirelessCandidate(
                                connectedDevices = devices,
                                selectedAddress =
                                    selectedWirelessCarLifeCandidateAddress,
                                rememberedAddress =
                                    AirPlayPersistence
                                        .loadWirelessCarLifeBluetoothAddress(this),
                            )?.address
                    }
                    render()
                }
            },
            "geekplay-iphone-candidates",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun registerWirelessBluetoothReceiver() {
        if (!WirelessBluetoothBackendResolver.isAvailable(this)) return
        if (wirelessBluetoothReceiverRegistered) return
        wirelessBluetoothReceiverRegistered = runCatching {
            ContextCompat.registerReceiver(
                this,
                wirelessBluetoothReceiver,
                WirelessBluetoothConnectionBroadcasts.intentFilter(),
                Manifest.permission.BLUETOOTH,
                handler,
                ContextCompat.RECEIVER_EXPORTED,
            )
        }.isSuccess
    }

    private fun unregisterWirelessBluetoothReceiver() {
        if (!wirelessBluetoothReceiverRegistered) return
        runCatching { unregisterReceiver(wirelessBluetoothReceiver) }
        wirelessBluetoothReceiverRegistered = false
    }

    private fun scheduleWirelessCandidateRefresh() {
        handler.removeCallbacks(refreshWirelessCandidates)
        handler.postDelayed(refreshWirelessCandidates, BLUETOOTH_PROFILE_SETTLE_MILLIS)
    }

    private fun detectHeadUnitHotspot() {
        if (!headUnitCapabilities.legacySoftAp) return
        if (hotspotLookupState != AutomaticLookupState.IDLE) return
        hotspotLookupState = AutomaticLookupState.LOADING
        Thread(
            {
                val snapshot = runCatching {
                    com.shilapi.xcertplay.network.WifiApConfigurationLookup(this).read()
                }.getOrNull()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (snapshot == null) {
                        hotspotLookupState = AutomaticLookupState.FAILED
                    } else {
                        AirPlayPersistence.saveManualHotspotSsid(this, snapshot.ssid)
                        AirPlayPersistence.saveManualHotspotPassphrase(this, snapshot.passphrase)
                        AirPlayPersistence.saveManualHotspotSecurity(this, snapshot.security)
                        snapshot.band?.let {
                            AirPlayPersistence.saveManualHotspotBand(this, it)
                        }
                        snapshot.channel?.let {
                            AirPlayPersistence.saveManualHotspotChannel(this, it)
                        }
                        hotspotLookupState = AutomaticLookupState.READY
                    }
                    render()
                }
            },
            "geekplay-hotspot-detect",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun wideTitle(parent: LinearLayout, title: String) {
        parent.addView(
            label(title, 28, TEXT, true),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(18) },
        )
    }

    private fun wideSection(
        parent: LinearLayout,
        title: String,
        build: (LinearLayout) -> Unit,
    ) {
        parent.addView(label(title, 15, ACCENT, true).apply {
            letterSpacing = .08f
            setPadding(0, dp(6), 0, dp(10))
        })
        val content = column()
        build(content)
        parent.addView(content)
        parent.addView(
            divider(),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1),
            ).apply {
                topMargin = dp(16)
                bottomMargin = dp(12)
            },
        )
    }

    private fun refreshGocFirmwareInfo() {
        if (!headUnitCapabilities.gocFirmwareManagement) {
            gocFirmwareSnapshot = null
            gocFirmwareLoading = false
            return
        }
        if (gocFirmwareLoading || gocFirmwareOperationInProgress) return
        gocFirmwareLoading = true
        render()
        Thread(
            {
                val snapshot = E01GocFirmwareManager.inspect(applicationContext)
                runOnUiThread {
                    gocFirmwareLoading = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    gocFirmwareSnapshot = snapshot
                    if (isDiagnosticsMaintenancePage()) render()
                }
            },
            "geekplay-goc-inspect",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun confirmGocRestore() {
        if (!headUnitCapabilities.gocFirmwareManagement) return
        AlertDialog.Builder(this)
            .setTitle(R.string.goc_restore_confirm_title)
            .setMessage(R.string.goc_restore_confirm_message)
            .setPositiveButton(R.string.goc_restore_button) { _, _ ->
                restoreOriginalGoc()
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    private fun restoreOriginalGoc() {
        if (!headUnitCapabilities.gocFirmwareManagement) return
        if (gocFirmwareOperationInProgress) return
        gocFirmwareOperationInProgress = true
        gocFirmwareOperationFailed = false
        gocFirmwareOperationDetail = null
        render()
        Thread(
            {
                val result = E01GocFirmwareManager.restore(applicationContext)
                val snapshot = E01GocFirmwareManager.inspect(applicationContext)
                runOnUiThread {
                    gocFirmwareOperationInProgress = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    gocFirmwareSnapshot = snapshot
                    when (result) {
                        is E01GocOperationResult.Success -> {
                            gocFirmwareOperationFailed = false
                            gocFirmwareOperationDetail = result.detail
                        }
                        is E01GocOperationResult.Failure -> {
                            gocFirmwareOperationFailed = true
                            gocFirmwareOperationDetail = result.detail
                        }
                    }
                    render()
                }
            },
            "geekplay-goc-restore",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun buildHeadUnitInfo(parent: LinearLayout) {
        val heading = row().apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(
            label(getString(R.string.head_info_title), 28, TEXT, true),
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        heading.addView(
            button(getString(R.string.head_info_refresh), false) { refreshHeadUnitInfo() }
                .apply { isEnabled = !headUnitInfoLoading },
            LinearLayout.LayoutParams(dp(160), dp(56)),
        )
        parent.addView(heading)
        parent.addView(label(getString(R.string.head_info_limits), 15, MUTED).apply {
            setPadding(0, dp(12), 0, dp(12))
        })
        val snapshot = headUnitInfoSnapshot
        parent.addView(label(
            when {
                headUnitInfoLoading -> getString(R.string.head_info_loading)
                headUnitInfoFailed -> getString(R.string.head_info_read_failed)
                snapshot != null -> getString(R.string.head_info_collected_at, snapshot.collectedAt)
                else -> getString(R.string.head_info_loading)
            },
            14,
            if (headUnitInfoFailed) WARNING else MUTED,
        ))
        buildGpsReceiverStatus(parent)
        buildMicrophoneHealthCheck(parent)
        buildPhoneStateDiagnostics(parent)
        buildAudioRouteDiagnostics(parent)
        snapshot?.sections?.forEach { section ->
            wideSection(parent, getString(section.title)) { rows ->
                addDiagnosticRows(rows, section.rows)
            }
        }
    }

    private fun buildGpsReceiverStatus(parent: LinearLayout) {
        wideSection(parent, getString(R.string.gps_receiver_status)) { content ->
            gpsStatusView = label("", 16, MUTED).apply {
                setPadding(0, dp(4), 0, 0)
            }
            content.addView(gpsStatusView)
            content.addView(label(getString(R.string.gps_status_description), 14, MUTED).apply {
                setPadding(0, dp(8), 0, 0)
            })
            startGpsStatusUpdates()
        }
    }

    private fun buildMicrophoneHealthCheck(parent: LinearLayout) {
        val sessionBusy = hasProjectionSession()
        wideSection(parent, getString(R.string.microphone_health_title)) { content ->
            content.addView(label(getString(R.string.microphone_health_description), 15, MUTED))
            content.addView(
                button(
                    getString(
                        if (microphoneHealthRunning) {
                            R.string.microphone_health_running
                        } else {
                            R.string.microphone_health_run
                        },
                    ),
                    false,
                ) {
                    requestMicrophoneHealthCheck()
                }.apply {
                    isEnabled = !microphoneHealthRunning && !sessionBusy
                    alpha = if (isEnabled) 1f else 0.52f
                },
                matchButton(12, 60),
            )
            content.addView(
                label(
                    when {
                        microphoneHealthRunning ->
                            getString(R.string.microphone_health_running)
                        sessionBusy -> getString(R.string.microphone_health_blocked)
                        microphoneHealthFailed -> getString(R.string.microphone_health_unavailable)
                        microphoneHealthSnapshot == null ->
                            getString(R.string.microphone_health_not_run)
                        else -> getString(
                            R.string.head_info_collected_at,
                            requireNotNull(microphoneHealthSnapshot).collectedAt,
                        )
                    },
                    14,
                    if (microphoneHealthFailed || sessionBusy) WARNING else MUTED,
                ).apply { setPadding(0, dp(8), 0, 0) },
            )
            microphoneHealthSnapshot?.rows(this)?.let { addDiagnosticRows(content, it) }
            content.addView(label(getString(R.string.microphone_health_limits), 13, MUTED).apply {
                setPadding(0, dp(8), 0, 0)
            })
        }
    }

    private fun buildPhoneStateDiagnostics(parent: LinearLayout) {
        wideSection(parent, getString(R.string.phone_diagnostics_title)) { content ->
            content.addView(label(getString(R.string.phone_diagnostics_description), 15, MUTED))
            addDiagnosticRows(content, CarPlayRuntimeDiagnosticSnapshot.phoneRows(this))
            content.addView(label(getString(R.string.phone_diagnostics_privacy), 13, MUTED).apply {
                setPadding(0, dp(8), 0, 0)
            })
        }
    }

    private fun buildAudioRouteDiagnostics(parent: LinearLayout) {
        wideSection(parent, getString(R.string.audio_route_diagnostics_title)) { content ->
            content.addView(
                label(getString(R.string.audio_route_diagnostics_description), 15, MUTED),
            )
            addDiagnosticRows(content, CarPlayRuntimeDiagnosticSnapshot.audioRows(this))
            content.addView(
                label(getString(R.string.audio_route_diagnostics_limits), 13, MUTED).apply {
                    setPadding(0, dp(8), 0, 0)
                },
            )
        }
    }

    private fun addDiagnosticRows(
        parent: LinearLayout,
        observations: List<HeadUnitInfoRow>,
    ) {
        observations.forEach { observation ->
            val line = row().apply {
                gravity = Gravity.TOP
                setPadding(0, dp(12), 0, dp(12))
            }
            line.addView(
                label(getString(observation.label), 15, MUTED).apply {
                    setPadding(0, 0, dp(24), 0)
                },
                LinearLayout.LayoutParams(0, -2, .32f),
            )
            line.addView(
                label(observation.value, 17, TEXT),
                LinearLayout.LayoutParams(0, -2, .68f),
            )
            parent.addView(line)
        }
    }

    private fun requestMicrophoneHealthCheck() {
        if (microphoneHealthRunning || hasProjectionSession()) return
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            microphoneHealthPendingPermission = true
            microphoneDiagnosticPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        startMicrophoneHealthCheck()
    }

    private fun startMicrophoneHealthCheck() {
        if (microphoneHealthRunning) return
        microphoneHealthRunning = true
        microphoneHealthFailed = false
        render()
        val diagnosticContext = AirPlayPersistence.loadAppLanguage(this).wrap(applicationContext)
        Thread({
            val result = runCatching {
                MicrophoneHealthProbe(diagnosticContext).run {
                    !hasProjectionSession()
                }
            }
            runOnUiThread {
                microphoneHealthRunning = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                microphoneHealthFailed = result.isFailure
                microphoneHealthSnapshot = result.getOrNull()
                if (page == PAGE_HEAD_UNIT_INFO) render()
            }
        }, "geekplay-microphone-health").apply { isDaemon = true; start() }
    }

    private fun refreshHeadUnitInfo() {
        if (headUnitInfoLoading) return
        headUnitInfoLoading = true
        headUnitInfoFailed = false
        render()
        val diagnosticContext = AirPlayPersistence.loadAppLanguage(this).wrap(applicationContext)
        Thread({
            val result = runCatching { HeadUnitDiagnostics(diagnosticContext).collect() }
            runOnUiThread {
                headUnitInfoLoading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                headUnitInfoFailed = result.isFailure
                headUnitInfoSnapshot = result.getOrNull()
                if (page == PAGE_HEAD_UNIT_INFO) render()
            }
        }, "geekplay-head-unit-info").apply { isDaemon = true; start() }
    }

    private fun detailValue(parent: LinearLayout, title: String, value: String) {
        val line = column().apply {
            setPadding(0, dp(12), 0, dp(12))
            addView(label(title, 14, MUTED))
            addView(label(value, 18, TEXT, true).apply { setPadding(0, dp(4), 0, 0) })
        }
        parent.addView(line)
        parent.addView(
            divider(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)),
        )
    }

    private fun divider(): View = View(this).apply { setBackgroundColor(BORDER) }

    private fun rootProbeControl(parent: LinearLayout) {
        val summary = label(
            getString(R.string.root_probe_idle_summary),
            13,
            MUTED,
        ).apply { setPadding(0, dp(6), 0, 0) }
        val trigger = button(getString(R.string.root_probe_run), false) {}
        trigger.setOnClickListener {
            trigger.isEnabled = false
            summary.setTextColor(MUTED)
            summary.text = getString(R.string.root_probe_running)
            Thread(
                {
                    val result =
                        com.shilapi.xcertplay.system.E01RootProbe.probe(applicationContext)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        val (message, color) = describeRootProbe(result)
                        summary.text = message
                        summary.setTextColor(color)
                        trigger.isEnabled = true
                    }
                },
                "geekplay-root-probe",
            ).apply {
                isDaemon = true
                start()
            }
        }
        parent.addView(trigger, matchButton(12, 56))
        parent.addView(summary)
    }

    private fun describeRootProbe(
        result: com.shilapi.xcertplay.system.E01RootProbe.Result,
    ): Pair<String, Int> = when (result) {
        is com.shilapi.xcertplay.system.E01RootProbe.Result.RootAvailable ->
            getString(R.string.root_probe_available) to ACCENT
        is com.shilapi.xcertplay.system.E01RootProbe.Result.NotRoot ->
            getString(R.string.root_probe_not_root, result.uid) to WARNING
        com.shilapi.xcertplay.system.E01RootProbe.Result.ServiceUnavailable ->
            getString(R.string.root_probe_service_unavailable) to WARNING
        is com.shilapi.xcertplay.system.E01RootProbe.Result.TransactionFailed ->
            getString(R.string.root_probe_transaction_failed, result.kind) to WARNING
        is com.shilapi.xcertplay.system.E01RootProbe.Result.CommandFailed ->
            getString(R.string.root_probe_command_failed) to WARNING
    }

    private fun about(content: LinearLayout) {
        content.addView(label(getString(R.string.app_name), 40, TEXT, true))
        content.addView(label(getString(R.string.about_tagline), 20, MUTED).apply { setPadding(0, dp(8), 0, dp(24)) })
        section(content, getString(R.string.public_preview_title, version())) { card ->
            card.addView(label(getString(R.string.about_preview_body), 17, TEXT))
        }
        section(content, getString(R.string.about_name_origin_title)) { card ->
            card.addView(
                label(
                    getString(
                        if (headUnitCapabilities.isGkui) {
                            R.string.about_name_origin_body
                        } else {
                            R.string.about_name_origin_body_generic
                        },
                    ),
                    16,
                    MUTED,
                ),
            )
        }
        section(content, getString(R.string.mfi_authentication_title)) { card ->
            card.addView(label(getString(R.string.mfi_authentication_body), 16, MUTED))
        }
        section(content, getString(R.string.author_title)) { card ->
            card.addView(
                label(getString(R.string.author_body), 16, ACCENT).apply {
                    android.text.util.Linkify.addLinks(this, android.text.util.Linkify.WEB_URLS)
                    movementMethod = android.text.method.LinkMovementMethod.getInstance()
                },
            )
        }
        section(content, getString(R.string.open_source_title)) { card ->
            card.addView(
                label(
                    getString(
                        if (headUnitCapabilities.isGkui) {
                            R.string.open_source_body
                        } else {
                            R.string.open_source_body_generic
                        },
                    ),
                    16,
                    MUTED,
                ),
            )
        }
    }

    private fun locationSettings(parent: LinearLayout) {
        val line = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        val text = column().apply {
            addView(label(getString(R.string.report_location_to_iphone), 18, TEXT, true))
            addView(label(getString(R.string.report_location_description), 14, MUTED).apply {
                setPadding(0, dp(6), dp(16), 0)
            })
        }
        line.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        val reportingSwitch = Switch(this).apply {
            contentDescription = getString(R.string.report_location_content_description)
            isChecked = AirPlayPersistence.loadLocationReportingEnabled(this@GeekPlayActivity)
            minHeight = dp(56)
            buttonTintList = ColorStateList.valueOf(ACCENT)
            setOnCheckedChangeListener { _, enabled ->
                onLocationReportingChanged(enabled)
            }
        }
        locationReportingSwitch = reportingSwitch
        line.addView(reportingSwitch)
        parent.addView(line)
    }

    private fun onLocationReportingChanged(enabled: Boolean) {
        AirPlayPersistence.saveLocationReportingEnabled(this, enabled)
        if (enabled && !hasFineLocationPermission()) {
            locationPermission.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
        }
    }

    private fun startGpsStatusUpdates() {
        if (gpsStatusSubscription != null) return
        gpsStatusView?.text = gpsStatusText(GpsStatusMonitor.currentSnapshot(this))
        gpsStatusSubscription = GpsStatusMonitor.observe(this) { snapshot ->
            gpsStatusView?.text = gpsStatusText(snapshot)
        }
    }

    private fun stopGpsStatusUpdates() {
        gpsStatusSubscription?.close()
        gpsStatusSubscription = null
    }

    private fun gpsStatusText(snapshot: GpsStatusSnapshot): String = buildString {
        append(
            getString(
                when (snapshot.state) {
                    GpsStatusState.PERMISSION_REQUIRED -> R.string.gps_status_permission_required
                    GpsStatusState.PROVIDER_DISABLED -> R.string.gps_status_provider_disabled
                    GpsStatusState.SEARCHING -> R.string.gps_status_searching
                    GpsStatusState.FIXED -> R.string.gps_status_fixed
                    GpsStatusState.UNAVAILABLE -> R.string.gps_status_unavailable
                },
            ),
        )
        if (snapshot.visibleSatelliteCount > 0) {
            append('\n')
            append(
                getString(
                    R.string.gps_status_satellites,
                    snapshot.visibleSatelliteCount,
                    snapshot.satellitesUsedInFix,
                ),
            )
        }
        GpsStatusFormatter.coordinates(snapshot)?.let { coordinates ->
            append('\n')
            append(getString(R.string.gps_status_coordinates, coordinates))
        }
    }

    private fun hasFineLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

    private fun iconSizeControl(parent: LinearLayout) {
        val presets = com.shilapi.xcertplay.airplay.CarPlayUiScale.presets
        fun localizedLabel(percent: Int) = getString(
            when (com.shilapi.xcertplay.airplay.CarPlayUiScale.sanitize(percent)) {
                75 -> R.string.ui_scale_smaller
                85 -> R.string.ui_scale_small
                115 -> R.string.ui_scale_large
                else -> R.string.ui_scale_default
            },
        )
        val control = button(
            getString(
                R.string.icon_text_size_summary,
                localizedLabel(AirPlayPersistence.loadUiScalePercent(this)),
            ),
            false,
        ) {}
        control.setOnClickListener {
            val current = AirPlayPersistence.loadUiScalePercent(this)
            var selection = presets.indexOf(current)
            AlertDialog.Builder(this).setTitle(R.string.icon_text_size_title)
                .setSingleChoiceItems(
                    arrayOf(
                        getString(R.string.ui_scale_smaller_option),
                        getString(R.string.ui_scale_small_option),
                        getString(R.string.ui_scale_default_option),
                        getString(R.string.ui_scale_large_option),
                    ),
                    selection,
                ) { _, index -> selection = index }
                .setPositiveButton(if (CarPlayBackgroundSession.hasSession()) R.string.common_apply_and_reconnect else R.string.common_save) { _, _ ->
                    val selected = presets[selection]
                    DisplayDiagnosticSnapshot.selection(this, current, selected,
                        selected != current && CarPlayBackgroundSession.hasSession())
                    AirPlayPersistence.saveUiScalePercent(this, selected)
                    control.text = getString(R.string.icon_text_size_summary, localizedLabel(selected))
                    if (selected != current && CarPlayBackgroundSession.hasSession()) {
                        connect()
                    }
                }.setNegativeButton(R.string.common_cancel, null).show()
        }
        parent.addView(control, matchButton(0, 60))
        parent.addView(label(getString(R.string.icon_text_size_description), 14, MUTED).apply {
            setPadding(0, dp(8), 0, dp(18))
        })
    }

    private fun audioOutputSetting(
        parent: LinearLayout,
        titleResource: Int,
        defaultStreamType: Int,
        loadStreamType: () -> Int,
        saveStreamType: (Int) -> Unit,
        previewStream: (Int) -> Unit,
        showDivider: Boolean = true,
    ) {
        val title = getString(titleResource)
        val currentValue = label("", 17, ACCENT, true)
        val control = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(68)
            setPadding(dp(16), 0, dp(10), 0)
            background = android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(0x335CD692),
                rounded(SURFACE, SURFACE, radiusDp = 8),
                null,
            )
            isClickable = true
            isFocusable = true
        }
        fun updateSummary(streamType: Int) {
            val streamLabel = getString(R.string.navigation_stream_option, streamType)
            currentValue.text = streamLabel
            control.contentDescription = "$title, $streamLabel"
        }
        control.addView(
            label(title, 18, TEXT, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        control.addView(currentValue)
        control.addView(
            label("\u203a", 30, MUTED, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(dp(32), dp(56)).apply { marginStart = dp(8) },
        )
        updateSummary(loadStreamType())
        control.setOnClickListener {
            showAudioStreamDialog(
                title = title,
                selectedStreamType = loadStreamType(),
                defaultStreamType = defaultStreamType,
                saveStreamType = saveStreamType,
                updateSummary = ::updateSummary,
                previewStream = previewStream,
            )
        }
        parent.addView(
            control,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(68),
            ).apply { bottomMargin = if (showDivider) dp(8) else 0 },
        )
    }

    private fun showAudioStreamDialog(
        title: String,
        selectedStreamType: Int,
        defaultStreamType: Int,
        saveStreamType: (Int) -> Unit,
        updateSummary: (Int) -> Unit,
        previewStream: (Int) -> Unit,
    ) {
        var pendingStreamType = selectedStreamType
        val streamButtons = mutableMapOf<Int, TextView>()
        fun applySelection(streamType: Int) {
            streamButtons.forEach { (candidate, view) ->
                val selected = candidate == streamType
                view.setTextColor(if (selected) BG else TEXT)
                view.background = android.graphics.drawable.RippleDrawable(
                    ColorStateList.valueOf(0x335CD692),
                    rounded(
                        if (selected) ACCENT else SURFACE,
                        if (selected) ACCENT else BORDER,
                        radiusDp = 8,
                    ),
                    null,
                )
            }
        }
        val content = column().apply {
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val perRow = if (resources.configuration.screenWidthDp >= 900) 5 else 4
        AudioOutputRoute.selectableStreamTypes.chunked(perRow).forEach { rowTypes ->
            val row = row().apply { setPadding(0, 0, 0, dp(8)) }
            rowTypes.forEachIndexed { index, streamType ->
                val cell = TextView(this).apply {
                    text = streamType.toString()
                    textSize = 18f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    gravity = Gravity.CENTER
                    setPadding(dp(8), 0, dp(8), 0)
                    minHeight = dp(56)
                    isClickable = true
                    isFocusable = true
                    contentDescription =
                        "$title, ${getString(R.string.navigation_stream_option, streamType)}"
                    setOnClickListener {
                        pendingStreamType = streamType
                        applySelection(streamType)
                    }
                }
                streamButtons[streamType] = cell
                val params = LinearLayout.LayoutParams(0, dp(58), 1f)
                if (index > 0) params.marginStart = dp(8)
                row.addView(cell, params)
            }
            repeat(perRow - rowTypes.size) {
                row.addView(
                    View(this),
                    LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                        marginStart = dp(8)
                    },
                )
            }
            content.addView(row)
        }
        val actions = row()
        actions.addView(
            button(getString(R.string.audio_output_restore_default), false) {
                pendingStreamType = defaultStreamType
                applySelection(pendingStreamType)
            },
            LinearLayout.LayoutParams(0, dp(60), 1f),
        )
        actions.addView(
            button(getString(R.string.audio_output_preview), true) {
                previewStream(pendingStreamType)
            },
            LinearLayout.LayoutParams(0, dp(60), 1f).apply { marginStart = dp(10) },
        )
        content.addView(
            actions,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(60),
            ).apply { topMargin = dp(4) },
        )
        applySelection(pendingStreamType)

        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(content)
            .setPositiveButton(R.string.common_save, null)
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dialog.setOnDismissListener {
            stopAudioChannelPreview()
            stopNavigationAudioTest()
        }
        dialog.show()
        val maximumWidth = (resources.displayMetrics.widthPixels - dp(64)).coerceAtLeast(1)
        dialog.window?.setLayout(
            minOf(dp(760), maximumWidth),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (pendingStreamType != selectedStreamType) {
                saveStreamType(pendingStreamType)
                updateSummary(pendingStreamType)
            }
            dialog.dismiss()
        }
    }

    private fun navigationAudioPolicyControl(parent: LinearLayout) {
        val isGkui = headUnitCapabilities.isGkui
        var reverting = false
        lateinit var control: Switch
        control = toggle(
            parent,
            getString(R.string.navigation_ducking),
            getString(
                if (isGkui) {
                    R.string.navigation_ducking_description_gkui
                } else {
                    R.string.navigation_ducking_description
                },
            ),
            NavigationAudioDuckingSettings.load(this, isGkui),
        ) { enabled ->
            if (!reverting &&
                !NavigationAudioDuckingSettings.save(this, isGkui, enabled)
            ) {
                reverting = true
                control.isChecked = !enabled
                reverting = false
                toast(getString(R.string.navigation_ducking_write_failed))
            }
        }
    }

    private fun steeringWheelControls(parent: LinearLayout) {
        var mappings = AirPlayPersistence.loadSteeringWheelKeyMappings(this)
        val controls = linkedMapOf<SteeringWheelCommand, Button>()
        fun refreshControls() {
            controls.forEach { (command, control) ->
                control.text = steeringWheelMappingSummary(command, mappings)
            }
        }
        SteeringWheelCommand.entries.forEachIndexed { index, command ->
            val control = button("", false) {
                showSteeringWheelLearnDialog(command, mappings) { updated ->
                    mappings = updated
                    AirPlayPersistence.saveSteeringWheelKeyMappings(this, updated)
                    refreshControls()
                }
            }
            controls[command] = control
            parent.addView(control, matchButton(if (index == 0) 0 else 10, 60))
        }
        refreshControls()
        parent.addView(
            button(getString(R.string.steering_wheel_reset), false) {
                AirPlayPersistence.resetSteeringWheelKeyMappings(this)
                mappings = AirPlayPersistence.loadSteeringWheelKeyMappings(this)
                refreshControls()
                toast(getString(R.string.steering_wheel_reset_done))
            },
            matchButton(16, 56),
        )
        parent.addView(
            label(
                getString(
                    if (headUnitCapabilities.geelyVoiceKey) {
                        R.string.steering_wheel_description
                    } else {
                        R.string.steering_wheel_description_standard
                    },
                ),
                14,
                MUTED,
            ).apply {
                setPadding(0, dp(12), 0, 0)
            },
        )
    }

    private fun showSteeringWheelLearnDialog(
        command: SteeringWheelCommand,
        mappings: SteeringWheelKeyMappings,
        onSave: (SteeringWheelKeyMappings) -> Unit,
    ) {
        val timeoutSeconds = STEERING_WHEEL_LEARN_TIMEOUT_SECONDS
        val prompt = TextView(this).apply {
            textSize = 18f
            setPadding(dp(24), dp(16), dp(24), dp(24))
            isFocusableInTouchMode = true
            isFocusable = true
        }
        fun updatePrompt(secondsLeft: Int) {
            prompt.text = getString(
                R.string.steering_wheel_learn_prompt,
                steeringWheelCommandLabel(command),
                secondsLeft,
            )
        }
        updatePrompt(timeoutSeconds)
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.steering_wheel_learn)
            .setView(prompt)
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        val remainingSeconds = intArrayOf(timeoutSeconds)
        val tick = object : Runnable {
            override fun run() {
                remainingSeconds[0] -= 1
                if (remainingSeconds[0] <= 0) {
                    if (dialog.isShowing) {
                        toast(getString(R.string.steering_wheel_learn_timeout))
                        dialog.dismiss()
                    }
                } else {
                    updatePrompt(remainingSeconds[0])
                    handler.postDelayed(this, 1_000)
                }
            }
        }
        prompt.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) {
                return@setOnKeyListener false
            }
            if (keyCode in STEERING_WHEEL_LEARN_IGNORED_KEYS ||
                keyCode == KeyEvent.KEYCODE_UNKNOWN
            ) {
                toast(
                    getString(
                        R.string.steering_wheel_learn_ignored,
                        KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_"),
                    ),
                )
                return@setOnKeyListener true
            }
            if (!SteeringWheelKeyMappings.isValidKeyCode(keyCode)) {
                return@setOnKeyListener false
            }
            handler.removeCallbacks(tick)
            onSave(mappings.withKeyCodes(command, listOf(keyCode)))
            toast(
                getString(
                    R.string.steering_wheel_learn_captured,
                    KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_"),
                    keyCode,
                    steeringWheelCommandLabel(command),
                ),
            )
            dialog.dismiss()
            true
        }
        dialog.setOnDismissListener { handler.removeCallbacks(tick) }
        dialog.setOnShowListener {
            prompt.requestFocus()
            handler.postDelayed(tick, 1_000)
        }
        dialog.show()
    }

    private fun steeringWheelMappingSummary(
        command: SteeringWheelCommand,
        mappings: SteeringWheelKeyMappings,
    ): String {
        val keyCodes = mappings.keyCodesFor(command)
        val value = if (keyCodes.isEmpty()) {
            getString(R.string.steering_wheel_disabled)
        } else {
            keyCodes.joinToString(", ")
        }
        return getString(
            R.string.steering_wheel_mapping_summary,
            steeringWheelCommandLabel(command),
            value,
        )
    }

    private fun steeringWheelCommandLabel(command: SteeringWheelCommand): String =
        getString(
            when (command) {
                SteeringWheelCommand.PREVIOUS_TRACK -> R.string.steering_wheel_previous
                SteeringWheelCommand.NEXT_TRACK -> R.string.steering_wheel_next
                SteeringWheelCommand.PLAY_PAUSE -> R.string.steering_wheel_play_pause
                SteeringWheelCommand.SIRI -> R.string.steering_wheel_siri_command
            },
        )


    @Suppress("DEPRECATION")
    private fun testNavigationAudio(streamType: Int) {
        stopAudioChannelPreview()
        stopNavigationAudioTest()
        if (hasProjectionSession()) {
            toast(getString(R.string.navigation_test_disconnect))
            return
        }
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (audioManager == null) {
            toast(getString(R.string.navigation_test_audio_unavailable))
            return
        }
        val isGkui = headUnitCapabilities.isGkui
        val duckingEnabled = !isGkui &&
            AirPlayPersistence.loadNavigationAudioDuckingEnabled(this)
        val focusGain = navigationMixingStyle(isGkui, duckingEnabled).focusGain
        if (focusGain != null) {
            val focus = NavigationAudioFocusController(
                requestFocus = { stream, gain ->
                    audioManager.requestAudioFocus(
                        navigationTestFocusListener,
                        stream,
                        gain.platformValue,
                    ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                },
                abandonFocus = {
                    audioManager.abandonAudioFocus(navigationTestFocusListener)
                },
            )
            navigationTestFocus = focus
            val focusResult = runCatching {
                focus.update(streamType, focusGain)
            }.getOrDefault(NavigationAudioFocusResult.REJECTED)
            if (focusResult == NavigationAudioFocusResult.REJECTED) {
                navigationTestFocus = null
                toast(getString(R.string.navigation_test_focus_denied, streamType))
                return
            }
        }

        val samples = navigationTestSamples()
        val track = runCatching { createNavigationTestTrack(streamType) }
            .getOrElse {
                stopNavigationAudioTest()
                toast(getString(R.string.navigation_test_open_failed, streamType))
                return
            }
        navigationTestTrack = track
        val started = runCatching {
            track.play()
            Thread(
                {
                    runCatching {
                        track.write(samples, 0, samples.size)
                    }
                },
                "geekplay-navigation-test-audio",
            ).apply {
                isDaemon = true
                start()
            }
            track.playState == AudioTrack.PLAYSTATE_PLAYING
        }.getOrDefault(false)
        if (!started) {
            stopNavigationAudioTest()
            toast(getString(R.string.navigation_test_play_failed, streamType))
            return
        }
        handler.postDelayed(
            stopNavigationTest,
            NAVIGATION_TEST_DURATION_MILLIS.toLong() + NAVIGATION_TEST_RELEASE_DELAY_MILLIS,
        )
        toast(getString(R.string.navigation_test_running, streamType))
    }

    private fun previewAudioStream(
        streamType: Int,
        requestTransientFocus: Boolean = false,
    ) {
        stopNavigationAudioTest()
        stopAudioChannelPreview()
        if (hasProjectionSession()) {
            toast(getString(R.string.audio_test_disconnect))
            return
        }
        audioChannelPreview = AudioChannelPreview(this) { unavailableStreamType ->
            toast(getString(R.string.audio_output_unavailable, unavailableStreamType))
        }.also { preview ->
            preview.play(
                streamType,
                requestTransientFocus,
            )
        }
    }

    private fun stopAudioChannelPreview() {
        audioChannelPreview?.close()
        audioChannelPreview = null
    }

    private fun stopNavigationAudioTest() {
        handler.removeCallbacks(stopNavigationTest)
        navigationTestTrack?.let { track ->
            runCatching { track.stop() }
            runCatching { track.flush() }
            runCatching { track.release() }
        }
        navigationTestTrack = null
        runCatching { navigationTestFocus?.deactivate() }
        navigationTestFocus = null
    }

    @Suppress("DEPRECATION")
    private fun createNavigationTestTrack(streamType: Int): AudioTrack {
        val bufferSize = AudioTrack.getMinBufferSize(
            NAVIGATION_TEST_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(NAVIGATION_TEST_BUFFER_BYTES)
        val track = AudioTrack(
            streamType,
            NAVIGATION_TEST_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize,
            AudioTrack.MODE_STREAM,
        )
        check(track.state == AudioTrack.STATE_INITIALIZED)
        return track
    }

    private fun navigationTestSamples(): ShortArray {
        val sampleCount =
            NAVIGATION_TEST_SAMPLE_RATE * NAVIGATION_TEST_DURATION_MILLIS / MILLIS_PER_SECOND
        val cycleSampleCount =
            NAVIGATION_TEST_SAMPLE_RATE * NAVIGATION_TEST_CHIME_CYCLE_MILLIS / MILLIS_PER_SECOND
        val firstNoteSampleCount =
            NAVIGATION_TEST_SAMPLE_RATE * NAVIGATION_TEST_FIRST_NOTE_MILLIS / MILLIS_PER_SECOND
        val secondNoteStartSample =
            NAVIGATION_TEST_SAMPLE_RATE * NAVIGATION_TEST_SECOND_NOTE_START_MILLIS / MILLIS_PER_SECOND
        val secondNoteEndSample = secondNoteStartSample + firstNoteSampleCount
        return ShortArray(sampleCount) { sample ->
            val cycleSample = sample % cycleSampleCount
            val noteFrequency = when {
                cycleSample < firstNoteSampleCount -> NAVIGATION_TEST_FIRST_NOTE_HZ
                cycleSample in secondNoteStartSample until secondNoteEndSample ->
                    NAVIGATION_TEST_SECOND_NOTE_HZ
                else -> 0
            }
            if (noteFrequency == 0) {
                0
            } else {
                val noteSample = if (cycleSample < firstNoteSampleCount) {
                    cycleSample
                } else {
                    cycleSample - secondNoteStartSample
                }
                (
                    sin(2.0 * Math.PI * noteFrequency * noteSample / NAVIGATION_TEST_SAMPLE_RATE) *
                        NAVIGATION_TEST_AMPLITUDE
                    ).toInt().toShort()
            }
        }
    }

    private fun currentLaunchMode(): CarPlayLaunchMode {
        val wirelessHotspotMode = AirPlayPersistence.loadWirelessHotspotMode(this)
        val wirelessConfigured = CarPlayTransportPolicy.hasWirelessConfiguration(
            hotspotMode = wirelessHotspotMode,
            bluetoothAddress = AirPlayPersistence.loadWirelessBluetoothAddress(this),
            hotspotSsid = AirPlayPersistence.loadManualHotspotSsid(this),
            hotspotPassphrase = AirPlayPersistence.loadManualHotspotPassphrase(this),
            hotspotSecurity = AirPlayPersistence.loadManualHotspotSecurity(this),
        )
        return CarPlayTransportPolicy.select(
            wiredEnabled = AirPlayPersistence.loadWiredEnabled(this),
            wirelessEnabled =
                AirPlayPersistence.loadWirelessEnabled(this) &&
                    AirPlayPersistence.loadEffectiveWirelessProjectionMode(this) ==
                    WirelessProjectionMode.CARPLAY &&
                    WirelessBluetoothBackendResolver.isAvailable(this),
            wiredIphoneAttached = wiredProjectionTarget() != UsbProjectionTarget.NONE,
            wirelessConfigured = wirelessConfigured,
        )
    }

    private fun shouldAutoStartWirelessCarLife(): Boolean =
        AirPlayPersistence.loadWirelessEnabled(this) &&
            AirPlayPersistence.loadEffectiveWirelessProjectionMode(this) ==
            WirelessProjectionMode.CARLIFE &&
            AirPlayPersistence.loadWirelessCarLifeNetworkMode(this) ==
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT &&
            headUnitCapabilities.legacySoftAp &&
            wiredProjectionTarget() == UsbProjectionTarget.NONE

    private fun openWirelessCarLife() {
        if (
            !AirPlayPersistence.loadWirelessEnabled(this) ||
            AirPlayPersistence.loadEffectiveWirelessProjectionMode(this) !=
            WirelessProjectionMode.CARLIFE
        ) {
            toast(getString(R.string.wireless_carlife_disabled))
            render()
            return
        }
        val networkMode = AirPlayPersistence.loadWirelessCarLifeNetworkMode(this)
        when (networkMode) {
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT -> if (
                !headUnitCapabilities.legacySoftAp &&
                AirPlayPersistence.loadManualHotspotSsid(this).isBlank()
            ) {
                showManualCarLifeHotspotDialog()
                return
            }
            WirelessHotspotMode.WIFI_P2P -> {
                val bluetoothBackend = WirelessBluetoothBackendResolver.type(this)
                if (bluetoothBackend == WirelessBluetoothBackendType.UNAVAILABLE) {
                    toast(getString(R.string.wireless_bluetooth_unavailable))
                    render()
                    return
                }
                if (
                    bluetoothBackend == WirelessBluetoothBackendType.ANDROID_RFCOMM &&
                    !hasBluetoothConnectPermission(this)
                ) {
                    requestBluetoothConnectPermission(WirelessPermissionContinuation.CARLIFE)
                    return
                }
                if (
                    AirPlayPersistence.loadWirelessCarLifeBluetoothAddress(this)
                        .isBlank()
                ) {
                    toast(
                        getString(
                            R.string.connect_android_phone_to_vehicle_bluetooth,
                        ),
                    )
                    render()
                    return
                }
                if (!WirelessWifiPermissions.hasRequired(this, networkMode)) {
                    wifiPermissionContinuation = WirelessPermissionContinuation.CARLIFE
                    wirelessWifiPermission.launch(
                        WirelessWifiPermissions.required(networkMode).toTypedArray(),
                    )
                    return
                }
            }
        }
        val open = {
            startActivity(
                when (networkMode) {
                    WirelessHotspotMode.HEAD_UNIT_HOTSPOT ->
                        CarLifeHostActivity.wirelessHotspotIntent(this)
                    WirelessHotspotMode.WIFI_P2P ->
                        CarLifeHostActivity.wirelessDirectIntent(this)
                }
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        }
        if (CarPlayBackgroundSession.hasSession()) {
            CarPlayBackgroundSession.stop(this) { runOnUiThread(open) }
        } else {
            open()
        }
    }

    private fun connect() {
        if (setupError != null) { toast(setupError!!); return }
        val launchMode = currentLaunchMode()
        when (launchMode) {
            CarPlayLaunchMode.DISABLED -> {
                toast(getString(R.string.stage_carplay_disabled))
                return
            }
            CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED -> {
                page = "settings"
                render()
                toast(getString(R.string.stage_wireless_setup_required))
                return
            }
            CarPlayLaunchMode.WIRED,
            CarPlayLaunchMode.WIRELESS -> Unit
        }
        val bluetoothAudioRequested =
            AirPlayPersistence.loadMediaAudioTransport(this) == AudioTransportMode.BLUETOOTH ||
                AirPlayPersistence.loadPhoneAudioTransport(this) == AudioTransportMode.BLUETOOTH
        if (
            (launchMode == CarPlayLaunchMode.WIRELESS || bluetoothAudioRequested) &&
            WirelessBluetoothBackendResolver.type(this) ==
                WirelessBluetoothBackendType.ANDROID_RFCOMM &&
            !hasBluetoothConnectPermission(this)
        ) {
            requestBluetoothConnectPermission(WirelessPermissionContinuation.CARPLAY)
            return
        }
        if (launchMode == CarPlayLaunchMode.WIRELESS) {
            val hotspotMode = AirPlayPersistence.loadWirelessHotspotMode(this)
            val requiredWifiPermissions = WirelessWifiPermissions.required(hotspotMode)
            if (!WirelessWifiPermissions.hasRequired(this, hotspotMode)) {
                wifiPermissionContinuation = WirelessPermissionContinuation.CARPLAY
                wirelessWifiPermission.launch(requiredWifiPermissions.toTypedArray())
                return
            }
        }
        val preferences = getSharedPreferences("geekplay", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !preferences.getBoolean("notification_asked", false)) {
            preferences.edit().putBoolean("notification_asked", true).apply()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val open = { openProjection(launchMode) }
        if (CarPlayBackgroundSession.hasSession()) {
            CarPlayBackgroundSession.stop(this) { runOnUiThread { open() } }
        }
        else open()
    }

    private fun requestBluetoothConnectPermission(
        continuation: WirelessPermissionContinuation,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            continuation.resume(
                granted = true,
                openCarPlay = ::connect,
                openCarLife = ::openWirelessCarLife,
            )
            return
        }
        bluetoothPermissionContinuation = continuation
        bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }

    private fun openProjection(launchMode: CarPlayLaunchMode = currentLaunchMode()) {
        val destination = when (launchMode) {
            CarPlayLaunchMode.WIRELESS -> CarPlayHostActivity::class.java
            CarPlayLaunchMode.WIRED -> when (wiredProjectionTarget()) {
                UsbProjectionTarget.CARLIFE -> CarLifeHostActivity::class.java
                UsbProjectionTarget.CARPLAY -> CarPlayHostActivity::class.java
                UsbProjectionTarget.NONE -> {
                    when (AirPlayPersistence.loadEffectiveWiredProjectionMode(this)) {
                        WiredProjectionMode.CARLIFE_ONLY -> {
                            toast(getString(R.string.wired_waiting_for_carlife))
                            return
                        }
                        else -> Unit
                    }
                    CarPlayHostActivity::class.java
                }
            }
            CarPlayLaunchMode.DISABLED,
            CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED -> return
        }
        startActivity(Intent(this, destination).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private fun hasProjectionSession(): Boolean =
        CarPlayBackgroundSession.hasSession() || CarLifeBackgroundSession.hasSession()

    private fun projectionSessionDiagnosticState(): String = when {
        CarLifeBackgroundSession.active -> "carlife-active"
        CarLifeBackgroundSession.hasSession() -> "carlife-connecting"
        CarPlayBackgroundSession.active -> "carplay-active"
        CarPlayBackgroundSession.hasSession() -> "carplay-connecting"
        else -> "stopped"
    }

    private fun openActiveProjection() {
        val carLifeIntent = CarLifeBackgroundSession.resumeIntent(this)
        if (carLifeIntent != null) {
            startActivity(carLifeIntent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        } else {
            openProjection()
        }
    }

    private fun stopActiveProjection(completion: () -> Unit) {
        if (CarLifeBackgroundSession.hasSession()) {
            CarLifeBackgroundSession.stop()
            completion()
        } else {
            CarPlayBackgroundSession.stop(this, completion)
        }
    }

    private fun refreshSessionNotification() {
        if (!hasProjectionSession()) return
        val service = Intent(this, GeekPlaySessionService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(service)
        } else {
            startService(service)
        }
    }

    private fun gocFirmwareOperationBlocksNavigation(): Boolean =
        gocFirmwareOperationInProgress

    private fun refreshStatus() {
        if (page == "settings" && settingsCategory == SettingsCategory.CONNECTION) {
            val session = CarPlayBackgroundSession.snapshot()
            val fingerprint = listOf(
                hasProjectionSession(),
                CarPlayBackgroundSession.active,
                CarLifeBackgroundSession.active,
                CarLifeBackgroundSession.request?.transport,
                session?.launchMode,
                wiredProjectionTarget(),
                AirPlayPersistence.loadProjectionProtocolMode(this),
                AirPlayPersistence.loadWiredEnabled(this),
                AirPlayPersistence.loadWiredProjectionMode(this),
                AirPlayPersistence.loadEffectiveWiredProjectionMode(this),
                AirPlayPersistence.loadWirelessEnabled(this),
                AirPlayPersistence.loadWirelessProjectionMode(this),
                AirPlayPersistence.loadEffectiveWirelessProjectionMode(this),
                iphoneLookupState,
                connectedIphoneCandidates.map { it.address },
                selectedWirelessCandidateAddress,
                selectedWirelessCarLifeCandidateAddress,
                AirPlayPersistence.loadWirelessHotspotMode(this),
                AirPlayPersistence.loadWirelessCarLifeNetworkMode(this),
                hotspotLookupState,
            ).joinToString("|")
            val previous = lastConnectionUiFingerprint
            lastConnectionUiFingerprint = fingerprint
            if (previous != null && previous != fingerprint) {
                render()
            }
        }
    }
    private fun reportFileName() = "GeekPlay-${SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())}.txt"

    private fun chooseReportDestination() {
        // Some head units omit or disable DocumentsUI. Launch itself can throw, before
        // the result callback and the background writer's exception handler ever run.
        runCatching { export.launch(reportFileName()) }.onFailure {
            toast(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                getString(R.string.save_location_downloads_failed)
                else getString(R.string.save_location_picker_unavailable))
        }
    }

    private fun exportDiagnostics(uri: Uri? = null) {
        if (exportInProgress) return
        exportInProgress = true
        exportButton?.apply { isEnabled = false; text = getString(R.string.saving_report) }
        val appContext = applicationContext
        val diagnosticContext = AirPlayPersistence.loadAppLanguage(this).wrap(appContext)
        val microphoneSnapshot = microphoneHealthSnapshot
        val fileName = reportFileName()
        Thread({
            val result = runCatching {
                val report = buildString {
                    appendLine("GeekPlay ${version()} · private beta diagnostic report")
                    appendLine("Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
                    appendLine("Head unit: ${Build.MANUFACTURER} ${Build.MODEL}")
                    appendLine(
                        "Enabled protocols: " +
                            AirPlayPersistence.loadProjectionProtocolMode(appContext),
                    )
                    appendLine(
                        "Enabled transports: wired=${AirPlayPersistence.loadWiredEnabled(appContext)} " +
                            "wiredMode=" +
                            AirPlayPersistence.loadEffectiveWiredProjectionMode(appContext) +
                            " wireless=${AirPlayPersistence.loadWirelessEnabled(appContext)} " +
                            "wirelessMode=" +
                            AirPlayPersistence.loadEffectiveWirelessProjectionMode(appContext),
                    )
                    appendLine(
                        "CarPlay wireless network mode: " +
                            AirPlayPersistence.loadWirelessHotspotMode(appContext).name,
                    )
                    appendLine(
                        "CarLife wireless network mode: " +
                            AirPlayPersistence.loadWirelessCarLifeNetworkMode(appContext)
                                .name,
                    )
                    if (headUnitCapabilities.isGkui) {
                        appendLine(
                            "Vehicle integration: hud=" +
                                "${AirPlayPersistence.loadHudEnabled(appContext)} " +
                                "steeringWheelSiri=" +
                                AirPlayPersistence.loadSteeringWheelSiriEnabled(appContext),
                        )
                    } else {
                        appendLine("Vehicle integration: standard Android")
                    }
                    appendLine("Authentication: local experimental beta identity; no remote fallback")
                    appendLine("Saved video preference (may differ from active session): ${if (AirPlayPersistence.loadHevcEnabled(appContext)) "HEVC" else "H.264"}; ${AirPlayPersistence.loadFps(appContext)} fps")
                    appendLine("Icon and text size: ${com.shilapi.xcertplay.airplay.CarPlayUiScale.label(AirPlayPersistence.loadUiScalePercent(appContext))}")
                    appendLine("Saved resolution preference (may differ from active session): ${AirPlayPersistence.loadDisplayScaleTenths(appContext) * 10}%")
                    appendLine(
                        "Navigation audio stream: " +
                            AirPlayPersistence.loadNavigationAudioStreamType(appContext),
                    )
                    appendLine("Session: ${projectionSessionDiagnosticState()}")
                    appendLine("Head-unit board: ${Build.BOARD}; hardware: ${Build.HARDWARE}; build: ${Build.DISPLAY}")
                    appendLine()
                    appendLine("--- Read-only head-unit capabilities ---")
                    appendLine(HeadUnitDiagnostics(diagnosticContext).collect().report(diagnosticContext))
                    appendLine()
                    appendLine("--- Last microphone health check ---")
                    appendLine(
                        microphoneSnapshot?.report(diagnosticContext)
                            ?: diagnosticContext.getString(R.string.microphone_health_not_run),
                    )
                    appendLine()
                    appendLine("--- CarPlay phone and audio diagnostics ---")
                    appendLine(CarPlayRuntimeDiagnosticSnapshot.report(diagnosticContext))
                    appendLine()
                    appendLine("--- Last display negotiation (timestamps distinguish it from current settings) ---")
                    appendLine(DisplayDiagnosticSnapshot.report(appContext))
                    appendLine()
                    if (headUnitCapabilities.e01Diagnostics) {
                        appendLine("--- E01 GOC temporary test ---")
                        appendLine(E01GocFirmwareManager.diagnosticReport(appContext))
                        appendLine()
                    }
                    for (name in SessionLogFile.REPORT_NAMES) {
                        val file = File(appContext.filesDir, "logs/$name")
                        if (file.isFile) {
                            appendLine("--- $name ---")
                            file.useLines { lines -> lines.forEach { line -> DiagnosticRedactor.redact(line)?.let { appendLine(it) } } }
                        }
                    }
                }
                if (uri != null) DiagnosticExportStore.write(appContext.contentResolver, uri, report)
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    DiagnosticExportStore.saveToDownloads(appContext.contentResolver, fileName, report)
                } else error("A save location is required")
            }
            runOnUiThread {
                exportInProgress = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                exportButton?.apply { isEnabled = true; text = getString(R.string.save_diagnostic_report) }
                if (result.isSuccess) {
                    AlertDialog.Builder(this).setTitle(R.string.diagnostic_report_saved)
                        .setMessage(if (uri == null) "Downloads/GeekPlay/$fileName" else getString(R.string.diagnostic_report_saved_selected))
                        .setPositiveButton(R.string.common_done, null).show()
                } else {
                    AlertDialog.Builder(this).setTitle(R.string.diagnostic_report_failed)
                        .setMessage(R.string.diagnostic_report_failed_message)
                        .setPositiveButton(R.string.common_choose_location) { _, _ -> chooseReportDestination() }
                        .setNegativeButton(R.string.common_close, null).show()
                }
            }
        }, "geekplay-export").start()
    }
    private fun permissionHelp(title: String, body: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton(R.string.common_app_settings) { _, _ ->
            openSystem(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }.setNegativeButton(R.string.common_later, null).show()
    }
    private fun openSystem(intent: Intent) { runCatching { startActivity(intent) }.onFailure { toast(getString(R.string.open_car_settings_error)) } }
    private fun toast(message: String) { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }

    private sealed class Wifi5GhzVerify {
        data object Supported : Wifi5GhzVerify()
        data class Failed(val reason: String) : Wifi5GhzVerify()
    }

    private val wifi5GhzSuppressChange = HashSet<Switch>()

    private fun verifyWifi5GhzSwitch(
        control: Switch,
        probe: () -> Wifi5GhzVerify,
        onResolved: (Boolean) -> Unit,
    ) {
        if (control in wifi5GhzSuppressChange) {
            wifi5GhzSuppressChange.remove(control)
            return
        }
        control.isEnabled = false
        toast(getString(R.string.wifi_5ghz_verifying))
        Thread({
            val result = runCatching { probe() }.getOrElse { error ->
                Wifi5GhzVerify.Failed(error.javaClass.simpleName)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                control.isEnabled = true
                when (result) {
                    Wifi5GhzVerify.Supported -> {
                        onResolved(true)
                        toast(getString(R.string.wifi_5ghz_enabled_toast))
                    }
                    is Wifi5GhzVerify.Failed -> {
                        wifi5GhzSuppressChange.add(control)
                        control.isChecked = false
                        onResolved(false)
                        toast(getString(R.string.wifi_5ghz_unsupported_toast, result.reason))
                    }
                }
            }
        }, "geekplay-wifi-5g-verify").apply { isDaemon = true; start() }
    }

    private fun installedVersionCode(): Long {
        val info = packageManager.getPackageInfo(packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    }
    private fun version() = packageManager.getPackageInfo(packageName, 0).versionName ?: "0.1.0-beta.1"
    private fun section(parent: LinearLayout, title: String, build: (LinearLayout) -> Unit) {
        val card = card(); card.addView(label(title, 22, TEXT, true).apply { setPadding(0, 0, 0, dp(16)) }); build(card)
        parent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })
    }
    private fun toggle(
        parent: LinearLayout,
        title: String,
        description: String,
        value: Boolean,
        save: (Boolean) -> Unit,
    ): Switch {
        val line = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, dp(12)) }
        val text = column(); text.addView(label(title, 18, TEXT, true)); text.addView(label(description, 14, MUTED).apply { setPadding(0, dp(6), dp(16), 0) })
        line.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        val control = Switch(this).apply { contentDescription = title; isChecked = value; minHeight = dp(56); buttonTintList = ColorStateList.valueOf(ACCENT); setOnCheckedChangeListener { _, checked -> save(checked) } }
        line.addView(control)
        parent.addView(line)
        return control
    }
    private fun choice(
        parent: LinearLayout,
        title: String,
        options: List<String>,
        current: Int,
        reconnectOnChange: Boolean = true,
        save: (Int) -> Unit,
    ) {
        var selection = current
        val button = button(getString(R.string.choice_summary, title, options[selection]), false) {}
        button.setOnClickListener {
            var pendingSelection = selection
            val dialog = AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(options.toTypedArray(), selection) { _, index -> pendingSelection = index }
                .setPositiveButton(
                    if (reconnectOnChange && CarPlayBackgroundSession.hasSession()) {
                        getString(R.string.common_apply_and_reconnect)
                    } else {
                        getString(R.string.common_save)
                    },
                    null,
                )
                .setNegativeButton(R.string.common_cancel, null)
                .create()
            dialog.show()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (pendingSelection != selection) {
                    selection = pendingSelection
                    save(selection)
                    button.text = getString(R.string.choice_summary, title, options[selection])
                    if (reconnectOnChange && CarPlayBackgroundSession.hasSession()) {
                        connect()
                    }
                }
                dialog.dismiss()
            }
        }
        parent.addView(button, matchButton(0, 60)); parent.addView(space(12))
    }
    private fun card() = column().apply { background = rounded(SURFACE, BORDER); setPadding(dp(24), dp(24), dp(24), dp(24)) }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(-1, -2) }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(-1, -2) }
    private fun label(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color); gravity = Gravity.CENTER_VERTICAL
        typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.create("sans-serif", Typeface.NORMAL)
        setLineSpacing(dp(3).toFloat(), 1f)
    }
    private fun button(title: String, primary: Boolean, click: () -> Unit) = Button(this).apply {
        text = title; isAllCaps = false; textSize = 18f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (primary) BG else TEXT)
        background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(0x335CD692),
            rounded(if (primary) ACCENT else SURFACE, if (primary) ACCENT else BORDER),
            null,
        )
        setPadding(dp(16), 0, dp(16), 0); minHeight = dp(56); stateListAnimator = null
        setOnClickListener { click() }
    }
    private fun rounded(color: Int, stroke: Int, radiusDp: Int = 20) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(1), stroke)
    }
    private fun matchButton(top: Int = 0, height: Int = 68) = LinearLayout.LayoutParams(-1, dp(height)).apply { topMargin = dp(top) }
    private fun space(height: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(height)) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    companion object {
        private val BG = GeekPlayTheme.BACKGROUND
        private val SURFACE = GeekPlayTheme.SURFACE
        private val BORDER = GeekPlayTheme.BORDER
        private val ACCENT = GeekPlayTheme.ACCENT
        private val TEXT = GeekPlayTheme.TEXT
        private val MUTED = GeekPlayTheme.MUTED
        private val WARNING = GeekPlayTheme.WARNING
        private const val NAVIGATION_TEST_DURATION_MILLIS = 5_000
        private const val NAVIGATION_TEST_RELEASE_DELAY_MILLIS = 200L
        private const val NAVIGATION_TEST_SAMPLE_RATE = 44_100
        private const val NAVIGATION_TEST_BUFFER_BYTES = 4_096
        private const val NAVIGATION_TEST_CHIME_CYCLE_MILLIS = 1_000
        private const val NAVIGATION_TEST_FIRST_NOTE_MILLIS = 280
        private const val NAVIGATION_TEST_SECOND_NOTE_START_MILLIS = 420
        private const val NAVIGATION_TEST_FIRST_NOTE_HZ = 523
        private const val NAVIGATION_TEST_SECOND_NOTE_HZ = 659
        private const val SETTINGS_NAVIGATION_ITEM_HEIGHT_DP = 56
        private const val COMPACT_CONNECTION_BREAKPOINT_DP = 1_000
        private const val COMPACT_CONNECTION_PANEL_HEIGHT_DP = 360
        private const val NAVIGATION_TEST_AMPLITUDE = Short.MAX_VALUE * 0.22
        private const val MILLIS_PER_SECOND = 1_000
        private const val BLUETOOTH_PROFILE_SETTLE_MILLIS = 250L
        private const val STATE_SETTINGS_CATEGORY = "settings_category"
        private const val STATE_SELECTED_WIRELESS_ADDRESS = "selected_wireless_address"
        private const val STATE_SELECTED_WIRELESS_CARLIFE_ADDRESS =
            "selected_wireless_carlife_address"
        private const val PAGE_HEAD_UNIT_INFO = "head_unit_info"
        private const val PAGE_WIRELESS_SETTINGS = "wireless_settings"
        private const val PAGE_DISPLAY_CALIBRATION = "display_calibration"
        private const val PAGE_ADVANCED_AUDIO = "advanced_audio"
        private const val PAGE_CARPLAY_IDENTITY = "carplay_identity"
        private const val PAGE_DIAGNOSTICS_MAINTENANCE = "diagnostics_maintenance"
        private const val STEERING_WHEEL_LEARN_TIMEOUT_SECONDS = 8
        private val STEERING_WHEEL_LEARN_IGNORED_KEYS = setOf(
            KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE,
        )
    }
}
