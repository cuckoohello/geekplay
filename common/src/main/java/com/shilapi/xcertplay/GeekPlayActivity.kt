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
import android.os.SystemClock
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
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.location.GpsStatusFormatter
import com.shilapi.xcertplay.location.GpsStatusMonitor
import com.shilapi.xcertplay.location.GpsStatusSnapshot
import com.shilapi.xcertplay.location.GpsStatusState
import com.shilapi.xcertplay.location.GpsStatusSubscription
import com.shilapi.xcertplay.media.NavigationAudioRoute
import com.shilapi.xcertplay.network.EcarxConnectedDevice
import com.shilapi.xcertplay.network.EcarxConnectedIphoneLookup
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.system.E01GocFirmwareKind
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import com.shilapi.xcertplay.system.E01GocFirmwareProgress
import com.shilapi.xcertplay.system.E01GocFirmwareSnapshot
import com.shilapi.xcertplay.system.E01GocFirmwareStage
import com.shilapi.xcertplay.system.E01GocOperationResult
import com.shilapi.xcertplay.system.E01GocTestStage
import com.shilapi.xcertplay.system.E01GocTemporaryProgress
import com.shilapi.xcertplay.system.E01GocTemporaryState
import com.shilapi.xcertplay.vehicle.E01CarDataMonitor
import com.shilapi.xcertplay.vehicle.E01CarDataSubscription
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin

/** DiAuto's visual language, with a connection flow for an independent CarPlay receiver. */
class GeekPlayActivity : ComponentActivity() {
    private enum class SettingsCategory {
        CONNECTION,
        DRIVING,
        VEHICLE,
        DISPLAY,
        AUDIO,
        SYSTEM,
    }

    private enum class CarPlayRoute {
        WIRED,
        WIRELESS,
    }

    private enum class AutomaticLookupState {
        IDLE,
        LOADING,
        READY,
        FAILED,
    }

    private enum class GocFirmwareOperationKind {
        TEMPORARY_TEST,
        INSTALL,
        RESTORE,
    }

    private val handler = Handler(Looper.getMainLooper())
    private var page = "home"
    private var settingsCategory = SettingsCategory.CONNECTION
    private var selectedCarPlayRoute = CarPlayRoute.WIRELESS
    private var iphoneLookupState = AutomaticLookupState.IDLE
    private var hotspotLookupState = AutomaticLookupState.IDLE
    private var connectedIphoneCandidates: List<EcarxConnectedDevice> = emptyList()
    private var selectedWirelessCandidateAddress: String? = null
    private var iphoneLookupGeneration = 0
    private var wirelessBluetoothReceiverRegistered = false
    private var setupError: String? = null
    private var status: TextView? = null
    private var connectButton: Button? = null
    private var disconnectButton: Button? = null
    private var lastRunning: Boolean? = null
    private var initialLaunch = true
    private var exportInProgress = false
    private var exportButton: Button? = null
    private var headUnitInfoSnapshot: HeadUnitInfoSnapshot? = null
    private var headUnitInfoLoading = false
    private var headUnitInfoFailed = false
    private var gocFirmwareSnapshot: E01GocFirmwareSnapshot? = null
    private var gocFirmwareLoading = false
    private var gocFirmwareOperationInProgress = false
    private var gocFirmwareOperationDetail: String? = null
    private var gocFirmwareOperationFailed = false
    private var gocFirmwareOperationKind: GocFirmwareOperationKind? = null
    private var gocFirmwareProgress: E01GocFirmwareProgress? = null
    private var gocTemporaryProgress: E01GocTemporaryProgress? = null
    private var locationReportingSwitch: Switch? = null
    private var gpsStatusView: TextView? = null
    private var gpsStatusSubscription: GpsStatusSubscription? = null
    private var vehicleDataSubscription: E01CarDataSubscription? = null
    private val vehicleDataValueViews = mutableListOf<TextView>()
    private var navigationTestTrack: AudioTrack? = null
    private var safeAreaEditorActive = false
    private var navigationTestFocus: NavigationAudioFocusController? = null
    private val e01NavigationAudioPolicy by lazy { E01NavigationAudioPolicy(this) }
    private var navigationTestVolumeControlStream: Int? = null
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
            if (
                intent.action != EcarxBluetoothConnectionBroadcasts.HEADSET_CONNECTION_STATE_CHANGED &&
                intent.action != EcarxBluetoothConnectionBroadcasts.A2DP_CONNECTION_STATE_CHANGED
            ) {
                return
            }
            scheduleWirelessCandidateRefresh()
        }
    }
    private val refreshWirelessCandidates = Runnable {
        if (
            (
                page == "goc_firmware" ||
                    (
                        page == "settings" &&
                            settingsCategory == SettingsCategory.CONNECTION &&
                            selectedCarPlayRoute == CarPlayRoute.WIRELESS
                        )
                )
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
    private val locationPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (!hasFineLocationPermission()) {
                AirPlayPersistence.saveLocationReportingEnabled(this, false)
                locationReportingSwitch?.isChecked = false
            }
            GpsStatusMonitor.refresh(this)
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
        e01NavigationAudioPolicy.apply(
            AirPlayPersistence.loadNavigationAudioDuckingEnabled(this),
        )
        page = savedInstanceState?.getString("page") ?: intent.getStringExtra("page") ?: "home"
        gocFirmwareOperationKind = savedInstanceState
            ?.getString(STATE_GOC_OPERATION_KIND)
            ?.let { saved -> GocFirmwareOperationKind.entries.firstOrNull { it.name == saved } }
            ?: if (page == PAGE_GOC_OPERATION) GocFirmwareOperationKind.TEMPORARY_TEST else null
        settingsCategory = savedInstanceState
            ?.getString(STATE_SETTINGS_CATEGORY)
            ?.let(::restoreSettingsCategory)
            ?: SettingsCategory.CONNECTION
        selectedCarPlayRoute = savedInstanceState
            ?.getString(STATE_CARPLAY_ROUTE)
            ?.let { saved -> CarPlayRoute.entries.firstOrNull { it.name == saved } }
            ?: if (AirPlayPersistence.loadWirelessEnabled(this)) {
                CarPlayRoute.WIRELESS
            } else {
                CarPlayRoute.WIRED
            }
        restoreGocOperationProgress()
        render()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (safeAreaEditorActive) {
                    safeAreaEditorActive = false
                    render()
                } else if (page == PAGE_GOC_OPERATION) {
                    if (gocFirmwareOperationBlocksNavigation()) return
                    page = PAGE_GOC_FIRMWARE
                    render()
                } else if (page == "head_unit_info" || page == PAGE_GOC_FIRMWARE) {
                    page = "settings"
                    settingsCategory = SettingsCategory.SYSTEM
                    render()
                } else if (page != "home") { page = "home"; render() }
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent)
        page = intent.getStringExtra("page") ?: "home"
        if (page == PAGE_GOC_OPERATION) {
            gocFirmwareOperationKind = GocFirmwareOperationKind.TEMPORARY_TEST
        }
        restoreGocOperationProgress()
        if (isGocPage()) gocFirmwareSnapshot = null
        render()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", page)
        outState.putString(STATE_SETTINGS_CATEGORY, settingsCategory.name)
        outState.putString(STATE_CARPLAY_ROUTE, selectedCarPlayRoute.name)
        gocFirmwareOperationKind?.let {
            outState.putString(STATE_GOC_OPERATION_KIND, it.name)
        }
        super.onSaveInstanceState(outState)
    }

    private fun restoreSettingsCategory(saved: String): SettingsCategory? =
        SettingsCategory.entries.firstOrNull { it.name == saved }
            ?: when (saved) {
                "CARPLAY" -> SettingsCategory.CONNECTION
                "ADVANCED", "DIAGNOSTICS" -> SettingsCategory.SYSTEM
                else -> null
            }

    private fun isGocPage(): Boolean =
        page == PAGE_GOC_FIRMWARE || page == PAGE_GOC_OPERATION

    private fun restoreGocOperationProgress() {
        if (page != PAGE_GOC_OPERATION) return
        when (val kind = gocFirmwareOperationKind) {
            GocFirmwareOperationKind.TEMPORARY_TEST -> {
                val progress = E01GocFirmwareManager.temporaryProgress(applicationContext)
                gocTemporaryProgress = progress
                gocFirmwareOperationFailed = progress.testFailure != null
                gocFirmwareOperationDetail = progress.testFailure
            }
            GocFirmwareOperationKind.INSTALL,
            GocFirmwareOperationKind.RESTORE -> {
                val progress = E01GocFirmwareManager.firmwareProgress(applicationContext)
                if (progress.action.name != kind.name) return
                gocFirmwareProgress = progress
                gocFirmwareOperationInProgress = progress.inProgress
                gocFirmwareOperationFailed = progress.stage == E01GocFirmwareStage.FAILED
                gocFirmwareOperationDetail = progress.detail
            }
            null -> Unit
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) { super.onConfigurationChanged(newConfig); render() }
    override fun onResume() {
        super.onResume()
        showSystemStatusBar()
        registerWirelessBluetoothReceiver()
        handler.removeCallbacks(tick)
        handler.post(tick)
        if (page == "settings") {
            startGpsStatusUpdates()
            GpsStatusMonitor.refresh(this)
        }
        if (page == "settings" && settingsCategory == SettingsCategory.VEHICLE) {
            startVehicleDataUpdates()
        }
        if (isGocPage()) {
            restoreGocOperationProgress()
            gocFirmwareSnapshot = null
            refreshGocFirmwareInfo()
        }
        if (initialLaunch) {
            initialLaunch = false
            if (setupError == null && !CarPlayBackgroundSession.hasSession() &&
                GeekPlayPreferences.autoConnect(this) && intent.getStringExtra("page") == null) {
                handler.post { connect() }
            }
        }
    }
    override fun onPause() {
        handler.removeCallbacks(tick)
        handler.removeCallbacks(refreshWirelessCandidates)
        stopGpsStatusUpdates()
        stopVehicleDataUpdates()
        stopNavigationAudioTest()
        unregisterWirelessBluetoothReceiver()
        super.onPause()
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
        if (page != "settings" || settingsCategory != SettingsCategory.VEHICLE) {
            stopVehicleDataUpdates()
        }
        status = null; connectButton = null; disconnectButton = null; lastRunning = null
        locationReportingSwitch = null
        gpsStatusView = null
        vehicleDataValueViews.clear()
        if (page == "settings" || page == "head_unit_info" || isGocPage()) {
            if (page == "head_unit_info" || isGocPage()) {
                settingsCategory = SettingsCategory.SYSTEM
            }
            setContentView(buildWideSettingsScreen())
            refreshStatus()
            if (page == "head_unit_info" && headUnitInfoSnapshot == null &&
                !headUnitInfoLoading && !headUnitInfoFailed
            ) {
                refreshHeadUnitInfo()
            }
            if (isGocPage() && gocFirmwareSnapshot == null &&
                !gocFirmwareLoading
            ) {
                refreshGocFirmwareInfo()
            }
            return
        }
        if (page == "home" && resources.displayMetrics.widthPixels >= WIDE_SETTINGS_MIN_WIDTH_PX) {
            setContentView(buildWideHomeScreen())
            refreshStatus()
            return
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; clipToPadding = false }
        val content = column().apply { setPadding(dp(32), dp(24), dp(32), dp(32)) }
        scroll.addView(content)
        when (page) {
            "about" -> about(content)
            else -> home(content)
        }
        setContentView(scroll)
        refreshStatus()
    }

    private fun buildWideHomeScreen(): View {
        val root = column().apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(BG)
        }

        val body = row()
        val identity = column().apply {
            setPadding(dp(28), dp(28), dp(28), dp(28))
            setBackgroundColor(SURFACE)
            gravity = Gravity.CENTER
            addView(
                ImageView(this@GeekPlayActivity).apply {
                    setImageResource(R.drawable.ic_carplay)
                    contentDescription = getString(R.string.carplay_content_description)
                },
                LinearLayout.LayoutParams(dp(64), dp(64)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                },
            )
            addView(label(getString(R.string.app_name), 28, TEXT, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(14), 0, 0)
            })
            addView(label(getString(R.string.carplay_receiver), 14, MUTED).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            })
        }

        val connection = column().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(40), dp(28), dp(40), dp(28))
        }
        connection.addView(label(getString(R.string.carplay_connection), 14, ACCENT, true))
        status = label(getString(R.string.status_ready), 34, TEXT, true).apply {
            setPadding(0, dp(8), 0, dp(22))
        }
        connection.addView(status)
        connection.addView(
            wideHomeRouteRow(
                getString(R.string.wired_carplay_title),
                AirPlayPersistence.loadWiredEnabled(this),
            ),
        )
        connection.addView(
            wideHomeRouteRow(
                getString(R.string.wireless_carplay_title),
                AirPlayPersistence.loadWirelessEnabled(this),
            ),
        )
        connection.addView(label(currentConnectionHelp(), 15, MUTED).apply {
            setPadding(0, dp(18), 0, 0)
        })

        val actions = column().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(28), dp(28), dp(28), dp(28))
            setBackgroundColor(SURFACE)
        }
        connectButton = button(getString(R.string.connect_carplay), true) {
            when {
                CarPlayBackgroundSession.hasSession() -> openProjection()
                currentLaunchMode() == CarPlayLaunchMode.DISABLED ||
                    currentLaunchMode() == CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED -> {
                    page = "settings"
                    render()
                }
                else -> connect()
            }
        }
        actions.addView(connectButton, matchButton(0, 64))
        actions.addView(
            button(getString(R.string.settings), false) {
                page = "settings"
                render()
            },
            matchButton(12, 60),
        )
        actions.addView(
            button(getString(R.string.car_home), false) {
                startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            },
            matchButton(12, 60),
        )
        disconnectButton = button(getString(R.string.disconnect), false) {
            disconnectButton?.isEnabled = false
            CarPlayBackgroundSession.stop { runOnUiThread { refreshStatus() } }
        }.apply { visibility = View.GONE }
        actions.addView(disconnectButton, matchButton(12, 60))
        actions.addView(label(getString(R.string.public_preview_version, version()), 12, MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, 0)
        })

        body.addView(
            identity,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.22f),
        )
        body.addView(
            connection,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.52f),
        )
        body.addView(
            actions,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.26f),
        )
        root.addView(
            body,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        return root
    }

    private fun wideHomeRouteRow(title: String, enabled: Boolean): View =
        row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
            addView(
                label(title, 19, if (enabled) TEXT else MUTED, true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(
                label(
                    getString(if (enabled) R.string.common_enabled else R.string.common_disabled),
                    15,
                    if (enabled) ACCENT else MUTED,
                    true,
                ),
            )
        }

    private fun home(content: LinearLayout) {
        val wide = resources.configuration.screenWidthDp >= 850
        val body = column()
        val left = column()
        left.addView(label(getString(R.string.home_eyebrow), 12, ACCENT, true).apply { letterSpacing = .16f })
        left.addView(label(getString(R.string.home_title), if (wide) 42 else 36, TEXT, true).apply { setPadding(0, dp(12), 0, dp(10)) })
        left.addView(label(getString(R.string.home_description), 19, MUTED))
        val card = card()
        card.addView(label(getString(R.string.carplay_connection), 12, ACCENT, true).apply { letterSpacing = .12f })
        status = label(getString(R.string.status_ready), 24, TEXT, true).apply { setPadding(0, dp(10), 0, dp(16)) }
        card.addView(status)
        connectButton = button(getString(R.string.connect_carplay), true) {
            when {
                CarPlayBackgroundSession.hasSession() -> openProjection()
                currentLaunchMode() == CarPlayLaunchMode.DISABLED ||
                    currentLaunchMode() == CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED -> {
                    page = "settings"
                    render()
                }
                else -> connect()
            }
        }
        card.addView(connectButton, matchButton())
        card.addView(
            label(currentConnectionHelp(), 15, MUTED).apply {
                setPadding(0, dp(14), 0, 0)
            },
        )
        disconnectButton = button(getString(R.string.disconnect), false) {
            disconnectButton?.isEnabled = false
            CarPlayBackgroundSession.stop { runOnUiThread { refreshStatus() } }
        }.apply { visibility = View.GONE }
        card.addView(disconnectButton, matchButton(10, 56))
        val right = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_carplay)
            contentDescription = getString(R.string.carplay_icon_content_description)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val branding = column().apply {
            gravity = Gravity.CENTER
            addView(logo, LinearLayout.LayoutParams(dp(96), dp(96)))
        }
        right.addView(button(getString(R.string.settings), false) { page = "settings"; render() }, matchButton())
        right.addView(label(getString(R.string.home_settings_hint), 14, MUTED).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(24)) })
        right.addView(
            button(getString(R.string.car_home), false) {
                startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            },
            matchButton(),
        )
        right.addView(label(getString(R.string.public_preview_version, version()), 12, MUTED).apply { letterSpacing = .08f })
        if (wide) {
            fun columns(first: View, second: View, stretchSecond: Boolean = false) = row().apply {
                gravity = Gravity.TOP
                addView(first, LinearLayout.LayoutParams(0, -2, 1.6f))
                addView(space(40), LinearLayout.LayoutParams(dp(40), 1))
                addView(second, LinearLayout.LayoutParams(0, if (stretchSecond) -1 else -2, 1f))
            }
            body.addView(columns(left, branding, true))
            body.addView(space(26))
            body.addView(columns(card, right))
        } else {
            body.addView(left)
            body.addView(space(26))
            body.addView(card)
            body.addView(space(26))
            body.addView(branding)
            body.addView(space(24))
            body.addView(right)
        }
        setupError?.let { body.addView(label(it, 16, WARNING).apply { setPadding(0, dp(16), 0, 0) }) }
        content.addView(body)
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
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(SURFACE)
        }
        val categoryNavigation = column()
        listOf(
            SettingsCategory.CONNECTION to R.string.settings_category_carplay,
            SettingsCategory.DRIVING to R.string.settings_category_advanced,
            SettingsCategory.VEHICLE to R.string.settings_category_vehicle,
            SettingsCategory.DISPLAY to R.string.settings_category_display,
            SettingsCategory.AUDIO to R.string.settings_category_audio,
            SettingsCategory.SYSTEM to R.string.settings_category_diagnostics,
        ).forEach { (category, title) ->
            categoryNavigation.addView(
                settingsNavigationItem(getString(title), category),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ).apply { bottomMargin = dp(4) },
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
        navigation.addView(
            button(getString(R.string.back), false) {
                page = when (page) {
                    PAGE_GOC_OPERATION -> PAGE_GOC_FIRMWARE
                    "head_unit_info", PAGE_GOC_FIRMWARE -> "settings"
                    else -> "home"
                }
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

        val workspaceContent = column().apply { setPadding(dp(40), dp(24), dp(56), dp(32)) }
        when (page) {
            "head_unit_info" -> buildHeadUnitInfo(workspaceContent)
            PAGE_GOC_FIRMWARE -> buildGocFirmwareManagement(workspaceContent)
            PAGE_GOC_OPERATION -> buildGocFirmwareOperationStatus(workspaceContent)
            else -> buildWideSettingsCategory(workspaceContent)
        }
        val workspace = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(workspaceContent)
        }

        body.addView(
            navigation,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.20f),
        )
        body.addView(
            workspace,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.80f),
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
        text = title
        textSize = 18f
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), 0, dp(14), 0)
        setTextColor(if (settingsCategory == category) ACCENT else MUTED)
        typeface = Typeface.create(
            "sans-serif-medium",
            if (settingsCategory == category) Typeface.BOLD else Typeface.NORMAL,
        )
        background = rounded(
            if (settingsCategory == category) BG else SURFACE,
            if (settingsCategory == category) ACCENT else SURFACE,
            radiusDp = 8,
        )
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
            SettingsCategory.VEHICLE -> buildWideVehicleSettings(parent)
            SettingsCategory.DISPLAY -> buildWideDisplaySettings(parent)
            SettingsCategory.AUDIO -> buildWideAudioSettings(parent)
            SettingsCategory.SYSTEM -> buildWideSystemSettings(parent)
        }
    }

    private fun buildWideConnectionSettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.settings_category_carplay))
        wideSection(parent, getString(R.string.connection_methods)) {
            transportRow(
                parent = it,
                route = CarPlayRoute.WIRED,
                title = getString(R.string.wired_carplay_title),
                description = getString(R.string.wired_carplay_description),
                enabled = AirPlayPersistence.loadWiredEnabled(this),
            ) { enabled ->
                AirPlayPersistence.saveWiredEnabled(this, enabled)
                toast(getString(R.string.applies_next_connection))
            }
            transportRow(
                parent = it,
                route = CarPlayRoute.WIRELESS,
                title = getString(R.string.wireless_carplay_title),
                description = getString(
                    if (com.shilapi.xcertplay.system.GkuiPlatform.allowsWireless(this)) {
                        R.string.wireless_carplay_description
                    } else {
                        R.string.wireless_requires_gkui
                    },
                ),
                enabled = AirPlayPersistence.loadWirelessEnabled(this),
                available = com.shilapi.xcertplay.system.GkuiPlatform.allowsWireless(this),
            ) { enabled ->
                AirPlayPersistence.saveWirelessEnabled(this, enabled)
                toast(getString(R.string.applies_next_connection))
            }
            it.addView(
                label(getString(R.string.wired_priority_policy), 14, MUTED).apply {
                    setPadding(dp(16), dp(4), dp(16), dp(8))
                },
            )
        }
        val routeTitle = getString(
            if (selectedCarPlayRoute == CarPlayRoute.WIRED) {
                R.string.wired_carplay_title
            } else {
                R.string.wireless_carplay_title
            },
        )
        wideSection(parent, routeTitle) {
            buildCarPlayDetail(it, includeTitle = false)
        }
        wideSection(parent, getString(R.string.automatic_connection)) {
            toggle(
                it,
                getString(R.string.connect_when_open),
                getString(R.string.connect_when_open_description),
                GeekPlayPreferences.autoConnect(this),
            ) { enabled ->
                GeekPlayPreferences.saveAutoConnect(this, enabled)
            }
            toggle(
                it,
                getString(R.string.open_after_car_starts),
                getString(R.string.open_after_car_starts_description),
                AirPlayPersistence.loadAutoStartOnBoot(this),
            ) { enabled ->
                AirPlayPersistence.saveAutoStartOnBoot(this, enabled)
            }
        }
    }

    private fun buildWideDrivingSettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.settings_category_advanced))
        wideSection(parent, getString(R.string.carplay_controls)) {
            toggle(
                it,
                getString(R.string.steering_wheel_siri),
                getString(R.string.steering_wheel_siri_description),
                AirPlayPersistence.loadSteeringWheelSiriEnabled(this),
            ) { enabled ->
                AirPlayPersistence.saveSteeringWheelSiriEnabled(this, enabled)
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
        wideSection(parent, getString(R.string.instrument_and_hud)) {
            toggle(
                it,
                getString(R.string.hud_navigation),
                getString(R.string.hud_navigation_description),
                AirPlayPersistence.loadHudEnabled(this),
            ) { enabled ->
                AirPlayPersistence.saveHudEnabled(this, enabled)
                toast(getString(R.string.applies_next_connection))
            }
        }
        wideSection(parent, getString(R.string.location)) {
            locationSettings(it)
        }
        wideSection(parent, getString(R.string.steering_wheel_controls)) {
            steeringWheelControls(it)
        }
    }

    private fun buildWideVehicleSettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.settings_category_vehicle))
        startVehicleDataUpdates()
        E01VehicleDataPresenter.present(
            context = this,
            snapshot = E01CarDataMonitor.latestData(),
            sourceActive = vehicleDataSubscription != null,
        ).sections.forEach { section ->
            wideSection(parent, getString(section.title)) { content ->
                vehicleMetricGrid(content, section.metrics)
            }
        }
        refreshVehicleData()
    }

    private fun vehicleMetricGrid(
        parent: LinearLayout,
        metrics: List<E01VehicleDataMetric>,
    ) {
        val metricRows = metrics.chunked(VEHICLE_DATA_GRID_COLUMNS)
        metricRows.forEachIndexed { rowIndex, rowMetrics ->
            val line = row().apply {
                gravity = Gravity.TOP
                minimumHeight = dp(74)
            }
            repeat(VEHICLE_DATA_GRID_COLUMNS) { columnIndex ->
                val metric = rowMetrics.getOrNull(columnIndex)
                val cell = column().apply {
                    setPadding(
                        if (columnIndex == 0) 0 else dp(18),
                        dp(10),
                        if (columnIndex == 0) dp(18) else 0,
                        dp(12),
                    )
                }
                if (metric != null) {
                    cell.addView(label(getString(metric.label), 13, MUTED, true))
                    val valueView = label(metric.value.text, 17, vehicleToneColor(metric.value.tone), true)
                        .apply {
                            setPadding(0, dp(5), 0, 0)
                        }
                    cell.addView(valueView)
                    vehicleDataValueViews += valueView
                }
                line.addView(
                    cell,
                    LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f,
                    ),
                )
            }
            parent.addView(line)
            if (rowIndex != metricRows.lastIndex) {
                parent.addView(
                    divider(),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)),
                )
            }
        }
    }

    private fun startVehicleDataUpdates() {
        if (vehicleDataSubscription == null) {
            vehicleDataSubscription = E01CarDataMonitor.acquire(applicationContext)
        }
        refreshVehicleData()
    }

    private fun stopVehicleDataUpdates() {
        vehicleDataSubscription?.close()
        vehicleDataSubscription = null
    }

    private fun refreshVehicleData() {
        if (
            page != "settings" ||
            settingsCategory != SettingsCategory.VEHICLE ||
            vehicleDataValueViews.isEmpty()
        ) {
            return
        }
        val metrics = E01VehicleDataPresenter.present(
            context = this,
            snapshot = E01CarDataMonitor.latestData(),
            nowElapsedRealtimeMillis = SystemClock.elapsedRealtime(),
            sourceActive = vehicleDataSubscription != null,
        ).sections.flatMap(E01VehicleDataSection::metrics)
        if (metrics.size != vehicleDataValueViews.size) return
        metrics.zip(vehicleDataValueViews).forEach { (metric, view) ->
            view.text = metric.value.text
            view.setTextColor(vehicleToneColor(metric.value.tone))
        }
    }

    private fun vehicleToneColor(tone: E01VehicleDataTone): Int = when (tone) {
        E01VehicleDataTone.NORMAL -> TEXT
        E01VehicleDataTone.GOOD -> ACCENT
        E01VehicleDataTone.WARNING -> WARNING
        E01VehicleDataTone.MUTED -> MUTED
    }

    private fun buildWideDisplaySettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.settings_category_display))
        wideSection(parent, getString(R.string.central_display)) {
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
                getString(R.string.efficient_video),
                getString(R.string.efficient_video_description),
                AirPlayPersistence.loadHevcEnabled(this),
            ) { enabled ->
                AirPlayPersistence.saveHevcEnabled(this, enabled)
            }
            toggle(
                it,
                getString(R.string.full_screen),
                getString(R.string.full_screen_description),
                AirPlayPersistence.loadHideTopBar(this) &&
                    AirPlayPersistence.loadHideBottomBar(this),
            ) { enabled ->
                AirPlayPersistence.saveHideTopBar(this, enabled)
                AirPlayPersistence.saveHideBottomBar(this, enabled)
            }
        }
        wideSection(parent, getString(R.string.display_calibration)) {
            displayCalibrationControls(it)
        }
        wideSection(parent, getString(R.string.airplay_icon)) {
            airPlayAppearanceControls(it)
        }
    }

    private fun buildWideAudioSettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.settings_category_audio))
        wideSection(parent, getString(R.string.navigation_audio)) {
            navigationAudioControl(it)
        }
        if (resources.getBoolean(R.bool.config_advanced_audio_channel_mapping)) {
            wideSection(parent, getString(R.string.audio_advanced)) {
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
            getString(R.string.hide_top_bar),
            getString(R.string.hide_top_bar_description),
            AirPlayPersistence.loadHideTopBar(this),
        ) { enabled ->
            AirPlayPersistence.saveHideTopBar(this, enabled)
        }
        toggle(
            parent,
            getString(R.string.hide_bottom_bar),
            getString(R.string.hide_bottom_bar_description),
            AirPlayPersistence.loadHideBottomBar(this),
        ) { enabled ->
            AirPlayPersistence.saveHideBottomBar(this, enabled)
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
        }
    }

    private fun buildWideSystemSettings(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.settings_category_diagnostics))
        parent.addView(
            button(getString(R.string.head_info_title), false) {
                headUnitInfoSnapshot = null
                headUnitInfoFailed = false
                page = "head_unit_info"
                render()
            },
            matchButton(0, 60),
        )
        parent.addView(label(getString(R.string.head_info_description), 14, MUTED).apply {
            setPadding(0, dp(8), 0, dp(12))
        })
        parent.addView(
            button(getString(R.string.goc_firmware_title), false) {
                gocFirmwareSnapshot = null
                gocFirmwareOperationDetail = null
                page = "goc_firmware"
                render()
            },
            matchButton(4, 60),
        )
        parent.addView(label(getString(R.string.goc_firmware_description), 14, MUTED).apply {
            setPadding(0, dp(8), 0, dp(12))
        })
        wideSection(parent, getString(R.string.identity_and_appearance)) {
            editableSetting(
                it,
                getString(R.string.manufacturer),
                AirPlayPersistence.loadManufacturer(this),
            ) { value ->
                AirPlayPersistence.saveManufacturer(this, value)
            }
            editableSetting(
                it,
                getString(R.string.model),
                AirPlayPersistence.loadModel(this),
            ) { value ->
                AirPlayPersistence.saveModel(this, value)
            }
            editableSetting(
                it,
                getString(R.string.oem_label),
                AirPlayPersistence.loadOemLabel(this),
            ) { value ->
                AirPlayPersistence.saveOemLabel(this, value)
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
        wideSection(parent, getString(R.string.diagnostics)) {
            toggle(
                it,
                getString(R.string.debug_logs),
                getString(R.string.debug_logs_description),
                AirPlayPersistence.loadDebugLogsEnabled(this),
            ) { enabled ->
                AirPlayPersistence.saveDebugLogsEnabled(this, enabled)
            }
            rootProbeControl(it)
        }
        wideSection(parent, getString(R.string.about_and_diagnostics)) {
            it.addView(
                button(getString(R.string.about_geekplay), false) {
                    page = "about"
                    render()
                },
                matchButton(0, 60),
            )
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
            it.addView(exportButton, matchButton(10, 60))
        }
        wideSection(parent, getString(R.string.system_summary)) {
            detailValue(it, getString(R.string.version_label), version())
            detailValue(
                it,
                getString(R.string.session_label),
                getString(
                    when {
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
                    CarPlayBackgroundSession.stop {
                        runOnUiThread { finishAndRemoveTask() }
                    }
                },
                matchButton(20, 56),
            )
        }
    }

    private fun airPlayAppearanceControls(parent: LinearLayout) {
        detailValue(
            parent,
            getString(R.string.airplay_icon),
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
        parent.addView(
            button(getString(R.string.safe_area), false) {
                openSafeAreaEditor()
            },
            matchButton(20, 56),
        )
        parent.addView(
            button(getString(R.string.reset_safe_area), false) {
                resetSafeArea()
            },
            matchButton(8, 56),
        )
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            parent.addView(
                label(
                    getString(R.string.android_legacy_compatibility_description),
                    14,
                    MUTED,
                ).apply { setPadding(0, dp(20), 0, 0) },
            )
        }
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


    private fun buildCarPlayDetail(
        parent: LinearLayout,
        includeTitle: Boolean = true,
    ) {
        if (selectedCarPlayRoute == CarPlayRoute.WIRED) {
            if (includeTitle) wideTitle(parent, getString(R.string.wired_carplay_title))
            detailValue(
                parent,
                getString(R.string.connection_status),
                getString(
                    if (AirPlayPersistence.loadWiredEnabled(this)) {
                        R.string.common_enabled
                    } else {
                        R.string.common_disabled
                    },
                ),
            )
            detailValue(
                parent,
                getString(R.string.connection_method),
                getString(R.string.usb_data_connection),
            )
            parent.addView(
                label(getString(R.string.wired_detail_description), 14, MUTED).apply {
                    setPadding(0, dp(16), 0, 0)
                },
            )
            return
        }

        if (includeTitle) wideTitle(parent, getString(R.string.wireless_carplay_title))
        if (!com.shilapi.xcertplay.system.GkuiPlatform.allowsWireless(this)) {
            parent.addView(label(getString(R.string.wireless_requires_gkui), 18, WARNING, true))
            parent.addView(label(getString(R.string.wireless_platform_unrecognized), 15, MUTED).apply {
                setPadding(0, dp(10), 0, 0)
            })
            return
        }
        val hotspotMode = AirPlayPersistence.loadWirelessHotspotMode(this)
        startWirelessLookupsIfNeeded(hotspotMode)
        wirelessModeSelector(parent, hotspotMode)
        wirelessCandidatePicker(parent, hotspotMode)

        if (hotspotMode == WirelessHotspotMode.MANUAL) {
            automaticLookupStatus(
                parent = parent,
                state = hotspotLookupState,
                loadingText = R.string.head_unit_hotspot_detecting,
                readyText = R.string.head_unit_hotspot_detected,
                failedText = R.string.head_unit_hotspot_not_found,
            )
            editableSetting(
                parent,
                getString(R.string.hotspot_ssid),
                AirPlayPersistence.loadManualHotspotSsid(this),
                editable = hotspotLookupState == AutomaticLookupState.FAILED,
            ) { value ->
                AirPlayPersistence.saveManualHotspotSsid(this, value)
            }
            editableSetting(
                parent,
                getString(R.string.hotspot_password),
                AirPlayPersistence.loadManualHotspotPassphrase(this),
                password = true,
                editable = hotspotLookupState == AutomaticLookupState.FAILED,
            ) { value ->
                AirPlayPersistence.saveManualHotspotPassphrase(this, value)
            }
            editableSetting(
                parent,
                getString(R.string.hotspot_channel),
                AirPlayPersistence.loadManualHotspotChannel(this).toString(),
                numeric = true,
                editable = hotspotLookupState == AutomaticLookupState.FAILED,
            ) { value ->
                AirPlayPersistence.saveManualHotspotChannel(this, value.toIntOrNull() ?: 0)
            }
        } else {
            parent.addView(
                label(getString(R.string.wifi_direct_persistent_description), 14, MUTED).apply {
                    setPadding(0, dp(12), 0, 0)
                },
            )
        }
        rememberedWirelessDeviceList(parent)
    }

    private fun wirelessCandidatePicker(
        parent: LinearLayout,
        hotspotMode: WirelessHotspotMode,
    ) {
        parent.addView(label(getString(R.string.available_iphones), 15, TEXT, true).apply {
            setPadding(0, dp(20), 0, dp(4))
        })
        parent.addView(
            label(getString(R.string.available_iphones_description), 13, MUTED).apply {
                setPadding(0, 0, 0, dp(8))
            },
        )
        when (iphoneLookupState) {
            AutomaticLookupState.IDLE,
            AutomaticLookupState.LOADING ->
                parent.addView(label(getString(R.string.paired_iphone_detecting), 13, MUTED))
            AutomaticLookupState.FAILED ->
                parent.addView(label(getString(R.string.paired_iphone_lookup_failed), 13, WARNING))
            AutomaticLookupState.READY -> {
                if (connectedIphoneCandidates.isEmpty()) {
                    parent.addView(label(getString(R.string.no_connected_iphones), 13, MUTED))
                } else {
                    connectedIphoneCandidates.forEach { device ->
                        wirelessCandidateRow(parent, device)
                    }
                }
            }
        }

        val selectedDevice = connectedIphoneCandidates.firstOrNull {
            it.address == selectedWirelessCandidateAddress
        }
        val networkReady = selectedDevice != null &&
            wirelessConfigurationReady(hotspotMode, selectedDevice.address)
        val connect = button(getString(R.string.connect_selected_iphone), true) {
            selectedDevice ?: return@button
            AirPlayPersistence.saveWirelessBluetoothAddress(this, selectedDevice.address)
            AirPlayPersistence.saveWirelessBluetoothName(this, selectedDevice.name)
            AirPlayPersistence.saveWirelessEnabled(this, true)
            connect()
        }.apply {
            isEnabled = networkReady
            alpha = if (networkReady) 1f else 0.52f
        }
        parent.addView(connect, matchButton(12, 58))
        if (selectedDevice == null) {
            parent.addView(label(getString(R.string.select_iphone_to_connect), 13, MUTED).apply {
                setPadding(0, dp(7), 0, 0)
            })
        } else if (!networkReady) {
            val message = if (
                AirPlayPersistence.loadWiredEnabled(this) &&
                wiredIphoneAttached()
            ) {
                R.string.disconnect_usb_before_wireless
            } else {
                R.string.wireless_network_not_ready
            }
            parent.addView(label(getString(message), 13, WARNING).apply {
                setPadding(0, dp(7), 0, 0)
            })
        }
    }

    private fun wirelessConfigurationReady(
        hotspotMode: WirelessHotspotMode,
        bluetoothAddress: String,
    ): Boolean {
        if (!com.shilapi.xcertplay.system.GkuiPlatform.allowsWireless(this)) return false
        if (
            hotspotMode == WirelessHotspotMode.MANUAL &&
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
            wiredIphoneAttached = wiredIphoneAttached(),
            wirelessConfigured = wirelessConfigured,
        ) == CarPlayLaunchMode.WIRELESS
    }

    private fun wiredIphoneAttached(): Boolean =
        (getSystemService(Context.USB_SERVICE) as? UsbManager)
            ?.deviceList
            ?.values
            ?.any {
                it.vendorId ==
                    com.shilapi.xcertplay.orchestration.CarPlayRuntimeConfig.APPLE_VENDOR_ID
            } == true

    private fun wirelessCandidateRow(
        parent: LinearLayout,
        device: EcarxConnectedDevice,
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

    private fun rememberedWirelessDeviceList(parent: LinearLayout) {
        parent.addView(label(getString(R.string.remembered_iphones), 15, TEXT, true).apply {
            setPadding(0, dp(22), 0, dp(4))
        })
        parent.addView(
            label(getString(R.string.remembered_iphones_description), 13, MUTED).apply {
                setPadding(0, 0, 0, dp(8))
            },
        )
        val devices = AirPlayPersistence.loadWirelessCarPlayDevices(this)
        if (devices.isEmpty()) {
            parent.addView(label(getString(R.string.no_remembered_iphones), 13, MUTED))
            return
        }
        devices.forEach { device ->
            val connected = connectedIphoneCandidates.any { it.address == device.address }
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
                            device.name.ifBlank { getString(R.string.unnamed_iphone) },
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
                                device.address,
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
                    AirPlayPersistence.forgetWirelessCarPlayDevice(this, device.address)
                    if (selectedWirelessCandidateAddress == device.address) {
                        selectedWirelessCandidateAddress = null
                    }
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

    private fun wirelessModeSelector(
        parent: LinearLayout,
        currentMode: WirelessHotspotMode,
    ) {
        parent.addView(
            label(getString(R.string.wireless_network_mode), 14, MUTED).apply {
                setPadding(0, dp(12), 0, dp(8))
            },
        )
        val choices = row()
        choices.addView(
            wirelessModeOption(
                mode = WirelessHotspotMode.MANUAL,
                currentMode = currentMode,
                title = getString(R.string.fixed_head_unit_hotspot),
                description = getString(R.string.fixed_head_unit_hotspot_description),
            ),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        choices.addView(
            wirelessModeOption(
                mode = WirelessHotspotMode.WIFI_P2P,
                currentMode = currentMode,
                title = getString(R.string.wifi_direct),
                description = getString(R.string.wifi_direct_mode_description),
            ),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            },
        )
        parent.addView(choices)
    }

    private fun wirelessModeOption(
        mode: WirelessHotspotMode,
        currentMode: WirelessHotspotMode,
        title: String,
        description: String,
    ): View {
        val selected = mode == currentMode
        return row().apply {
            isSelected = selected
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(88)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(
                if (selected) SURFACE else BG,
                if (selected) ACCENT else BORDER,
                radiusDp = 8,
            )
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (mode != AirPlayPersistence.loadWirelessHotspotMode(this@GeekPlayActivity)) {
                    AirPlayPersistence.saveWirelessHotspotMode(this@GeekPlayActivity, mode)
                    if (mode == WirelessHotspotMode.MANUAL) {
                        hotspotLookupState = AutomaticLookupState.IDLE
                    }
                    render()
                }
            }
            addView(
                RadioButton(this@GeekPlayActivity).apply {
                    isChecked = selected
                    isClickable = false
                    isFocusable = false
                    buttonTintList = ColorStateList(
                        arrayOf(
                            intArrayOf(android.R.attr.state_checked),
                            intArrayOf(),
                        ),
                        intArrayOf(ACCENT, MUTED),
                    )
                },
                LinearLayout.LayoutParams(dp(42), dp(52)),
            )
            addView(
                column().apply {
                    addView(label(title, 17, if (selected) ACCENT else TEXT, true))
                    addView(label(description, 13, MUTED).apply {
                        setPadding(0, dp(3), dp(8), 0)
                    })
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            if (selected) {
                addView(label(getString(R.string.current_selection), 13, ACCENT, true))
            }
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

    private fun transportRow(
        parent: LinearLayout,
        route: CarPlayRoute,
        title: String,
        description: String,
        enabled: Boolean,
        available: Boolean = true,
        save: (Boolean) -> Unit,
    ) {
        val selected = selectedCarPlayRoute == route
        val line = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = rounded(
                if (selected) SURFACE else BG,
                if (selected) ACCENT else BORDER,
                radiusDp = 8,
            )
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (!selected) {
                    selectedCarPlayRoute = route
                    render()
                }
            }
        }
        line.addView(
            label(if (route == CarPlayRoute.WIRED) "USB" else "Wi-Fi", 14, TEXT, true).apply {
                gravity = Gravity.CENTER
            },
            LinearLayout.LayoutParams(dp(72), dp(52)),
        )
        val copy = column().apply {
            addView(label(title, 20, TEXT, true))
            addView(label(description, 14, MUTED).apply { setPadding(0, dp(4), dp(16), 0) })
        }
        line.addView(copy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(
            Switch(this).apply {
                contentDescription = title
                isChecked = enabled
                isEnabled = available
                alpha = if (available) 1f else 0.5f
                minHeight = dp(56)
                buttonTintList = ColorStateList.valueOf(ACCENT)
                setOnCheckedChangeListener { _, checked -> save(checked) }
            },
        )
        parent.addView(
            line,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10) },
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
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else if (numeric) {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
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
        if (hotspotMode == WirelessHotspotMode.MANUAL) {
            detectHeadUnitHotspot()
        }
    }

    private fun detectConnectedIphoneCandidates() {
        if (iphoneLookupState != AutomaticLookupState.IDLE) return
        iphoneLookupState = AutomaticLookupState.LOADING
        val generation = ++iphoneLookupGeneration
        Thread(
            {
                val result = runCatching {
                    EcarxConnectedIphoneLookup(this).use {
                        it.connectedDevices()
                    }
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
                        if (devices.none { it.address == selectedWirelessCandidateAddress }) {
                            selectedWirelessCandidateAddress = null
                        }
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
        if (!com.shilapi.xcertplay.system.GkuiPlatform.allowsWireless(this)) return
        if (wirelessBluetoothReceiverRegistered) return
        wirelessBluetoothReceiverRegistered = runCatching {
            val filter = EcarxBluetoothConnectionBroadcasts.intentFilter()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(
                    wirelessBluetoothReceiver,
                    filter,
                    Manifest.permission.BLUETOOTH,
                    handler,
                    Context.RECEIVER_EXPORTED,
                )
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(
                    wirelessBluetoothReceiver,
                    filter,
                    Manifest.permission.BLUETOOTH,
                    handler,
                )
            }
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

    private fun buildGocFirmwareManagement(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.goc_firmware_title))
        parent.addView(label(getString(R.string.goc_firmware_description), 15, MUTED).apply {
            setPadding(0, dp(10), 0, dp(14))
        })

        val snapshot = gocFirmwareSnapshot
        if (snapshot == null) {
            parent.addView(
                label(
                    getString(R.string.goc_management_loading),
                    15,
                    if (gocFirmwareOperationFailed) WARNING else MUTED,
                ),
            )
            return
        }

        if (gocUnavailableDiagnosticsRequired(snapshot)) {
            buildGocUnavailableDiagnostics(parent, snapshot)
        }

        wideSection(parent, getString(R.string.goc_test_section)) { test ->
            test.addView(label(getString(R.string.goc_test_description), 15, MUTED))
            buildGocTestIphonePicker(test, snapshot)
        }

        wideSection(parent, getString(R.string.goc_restore_section)) { restore ->
            restore.addView(label(getString(R.string.goc_restore_description), 15, MUTED))
            val canRestoreNow = snapshot.canRestore && !CarPlayBackgroundSession.hasSession()
            restore.addView(
                button(getString(R.string.goc_restore_button), false) {
                    confirmGocRestore()
                }.apply {
                    isEnabled = canRestoreNow && !gocFirmwareOperationInProgress
                    alpha = if (isEnabled) 1f else 0.52f
                },
                matchButton(12, 58),
            )
            if (!canRestoreNow) {
                val message = when {
                    CarPlayBackgroundSession.hasSession() -> R.string.goc_disconnect_first
                    snapshot.failure != null ||
                        !snapshot.rootAvailable ||
                        !snapshot.payloadReady -> R.string.goc_management_unavailable
                    else -> R.string.goc_restore_unavailable
                }
                restore.addView(label(getString(message), 13, MUTED).apply {
                    setPadding(0, dp(7), 0, 0)
                })
            }
        }
    }

    private fun gocUnavailableDiagnosticsRequired(
        snapshot: E01GocFirmwareSnapshot,
    ): Boolean = !snapshot.temporaryActive && (
        snapshot.failure != null ||
            !snapshot.rootAvailable ||
            !snapshot.payloadReady ||
            !snapshot.canStartTemporaryTest
        )

    private fun buildGocUnavailableDiagnostics(
        parent: LinearLayout,
        snapshot: E01GocFirmwareSnapshot,
    ) {
        wideSection(parent, getString(R.string.goc_unavailable_diagnostics)) { diagnostics ->
            snapshot.failure?.let { failure ->
                detailValue(
                    diagnostics,
                    getString(R.string.goc_operation_failure_reason),
                    failure,
                )
            }
            detailValue(
                diagnostics,
                getString(R.string.goc_root_status),
                getString(
                    if (snapshot.rootAvailable) {
                        R.string.goc_root_available
                    } else {
                        R.string.goc_root_unavailable
                    },
                ),
            )
            detailValue(
                diagnostics,
                getString(R.string.goc_system_file),
                gocFirmwareIdentity(snapshot.systemKind, snapshot.systemSha256),
            )
            detailValue(
                diagnostics,
                getString(R.string.goc_system_mount),
                gocMountStatus(snapshot),
            )
            detailValue(
                diagnostics,
                getString(R.string.goc_system_service),
                snapshot.serviceState ?: getString(R.string.goc_status_unknown),
            )
            detailValue(
                diagnostics,
                getString(R.string.goc_backup_status),
                if (snapshot.backupExists) {
                    gocFirmwareIdentity(snapshot.backupKind, snapshot.backupSha256)
                } else {
                    getString(R.string.goc_backup_missing)
                },
            )
            detailValue(
                diagnostics,
                getString(R.string.goc_payload_status),
                getString(
                    if (snapshot.payloadReady) {
                        R.string.goc_payload_ready
                    } else {
                        R.string.goc_payload_unavailable
                    },
                ),
            )
            detailValue(
                diagnostics,
                getString(R.string.goc_supervisor_status),
                gocStatusWithDetail(
                    gocTemporaryStateLabel(snapshot.temporaryState),
                    snapshot.temporaryDetail,
                ),
            )
            detailValue(
                diagnostics,
                getString(R.string.goc_wireless_test_status),
                gocStatusWithDetail(
                    gocTestStageLabel(snapshot.testStage),
                    snapshot.testDetail,
                ),
            )
            snapshot.testFailure?.let { failure ->
                detailValue(
                    diagnostics,
                    getString(R.string.goc_test_failure_reason),
                    failure,
                )
            }
        }
    }

    private fun gocFirmwareIdentity(
        kind: E01GocFirmwareKind,
        sha256: String?,
    ): String {
        val kindLabel = getString(
            when (kind) {
                E01GocFirmwareKind.ORIGINAL -> R.string.goc_system_original
                E01GocFirmwareKind.GEEKPLAY -> R.string.goc_system_geekplay
                E01GocFirmwareKind.REPLACED -> R.string.goc_system_replaced
                E01GocFirmwareKind.UNKNOWN -> R.string.goc_system_unknown
                E01GocFirmwareKind.UNREADABLE -> R.string.goc_system_unreadable
            },
        )
        return sha256?.let { getString(R.string.goc_identity_with_sha, kindLabel, it) }
            ?: kindLabel
    }

    private fun gocMountStatus(snapshot: E01GocFirmwareSnapshot): String {
        val source = snapshot.systemMountSource ?: return getString(R.string.goc_mount_unknown)
        return when (snapshot.systemMountReadOnly) {
            true -> getString(R.string.goc_mount_read_only, source)
            false -> getString(R.string.goc_mount_read_write, source)
            null -> source
        }
    }

    private fun gocTemporaryStateLabel(state: E01GocTemporaryState): String = getString(
        when (state) {
            E01GocTemporaryState.IDLE -> R.string.goc_stage_not_started
            E01GocTemporaryState.STARTING -> R.string.goc_temporary_starting
            E01GocTemporaryState.READY -> R.string.goc_temporary_ready
            E01GocTemporaryState.RESTORING -> R.string.goc_temporary_restoring
            E01GocTemporaryState.RESTORED -> R.string.goc_temporary_restored
            E01GocTemporaryState.FAILED -> R.string.goc_temporary_failed
        },
    )

    private fun gocStatusWithDetail(status: String, detail: String?): String =
        detail?.takeIf { it.isNotBlank() }
            ?.let { getString(R.string.choice_summary, status, it) }
            ?: status

    private fun buildGocFirmwareOperationStatus(parent: LinearLayout) {
        when (gocFirmwareOperationKind ?: GocFirmwareOperationKind.TEMPORARY_TEST) {
            GocFirmwareOperationKind.TEMPORARY_TEST ->
                buildGocTemporaryTestStatus(parent)
            GocFirmwareOperationKind.INSTALL ->
                buildGocSystemOperationStatus(parent, GocFirmwareOperationKind.INSTALL)
            GocFirmwareOperationKind.RESTORE ->
                buildGocSystemOperationStatus(parent, GocFirmwareOperationKind.RESTORE)
        }
    }

    private fun buildGocTemporaryTestStatus(parent: LinearLayout) {
        wideTitle(parent, getString(R.string.goc_test_section))
        val snapshot = gocFirmwareSnapshot
        val progress = gocTemporaryProgress ?: snapshot?.let {
            E01GocTemporaryProgress(
                temporaryState = it.temporaryState,
                temporaryDetail = it.temporaryDetail,
                testStage = it.testStage,
                testDetail = it.testDetail,
                testFailure = it.testFailure,
            )
        }
        val testPassed = snapshot?.testPassed == true
        val failed = progress?.testStage == E01GocTestStage.FAILED ||
            progress?.testFailure != null ||
            gocFirmwareOperationFailed
        val temporaryActive = progress?.temporaryState in setOf(
            E01GocTemporaryState.STARTING,
            E01GocTemporaryState.READY,
            E01GocTemporaryState.RESTORING,
        )
        val statusText = when {
            failed -> getString(R.string.goc_test_result_failed)
            testPassed && temporaryActive -> getString(R.string.goc_test_result_passed_active)
            testPassed -> getString(R.string.goc_test_result_passed)
            else -> getString(R.string.goc_test_result_running)
        }
        parent.addView(
            label(statusText, 20, if (failed) WARNING else ACCENT, true).apply {
                setPadding(0, dp(8), 0, dp(16))
            },
        )

        wideSection(parent, getString(R.string.goc_operation_progress)) { content ->
            val stage = if (
                gocFirmwareOperationInProgress &&
                progress?.testStage in setOf(null, E01GocTestStage.NOT_STARTED)
            ) {
                E01GocTestStage.SUPERVISOR_STARTING
            } else {
                progress?.testStage ?: E01GocTestStage.SUPERVISOR_STARTING
            }
            detailValue(
                content,
                getString(R.string.goc_operation_current_step),
                gocTestStageLabel(stage),
            )
            addGocProgressSteps(
                content,
                labels = listOf(
                    getString(R.string.goc_step_candidate),
                    getString(R.string.goc_step_mfi),
                    getString(R.string.goc_step_spp),
                    getString(R.string.goc_step_carplay),
                    getString(R.string.goc_step_restore_service),
                ),
                currentIndex = temporaryStepIndex(stage, progress?.testDetail),
                completed = temporaryCompletedSteps(stage, testPassed),
                failed = failed,
            )
            if (failed) {
                val failure = progress?.testFailure
                    ?: gocFirmwareOperationDetail
                    ?: getString(R.string.goc_failure_unknown)
                detailValue(
                    content,
                    getString(R.string.goc_operation_failure_reason),
                    failure,
                )
            }
        }

        when {
            temporaryActive || CarPlayBackgroundSession.hasSession() -> {
                parent.addView(
                    button(getString(R.string.goc_test_stop), false) {
                        stopGocTemporaryTest()
                    }.apply {
                        isEnabled = !gocFirmwareOperationInProgress
                        alpha = if (isEnabled) 1f else 0.52f
                    },
                    matchButton(4, 58),
                )
            }
            testPassed -> {
                val canInstall = snapshot?.canInstall == true
                parent.addView(
                    button(getString(R.string.goc_install_button), canInstall) {
                        confirmGocInstall()
                    }.apply {
                        isEnabled = canInstall && !gocFirmwareOperationInProgress
                        alpha = if (isEnabled) 1f else 0.52f
                    },
                    matchButton(4, 58),
                )
                if (!canInstall) {
                    parent.addView(
                        label(getString(R.string.goc_install_unavailable), 13, MUTED).apply {
                            setPadding(0, dp(7), 0, 0)
                        },
                    )
                }
            }
        }
    }

    private fun buildGocSystemOperationStatus(
        parent: LinearLayout,
        kind: GocFirmwareOperationKind,
    ) {
        wideTitle(
            parent,
            getString(
                if (kind == GocFirmwareOperationKind.INSTALL) {
                    R.string.goc_install_section
                } else {
                    R.string.goc_restore_section
                },
            ),
        )
        val progress = gocFirmwareProgress
        val stage = progress?.stage ?: E01GocFirmwareStage.VALIDATING
        val failed = stage == E01GocFirmwareStage.FAILED || gocFirmwareOperationFailed
        val completed = stage == E01GocFirmwareStage.COMPLETED && !failed
        parent.addView(
            label(
                getString(
                    when {
                        failed -> R.string.goc_operation_result_failed
                        completed -> R.string.goc_operation_result_complete
                        else -> R.string.goc_operation_result_running
                    },
                ),
                20,
                if (failed) WARNING else ACCENT,
                true,
            ).apply { setPadding(0, dp(8), 0, dp(16)) },
        )

        val labels = if (kind == GocFirmwareOperationKind.INSTALL) {
            listOf(
                getString(R.string.goc_firmware_step_validate),
                getString(R.string.goc_firmware_step_rollback),
                getString(R.string.goc_firmware_step_remount_rw),
                getString(R.string.goc_firmware_step_backup),
                getString(R.string.goc_firmware_step_stop),
                getString(R.string.goc_firmware_step_copy),
                getString(R.string.goc_firmware_step_remount_ro),
                getString(R.string.goc_firmware_step_start),
            )
        } else {
            listOf(
                getString(R.string.goc_firmware_step_validate),
                getString(R.string.goc_firmware_step_rollback),
                getString(R.string.goc_firmware_step_remount_rw),
                getString(R.string.goc_firmware_step_stop),
                getString(R.string.goc_firmware_step_restore),
                getString(R.string.goc_firmware_step_remount_ro),
                getString(R.string.goc_firmware_step_start),
            )
        }
        val activeStage = if (stage == E01GocFirmwareStage.FAILED) {
            progress?.lastActiveStage ?: E01GocFirmwareStage.VALIDATING
        } else {
            stage
        }
        val currentIndex = firmwareStepIndex(kind, activeStage)
        wideSection(parent, getString(R.string.goc_operation_progress)) { content ->
            detailValue(
                content,
                getString(R.string.goc_operation_current_step),
                gocFirmwareStageLabel(activeStage),
            )
            addGocProgressSteps(
                content,
                labels,
                currentIndex = currentIndex,
                completed = if (completed) labels.size else currentIndex,
                failed = failed,
            )
            if (failed) {
                detailValue(
                    content,
                    getString(R.string.goc_operation_failure_reason),
                    progress?.detail
                        ?: gocFirmwareOperationDetail
                        ?: getString(R.string.goc_failure_unknown),
                )
            }
        }
    }

    private fun addGocProgressSteps(
        parent: LinearLayout,
        labels: List<String>,
        currentIndex: Int,
        completed: Int,
        failed: Boolean,
    ) {
        labels.forEachIndexed { index, title ->
            val marker = when {
                index < completed -> "\u2713"
                index == currentIndex && failed -> "!"
                index == currentIndex -> "\u25cf"
                else -> "\u25cb"
            }
            val color = when {
                index < completed -> ACCENT
                index == currentIndex && failed -> WARNING
                index == currentIndex -> TEXT
                else -> MUTED
            }
            parent.addView(
                label("$marker  $title", 15, color, index <= currentIndex).apply {
                    setPadding(0, dp(8), 0, dp(8))
                },
            )
        }
    }

    private fun temporaryStepIndex(stage: E01GocTestStage, detail: String?): Int = when (stage) {
        E01GocTestStage.NOT_STARTED,
        E01GocTestStage.SUPERVISOR_STARTING,
        E01GocTestStage.CANDIDATE_READY -> 0
        E01GocTestStage.MFI_PREPARING,
        E01GocTestStage.MFI_READY -> 1
        E01GocTestStage.SPP_CONNECTING,
        E01GocTestStage.SPP_CONNECTED -> 2
        E01GocTestStage.CARPLAY_STARTING,
        E01GocTestStage.CARPLAY_ACTIVE -> 3
        E01GocTestStage.RESTORING,
        E01GocTestStage.RESTORED -> 4
        E01GocTestStage.FAILED -> when {
            detail.orEmpty().startsWith("mfi", ignoreCase = true) -> 1
            detail.orEmpty().startsWith("wireless spp", ignoreCase = true) -> 2
            detail.orEmpty().startsWith("wireless", ignoreCase = true) -> 3
            else -> 0
        }
    }

    private fun temporaryCompletedSteps(stage: E01GocTestStage, testPassed: Boolean): Int =
        when {
            stage == E01GocTestStage.RESTORED && testPassed -> 5
            stage == E01GocTestStage.RESTORING -> 4
            testPassed -> 4
            stage == E01GocTestStage.CARPLAY_STARTING -> 3
            stage == E01GocTestStage.SPP_CONNECTED -> 3
            stage == E01GocTestStage.SPP_CONNECTING -> 2
            stage == E01GocTestStage.MFI_READY -> 2
            stage == E01GocTestStage.MFI_PREPARING -> 1
            stage == E01GocTestStage.CANDIDATE_READY -> 1
            else -> 0
        }

    private fun buildGocTestIphonePicker(
        parent: LinearLayout,
        snapshot: E01GocFirmwareSnapshot,
    ) {
        val hotspotMode = AirPlayPersistence.loadWirelessHotspotMode(this)
        startWirelessLookupsIfNeeded(hotspotMode)
        parent.addView(label(getString(R.string.available_iphones), 15, TEXT, true).apply {
            setPadding(0, dp(18), 0, dp(6))
        })
        when (iphoneLookupState) {
            AutomaticLookupState.IDLE,
            AutomaticLookupState.LOADING ->
                parent.addView(label(getString(R.string.paired_iphone_detecting), 13, MUTED))
            AutomaticLookupState.FAILED ->
                parent.addView(label(getString(R.string.paired_iphone_lookup_failed), 13, WARNING))
            AutomaticLookupState.READY -> {
                if (connectedIphoneCandidates.isEmpty()) {
                    parent.addView(label(getString(R.string.no_connected_iphones), 13, MUTED))
                } else {
                    connectedIphoneCandidates.forEach { wirelessCandidateRow(parent, it) }
                }
            }
        }
        val selectedDevice = connectedIphoneCandidates.firstOrNull {
            it.address == selectedWirelessCandidateAddress
        }
        val networkReady = selectedDevice != null &&
            wirelessConfigurationReady(hotspotMode, selectedDevice.address)
        val activeTest = snapshot.temporaryActive
        val blockedMessage = gocTemporaryTestBlockedMessage(
            snapshot = snapshot,
            selectedDevice = selectedDevice,
            networkReady = networkReady,
        )
        val canStart = blockedMessage == null && !activeTest
        parent.addView(
            button(
                getString(
                    if (activeTest) {
                        R.string.goc_test_view_progress
                    } else {
                        R.string.goc_test_start
                    },
                ),
                primary = canStart || activeTest,
            ) {
                when {
                    activeTest -> openGocTemporaryTestProgress()
                    blockedMessage != null -> showGocTemporaryTestBlocked(blockedMessage)
                    selectedDevice != null -> confirmGocTemporaryTest(selectedDevice)
                }
            }.apply {
                isEnabled = !gocFirmwareOperationInProgress
                alpha = if (isEnabled) 1f else 0.52f
            },
            matchButton(14, 58),
        )
        blockedMessage?.let {
            parent.addView(label(it, 13, WARNING).apply {
                setPadding(0, dp(7), 0, 0)
            })
        }
    }

    private fun gocTemporaryTestBlockedMessage(
        snapshot: E01GocFirmwareSnapshot,
        selectedDevice: EcarxConnectedDevice?,
        networkReady: Boolean,
    ): String? = when {
        snapshot.temporaryActive -> null
        CarPlayBackgroundSession.hasSession() -> getString(R.string.goc_disconnect_first)
        snapshot.failure != null ||
            !snapshot.rootAvailable ||
            !snapshot.payloadReady -> getString(R.string.goc_management_unavailable)
        !snapshot.canStartTemporaryTest -> getString(R.string.goc_test_system_unavailable)
        selectedDevice == null -> getString(R.string.goc_test_phone_required)
        !networkReady -> getString(R.string.goc_test_network_required)
        else -> null
    }

    private fun showGocTemporaryTestBlocked(message: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.goc_test_unavailable_title)
            .setMessage(message)
            .setPositiveButton(R.string.common_done, null)
            .show()
    }

    private fun openGocTemporaryTestProgress() {
        page = PAGE_GOC_OPERATION
        gocFirmwareOperationKind = GocFirmwareOperationKind.TEMPORARY_TEST
        restoreGocOperationProgress()
        render()
    }

    private fun refreshGocFirmwareInfo() {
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
                    gocTemporaryProgress = E01GocTemporaryProgress(
                        temporaryState = snapshot.temporaryState,
                        temporaryDetail = snapshot.temporaryDetail,
                        testStage = snapshot.testStage,
                        testDetail = snapshot.testDetail,
                        testFailure = snapshot.testFailure,
                    )
                    if (isGocPage()) render()
                }
            },
            "geekplay-goc-inspect",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun confirmGocTemporaryTest(device: EcarxConnectedDevice) {
        AlertDialog.Builder(this)
            .setTitle(R.string.goc_test_confirm_title)
            .setMessage(R.string.goc_test_confirm_message)
            .setPositiveButton(R.string.goc_test_start) { _, _ ->
                page = PAGE_GOC_OPERATION
                gocFirmwareOperationKind = GocFirmwareOperationKind.TEMPORARY_TEST
                gocFirmwareSnapshot = null
                gocTemporaryProgress = null
                gocFirmwareOperationInProgress = true
                gocFirmwareOperationFailed = false
                gocFirmwareOperationDetail = getString(R.string.goc_test_preparing)
                render()
                Thread(
                    {
                        val result = E01GocFirmwareManager.startTemporaryTest(applicationContext)
                        val snapshot = E01GocFirmwareManager.inspect(applicationContext)
                        runOnUiThread {
                            gocFirmwareOperationInProgress = false
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            gocFirmwareSnapshot = snapshot
                            gocTemporaryProgress =
                                E01GocFirmwareManager.temporaryProgress(applicationContext)
                            when (result) {
                                is E01GocOperationResult.Success -> {
                                    gocFirmwareOperationFailed = false
                                    gocFirmwareOperationDetail = null
                                    AirPlayPersistence.saveWirelessBluetoothAddress(
                                        this,
                                        device.address,
                                    )
                                    AirPlayPersistence.saveWirelessBluetoothName(this, device.name)
                                    selectedCarPlayRoute = CarPlayRoute.WIRELESS
                                    render()
                                    startActivity(
                                        Intent(this, CarPlayHostActivity::class.java)
                                            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                                            .putExtra(EXTRA_E01_GOC_TEMPORARY_TEST, true),
                                    )
                                }
                                is E01GocOperationResult.Failure -> {
                                    gocFirmwareOperationFailed = true
                                    gocFirmwareOperationDetail = result.detail
                                    render()
                                }
                            }
                        }
                    },
                    "geekplay-goc-temporary-start",
                ).apply {
                    isDaemon = true
                    start()
                }
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    private fun stopGocTemporaryTest() {
        val stop = {
            runGocTemporaryStop()
        }
        if (CarPlayBackgroundSession.hasSession()) {
            CarPlayBackgroundSession.stop { runOnUiThread { stop() } }
        } else {
            stop()
        }
    }

    private fun confirmGocInstall() {
        AlertDialog.Builder(this)
            .setTitle(R.string.goc_install_confirm_title)
            .setMessage(R.string.goc_install_confirm_message)
            .setPositiveButton(R.string.goc_install_button) { _, _ ->
                runGocFirmwareOperation(
                    GocFirmwareOperationKind.INSTALL,
                    "geekplay-goc-install",
                ) {
                    E01GocFirmwareManager.install(applicationContext)
                }
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    private fun confirmGocRestore() {
        AlertDialog.Builder(this)
            .setTitle(R.string.goc_restore_confirm_title)
            .setMessage(R.string.goc_restore_confirm_message)
            .setPositiveButton(R.string.goc_restore_button) { _, _ ->
                runGocFirmwareOperation(
                    GocFirmwareOperationKind.RESTORE,
                    "geekplay-goc-restore",
                ) {
                    E01GocFirmwareManager.restore(applicationContext)
                }
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    private fun runGocTemporaryStop() {
        if (gocFirmwareOperationInProgress) return
        page = PAGE_GOC_OPERATION
        gocFirmwareOperationKind = GocFirmwareOperationKind.TEMPORARY_TEST
        gocFirmwareOperationInProgress = true
        gocFirmwareOperationFailed = false
        gocFirmwareOperationDetail = null
        render()
        Thread(
            {
                val result = E01GocFirmwareManager.stopTemporaryTest(applicationContext)
                val snapshot = E01GocFirmwareManager.inspect(applicationContext)
                runOnUiThread {
                    gocFirmwareOperationInProgress = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    gocFirmwareSnapshot = snapshot
                    gocTemporaryProgress =
                        E01GocFirmwareManager.temporaryProgress(applicationContext)
                    gocFirmwareOperationFailed = result is E01GocOperationResult.Failure
                    gocFirmwareOperationDetail =
                        (result as? E01GocOperationResult.Failure)?.detail
                    render()
                }
            },
            "geekplay-goc-temporary-stop",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun runGocFirmwareOperation(
        kind: GocFirmwareOperationKind,
        threadName: String,
        operation: () -> E01GocOperationResult,
    ) {
        if (gocFirmwareOperationInProgress) return
        page = PAGE_GOC_OPERATION
        gocFirmwareOperationKind = kind
        gocFirmwareProgress = null
        gocFirmwareOperationInProgress = true
        gocFirmwareOperationFailed = false
        gocFirmwareOperationDetail = null
        render()
        Thread(
            {
                val result = operation()
                val snapshot = E01GocFirmwareManager.inspect(applicationContext)
                runOnUiThread {
                    gocFirmwareOperationInProgress = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    gocFirmwareSnapshot = snapshot
                    gocFirmwareProgress =
                        E01GocFirmwareManager.firmwareProgress(applicationContext)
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
                    if (page == PAGE_GOC_OPERATION) render()
                }
            },
            threadName,
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun gocTestStageLabel(stage: E01GocTestStage): String = getString(
        when (stage) {
            E01GocTestStage.NOT_STARTED -> R.string.goc_stage_not_started
            E01GocTestStage.SUPERVISOR_STARTING -> R.string.goc_stage_supervisor_starting
            E01GocTestStage.CANDIDATE_READY -> R.string.goc_stage_candidate_ready
            E01GocTestStage.MFI_PREPARING -> R.string.goc_stage_mfi_preparing
            E01GocTestStage.MFI_READY -> R.string.goc_stage_mfi_ready
            E01GocTestStage.SPP_CONNECTING -> R.string.goc_stage_spp_connecting
            E01GocTestStage.SPP_CONNECTED -> R.string.goc_stage_spp_connected
            E01GocTestStage.CARPLAY_STARTING -> R.string.goc_stage_carplay_starting
            E01GocTestStage.CARPLAY_ACTIVE -> R.string.goc_stage_carplay_active
            E01GocTestStage.RESTORING -> R.string.goc_stage_restoring
            E01GocTestStage.RESTORED -> R.string.goc_stage_restored
            E01GocTestStage.FAILED -> R.string.goc_stage_failed
        },
    )

    private fun gocFirmwareStageLabel(stage: E01GocFirmwareStage): String = getString(
        when (stage) {
            E01GocFirmwareStage.IDLE,
            E01GocFirmwareStage.VALIDATING -> R.string.goc_firmware_stage_validating
            E01GocFirmwareStage.PREPARING_ROLLBACK ->
                R.string.goc_firmware_stage_preparing_rollback
            E01GocFirmwareStage.REMOUNTING_READ_WRITE ->
                R.string.goc_firmware_stage_remounting_rw
            E01GocFirmwareStage.BACKING_UP -> R.string.goc_firmware_stage_backing_up
            E01GocFirmwareStage.STOPPING_SERVICE ->
                R.string.goc_firmware_stage_stopping_service
            E01GocFirmwareStage.COPYING_TARGET -> R.string.goc_firmware_stage_copying
            E01GocFirmwareStage.VERIFYING_TARGET -> R.string.goc_firmware_stage_verifying
            E01GocFirmwareStage.REMOUNTING_READ_ONLY ->
                R.string.goc_firmware_stage_remounting_ro
            E01GocFirmwareStage.STARTING_SERVICE ->
                R.string.goc_firmware_stage_starting_service
            E01GocFirmwareStage.VERIFYING_SERVICE ->
                R.string.goc_firmware_stage_verifying_service
            E01GocFirmwareStage.ROLLING_BACK -> R.string.goc_firmware_stage_rolling_back
            E01GocFirmwareStage.COMPLETED -> R.string.goc_operation_result_complete
            E01GocFirmwareStage.FAILED -> R.string.goc_operation_result_failed
        },
    )

    private fun firmwareStepIndex(
        kind: GocFirmwareOperationKind,
        stage: E01GocFirmwareStage,
    ): Int {
        val installOffset = if (kind == GocFirmwareOperationKind.INSTALL) 1 else 0
        return when (stage) {
            E01GocFirmwareStage.IDLE,
            E01GocFirmwareStage.VALIDATING -> 0
            E01GocFirmwareStage.PREPARING_ROLLBACK -> 1
            E01GocFirmwareStage.REMOUNTING_READ_WRITE -> 2
            E01GocFirmwareStage.BACKING_UP -> 3
            E01GocFirmwareStage.STOPPING_SERVICE -> 3 + installOffset
            E01GocFirmwareStage.COPYING_TARGET,
            E01GocFirmwareStage.VERIFYING_TARGET -> 4 + installOffset
            E01GocFirmwareStage.REMOUNTING_READ_ONLY -> 5 + installOffset
            E01GocFirmwareStage.STARTING_SERVICE,
            E01GocFirmwareStage.VERIFYING_SERVICE,
            E01GocFirmwareStage.ROLLING_BACK,
            E01GocFirmwareStage.COMPLETED -> 6 + installOffset
            E01GocFirmwareStage.FAILED -> 0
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
        snapshot?.sections?.forEach { section ->
            wideSection(parent, getString(section.title)) { rows ->
                section.rows.forEach { observation ->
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
                    rows.addView(line)
                }
            }
        }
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
                if (page == "head_unit_info") render()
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
                    val result = com.shilapi.xcertplay.system.E01RootProbe.probe()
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
            card.addView(label(getString(R.string.about_name_origin_body), 16, MUTED))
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
            card.addView(label(getString(R.string.open_source_body), 16, MUTED))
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

        gpsStatusView = label("", 16, MUTED).apply {
            setPadding(0, dp(14), 0, 0)
        }
        parent.addView(gpsStatusView)
        parent.addView(label(getString(R.string.gps_status_description), 14, MUTED).apply {
            setPadding(0, dp(8), 0, 0)
        })
        startGpsStatusUpdates()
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

    private fun navigationAudioControl(parent: LinearLayout) {
        val streamTypes = NavigationAudioRoute.selectableStreamTypes
        parent.addView(label(getString(R.string.navigation_channel), 18, TEXT, true).apply {
            setPadding(0, dp(4), 0, dp(8))
        })
        val streamButtons = mutableMapOf<Int, TextView>()
        fun applySelection(streamType: Int) {
            streamButtons.forEach { (candidate, view) ->
                val selected = candidate == streamType
                view.setTextColor(if (selected) BG else TEXT)
                view.background = rounded(
                    if (selected) ACCENT else SURFACE,
                    if (selected) ACCENT else BORDER,
                )
            }
        }
        val perRow = 10
        streamTypes.chunked(perRow).forEach { rowTypes ->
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
                    contentDescription = getString(R.string.navigation_stream_option, streamType)
                    setOnClickListener {
                        AirPlayPersistence.saveNavigationAudioStreamType(
                            this@GeekPlayActivity,
                            streamType,
                        )
                        applySelection(streamType)
                    }
                }
                streamButtons[streamType] = cell
                val params = LinearLayout.LayoutParams(0, dp(56), 1f)
                if (index > 0) params.leftMargin = dp(8)
                row.addView(cell, params)
            }
            repeat(perRow - rowTypes.size) {
                row.addView(
                    View(this),
                    LinearLayout.LayoutParams(0, dp(56), 1f).apply { leftMargin = dp(8) },
                )
            }
            parent.addView(row)
        }
        applySelection(AirPlayPersistence.loadNavigationAudioStreamType(this))
        toggle(
            parent,
            getString(R.string.navigation_ducking),
            getString(R.string.navigation_ducking_description),
            AirPlayPersistence.loadNavigationAudioDuckingEnabled(this),
        ) { enabled ->
            AirPlayPersistence.saveNavigationAudioDuckingEnabled(this, enabled)
            e01NavigationAudioPolicy.apply(enabled)
        }
        parent.addView(button(getString(R.string.navigation_test_channel), false) {
            testNavigationAudio()
        }, matchButton(0, 60))
        parent.addView(label(
            getString(R.string.navigation_test_description),
            14,
            MUTED,
        ).apply { setPadding(0, dp(12), 0, 0) })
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
            label(getString(R.string.steering_wheel_description), 14, MUTED).apply {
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
            },
        )


    @Suppress("DEPRECATION")
    private fun testNavigationAudio() {
        stopNavigationAudioTest()
        if (CarPlayBackgroundSession.hasSession()) {
            toast(getString(R.string.navigation_test_disconnect))
            return
        }
        val streamType = AirPlayPersistence.loadNavigationAudioStreamType(this)
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (audioManager == null) {
            toast(getString(R.string.navigation_test_audio_unavailable))
            return
        }
        val duckingEnabled = AirPlayPersistence.loadNavigationAudioDuckingEnabled(this)
        val mixResult = e01NavigationAudioPolicy.apply(duckingEnabled)
        val focusGain = navigationAudioFocusGain(
            duckingEnabled = duckingEnabled,
            allowRoutingFocusWithoutDucking =
                streamType == NavigationAudioRoute.STREAM_NAVI_TTS &&
                    mixResult.suppressesDucking,
        )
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
        setVolumeControlStream(streamType)
        navigationTestVolumeControlStream = streamType
        handler.postDelayed(
            stopNavigationTest,
            NAVIGATION_TEST_DURATION_MILLIS.toLong() + NAVIGATION_TEST_RELEASE_DELAY_MILLIS,
        )
        toast(getString(
            R.string.navigation_test_running,
            streamType,
        ))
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
        if (navigationTestVolumeControlStream != null) {
            setVolumeControlStream(AudioManager.STREAM_MUSIC)
        }
        navigationTestVolumeControlStream = null
    }

    @Suppress("DEPRECATION")
    private fun createNavigationTestTrack(streamType: Int): AudioTrack {
        val bufferSize = AudioTrack.getMinBufferSize(
            NAVIGATION_TEST_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(NAVIGATION_TEST_BUFFER_BYTES)
        // E01 routes AMap's navigation track by this legacy stream type, not AudioAttributes.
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
            wirelessEnabled = AirPlayPersistence.loadWirelessEnabled(this),
            wiredIphoneAttached = wiredIphoneAttached(),
            wirelessConfigured = wirelessConfigured,
        )
    }

    private fun currentConnectionHelp(): String = getString(
        when (currentLaunchMode()) {
            CarPlayLaunchMode.DISABLED -> R.string.stage_carplay_disabled
            CarPlayLaunchMode.WIRED -> R.string.connection_help_wired
            CarPlayLaunchMode.WIRELESS -> R.string.connection_help_wireless
            CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED ->
                R.string.stage_wireless_setup_required
        },
    )

    private fun connect() {
        if (setupError != null) { toast(setupError!!); return }
        when (currentLaunchMode()) {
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
        val preferences = getSharedPreferences("geekplay", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !preferences.getBoolean("notification_asked", false)) {
            preferences.edit().putBoolean("notification_asked", true).apply()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val open = { openProjection() }
        if (CarPlayBackgroundSession.hasSession()) CarPlayBackgroundSession.stop { runOnUiThread { open() } }
        else open()
    }
    private fun openProjection() {
        startActivity(Intent(this, CarPlayHostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private fun refreshSessionNotification() {
        if (!CarPlayBackgroundSession.hasSession()) return
        val service = Intent(this, GeekPlaySessionService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(service)
        } else {
            startService(service)
        }
    }

    private fun gocFirmwareOperationBlocksNavigation(): Boolean {
        if (page != PAGE_GOC_OPERATION) return false
        return when (gocFirmwareOperationKind) {
            GocFirmwareOperationKind.TEMPORARY_TEST ->
                gocFirmwareOperationInProgress ||
                    gocTemporaryProgress?.temporaryState in setOf(
                        E01GocTemporaryState.STARTING,
                        E01GocTemporaryState.READY,
                        E01GocTemporaryState.RESTORING,
                    ) ||
                    CarPlayBackgroundSession.hasSession()
            GocFirmwareOperationKind.INSTALL,
            GocFirmwareOperationKind.RESTORE ->
                gocFirmwareOperationInProgress || gocFirmwareProgress?.inProgress == true
            null -> false
        }
    }

    private fun refreshGocOperationProgress() {
        if (page != PAGE_GOC_OPERATION) return
        when (val kind = gocFirmwareOperationKind) {
            GocFirmwareOperationKind.TEMPORARY_TEST -> {
                val progress = E01GocFirmwareManager.temporaryProgress(applicationContext)
                if (progress != gocTemporaryProgress) {
                    gocTemporaryProgress = progress
                    if (progress.testFailure != null) {
                        gocFirmwareOperationFailed = true
                        gocFirmwareOperationDetail = progress.testFailure
                    }
                    handler.post {
                        if (page == PAGE_GOC_OPERATION &&
                            gocFirmwareOperationKind == GocFirmwareOperationKind.TEMPORARY_TEST
                        ) {
                            render()
                        }
                    }
                }
            }
            GocFirmwareOperationKind.INSTALL,
            GocFirmwareOperationKind.RESTORE -> {
                val progress = E01GocFirmwareManager.firmwareProgress(applicationContext)
                if (progress.action.name != kind.name) return
                if (gocFirmwareOperationInProgress &&
                    gocFirmwareProgress == null &&
                    !progress.inProgress
                ) {
                    return
                }
                if (progress != gocFirmwareProgress) {
                    gocFirmwareProgress = progress
                    gocFirmwareOperationInProgress = progress.inProgress
                    gocFirmwareOperationFailed =
                        progress.stage == E01GocFirmwareStage.FAILED
                    gocFirmwareOperationDetail = progress.detail
                    handler.post {
                        if (page == PAGE_GOC_OPERATION && gocFirmwareOperationKind == kind) {
                            render()
                        }
                    }
                }
            }
            null -> Unit
        }
    }

    private fun refreshStatus() {
        refreshGocOperationProgress()
        refreshVehicleData()
        val running = CarPlayBackgroundSession.hasSession()
        val launchMode = currentLaunchMode()
        status?.text = when {
            setupError != null -> getString(R.string.status_setup_attention)
            CarPlayBackgroundSession.active -> getString(R.string.status_carplay_connected)
            running -> getString(R.string.status_connecting_iphone)
            launchMode == CarPlayLaunchMode.DISABLED -> getString(R.string.carplay_disabled_short)
            launchMode == CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED ->
                getString(R.string.wireless_setup_required_short)
            else -> getString(R.string.status_ready)
        }
        if (lastRunning != running) {
            connectButton?.text = getString(
                when {
                    running -> R.string.open_carplay
                    launchMode == CarPlayLaunchMode.DISABLED ||
                        launchMode == CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED ->
                        R.string.settings
                    else -> R.string.connect_carplay
                },
            )
            disconnectButton?.visibility = if (running) View.VISIBLE else View.GONE
            disconnectButton?.isEnabled = true
            lastRunning = running
        }
        connectButton?.isEnabled = setupError == null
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
        val fileName = reportFileName()
        Thread({
            val result = runCatching {
                val report = buildString {
                    appendLine("GeekPlay ${version()} · private beta diagnostic report")
                    appendLine("Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
                    appendLine("Head unit: ${Build.MANUFACTURER} ${Build.MODEL}")
                    appendLine(
                        "Enabled transports: wired=${AirPlayPersistence.loadWiredEnabled(appContext)} " +
                            "wireless=${AirPlayPersistence.loadWirelessEnabled(appContext)}",
                    )
                    appendLine(
                        "Wireless network mode: " +
                            AirPlayPersistence.loadWirelessHotspotMode(appContext).name,
                    )
                    appendLine(
                        "Vehicle integration: hud=${AirPlayPersistence.loadHudEnabled(appContext)} " +
                            "steeringWheelSiri=" +
                            AirPlayPersistence.loadSteeringWheelSiriEnabled(appContext),
                    )
                    appendLine("Authentication: local experimental beta identity; no remote fallback")
                    appendLine("Saved video preference (may differ from active session): ${if (AirPlayPersistence.loadHevcEnabled(appContext)) "HEVC" else "H.264"}; ${AirPlayPersistence.loadFps(appContext)} fps")
                    appendLine("Icon and text size: ${com.shilapi.xcertplay.airplay.CarPlayUiScale.label(AirPlayPersistence.loadUiScalePercent(appContext))}")
                    appendLine("Saved resolution preference (may differ from active session): ${AirPlayPersistence.loadDisplayScaleTenths(appContext) * 10}%")
                    appendLine("Navigation audio stream: ${AirPlayPersistence.loadNavigationAudioStreamType(appContext)}")
                    appendLine("Session: ${if (CarPlayBackgroundSession.active) "active" else if (CarPlayBackgroundSession.hasSession()) "connecting" else "stopped"}")
                    appendLine("Head-unit board: ${Build.BOARD}; hardware: ${Build.HARDWARE}; build: ${Build.DISPLAY}")
                    appendLine()
                    appendLine("--- Read-only head-unit capabilities ---")
                    appendLine(HeadUnitDiagnostics(diagnosticContext).collect().report(diagnosticContext))
                    appendLine()
                    appendLine("--- Last display negotiation (timestamps distinguish it from current settings) ---")
                    appendLine(DisplayDiagnosticSnapshot.report(appContext))
                    appendLine()
                    appendLine("--- E01 GOC temporary test ---")
                    appendLine(E01GocFirmwareManager.diagnosticReport(appContext))
                    appendLine()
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
    private fun version() = packageManager.getPackageInfo(packageName, 0).versionName ?: "0.1.0-beta.1"
    private fun section(parent: LinearLayout, title: String, build: (LinearLayout) -> Unit) {
        val card = card(); card.addView(label(title, 22, TEXT, true).apply { setPadding(0, 0, 0, dp(16)) }); build(card)
        parent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })
    }
    private fun toggle(parent: LinearLayout, title: String, description: String, value: Boolean, save: (Boolean) -> Unit) {
        val line = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, dp(12)) }
        val text = column(); text.addView(label(title, 18, TEXT, true)); text.addView(label(description, 14, MUTED).apply { setPadding(0, dp(6), dp(16), 0) })
        line.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(Switch(this).apply { contentDescription = title; isChecked = value; minHeight = dp(56); buttonTintList = ColorStateList.valueOf(ACCENT); setOnCheckedChangeListener { _, checked -> save(checked) } })
        parent.addView(line)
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
            AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(options.toTypedArray(), selection) { _, index -> pendingSelection = index }
                .setPositiveButton(
                    if (reconnectOnChange && CarPlayBackgroundSession.hasSession()) {
                        getString(R.string.common_apply_and_reconnect)
                    } else {
                        getString(R.string.common_save)
                    },
                ) { _, _ ->
                    if (pendingSelection != selection) {
                        selection = pendingSelection
                        save(selection)
                        button.text = getString(R.string.choice_summary, title, options[selection])
                        if (reconnectOnChange && CarPlayBackgroundSession.hasSession()) {
                            connect()
                        }
                    }
                }.setNegativeButton(R.string.common_cancel, null).show()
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
        private val BG = Color.rgb(15, 17, 18)
        private val SURFACE = Color.rgb(26, 29, 30)
        private val BORDER = Color.rgb(55, 61, 60)
        private val ACCENT = Color.rgb(92, 214, 146)
        private val TEXT = Color.rgb(239, 242, 240)
        private val MUTED = Color.rgb(168, 176, 172)
        private val WARNING = Color.rgb(235, 184, 94)
        private const val NAVIGATION_TEST_DURATION_MILLIS = 5_000
        private const val NAVIGATION_TEST_RELEASE_DELAY_MILLIS = 200L
        private const val NAVIGATION_TEST_SAMPLE_RATE = 44_100
        private const val NAVIGATION_TEST_BUFFER_BYTES = 4_096
        private const val NAVIGATION_TEST_CHIME_CYCLE_MILLIS = 1_000
        private const val NAVIGATION_TEST_FIRST_NOTE_MILLIS = 280
        private const val NAVIGATION_TEST_SECOND_NOTE_START_MILLIS = 420
        private const val NAVIGATION_TEST_FIRST_NOTE_HZ = 523
        private const val NAVIGATION_TEST_SECOND_NOTE_HZ = 659
        private const val NAVIGATION_TEST_AMPLITUDE = Short.MAX_VALUE * 0.22
        private const val MILLIS_PER_SECOND = 1_000
        private const val BLUETOOTH_PROFILE_SETTLE_MILLIS = 250L
        private const val VEHICLE_DATA_GRID_COLUMNS = 2
        private const val WIDE_SETTINGS_MIN_WIDTH_PX = 1_400
        private const val STATE_SETTINGS_CATEGORY = "settings_category"
        private const val STATE_GOC_OPERATION_KIND = "goc_operation_kind"
        private const val PAGE_GOC_FIRMWARE = "goc_firmware"
        private const val PAGE_GOC_OPERATION = "goc_operation"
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
        private const val STATE_CARPLAY_ROUTE = "carplay_route"
    }
}
