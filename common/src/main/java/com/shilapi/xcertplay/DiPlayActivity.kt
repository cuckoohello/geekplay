// SPDX-License-Identifier: AGPL-3.0-only
// UI copy and visual language adapted from DiAuto. See docs/THIRD_PARTY_NOTICES.md.
package com.shilapi.xcertplay

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin

/** DiAuto's visual language, with a connection flow for an independent CarPlay receiver. */
class DiPlayActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private var page = "home"
    private var setupError: String? = null
    private var status: TextView? = null
    private var connectButton: Button? = null
    private var disconnectButton: Button? = null
    private var lastRunning: Boolean? = null
    private var initialLaunch = true
    private var exportInProgress = false
    private var exportButton: Button? = null
    private var locationReportingSwitch: Switch? = null
    private var gpsStatusView: TextView? = null
    private var gpsStatusSubscription: GpsStatusSubscription? = null
    private var navigationTestTrack: AudioTrack? = null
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

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AirPlayPersistence.loadAppLanguage(newBase).wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = BG; window.navigationBarColor = BG
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            hide(WindowInsetsCompat.Type.statusBars())
        }
        setupError = runCatching { DiPlayBootstrap.ensure(this) }.exceptionOrNull()?.let {
            getString(R.string.setup_error)
        }
        e01NavigationAudioPolicy.apply(
            AirPlayPersistence.loadNavigationAudioDuckingEnabled(this),
        )
        page = savedInstanceState?.getString("page") ?: intent.getStringExtra("page") ?: "home"
        render()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (page != "home") { page = "home"; render() }
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent)
        page = intent.getStringExtra("page") ?: "home"; render()
    }
    override fun onSaveInstanceState(outState: Bundle) { outState.putString("page", page); super.onSaveInstanceState(outState) }
    override fun onConfigurationChanged(newConfig: Configuration) { super.onConfigurationChanged(newConfig); render() }
    override fun onResume() {
        super.onResume(); handler.removeCallbacks(tick); handler.post(tick)
        if (page == "settings") {
            startGpsStatusUpdates()
            GpsStatusMonitor.refresh(this)
        }
        if (initialLaunch) {
            initialLaunch = false
            if (setupError == null && !CarPlayBackgroundSession.hasSession() &&
                DiPlayPreferences.autoConnect(this) && intent.getStringExtra("page") == null) {
                handler.post { connect() }
            }
        }
    }
    override fun onPause() {
        handler.removeCallbacks(tick)
        stopGpsStatusUpdates()
        stopNavigationAudioTest()
        super.onPause()
    }

    private fun render() {
        stopGpsStatusUpdates()
        status = null; connectButton = null; disconnectButton = null; lastRunning = null
        locationReportingSwitch = null
        gpsStatusView = null
        val scroll = ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; clipToPadding = false }
        val content = column().apply { setPadding(dp(32), dp(24), dp(32), dp(32)) }
        scroll.addView(content)
        val header = row().apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_carplay)
            contentDescription = getString(R.string.carplay_content_description)
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        header.addView(label(getString(R.string.app_name), 26, TEXT, true).apply { setPadding(dp(12), 0, 0, 0) }, LinearLayout.LayoutParams(0, dp(56), 1f))
        header.addView(button(getString(if (page == "home") R.string.car_home else R.string.back), false) {
            if (page == "home") startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            else { page = "home"; render() }
        }, LinearLayout.LayoutParams(dp(130), dp(56)))
        content.addView(header)
        content.addView(space(24))
        when (page) {
            "settings" -> settings(content)
            "about" -> about(content)
            else -> home(content)
        }
        setContentView(scroll)
        refreshStatus()
    }

    private fun home(content: LinearLayout) {
        val wide = resources.configuration.screenWidthDp >= 850
        val body = column()
        val left = column()
        left.addView(label(getString(R.string.home_eyebrow), 12, ACCENT, true).apply { letterSpacing = .16f })
        left.addView(label(getString(R.string.home_title), if (wide) 42 else 36, TEXT, true).apply { setPadding(0, dp(12), 0, dp(10)) })
        left.addView(label(getString(R.string.home_description), 19, MUTED))
        val card = card()
        card.addView(label(getString(R.string.wired_carplay), 12, ACCENT, true).apply { letterSpacing = .12f })
        status = label(getString(R.string.status_ready), 24, TEXT, true).apply { setPadding(0, dp(10), 0, dp(16)) }
        card.addView(status)
        connectButton = button(getString(R.string.connect_with_usb), true) {
            if (CarPlayBackgroundSession.hasSession()) openProjection()
            else connect()
        }
        card.addView(connectButton, matchButton())
        card.addView(label(getString(R.string.usb_connection_help), 15, MUTED).apply { setPadding(0, dp(14), 0, 0) })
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

    private fun settings(content: LinearLayout) {
        content.addView(label(getString(R.string.settings_title), 34, TEXT, true))
        content.addView(label(getString(R.string.settings_description), 17, MUTED).apply { setPadding(0, dp(8), 0, dp(24)) })
        section(content, getString(R.string.language_section)) { card ->
            val languages = listOf(AppLanguage.SIMPLIFIED_CHINESE, AppLanguage.ENGLISH)
            choice(
                card,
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
        section(content, getString(R.string.automatic_connection)) { card ->
            toggle(card, getString(R.string.connect_when_open), getString(R.string.connect_when_open_description), DiPlayPreferences.autoConnect(this)) { DiPlayPreferences.saveAutoConnect(this, it) }
            toggle(card, getString(R.string.open_after_car_starts), getString(R.string.open_after_car_starts_description), AirPlayPersistence.loadAutoStartOnBoot(this)) { AirPlayPersistence.saveAutoStartOnBoot(this, it) }
        }
        section(content, getString(R.string.location)) { card ->
            locationSettings(card)
        }
        section(content, getString(R.string.wireless_preparation)) { card ->
            toggle(
                card,
                getString(R.string.airplay_iap_relay),
                getString(R.string.airplay_iap_relay_description),
                AirPlayPersistence.loadAirPlayIapRelayEnabled(this),
            ) { enabled ->
                AirPlayPersistence.saveAirPlayIapRelayEnabled(this, enabled)
            }
        }
        section(content, getString(R.string.navigation_audio)) { card ->
            navigationAudioControl(card)
        }
        section(content, getString(R.string.steering_wheel_controls)) { card ->
            steeringWheelControls(card)
        }
        section(content, getString(R.string.display_and_performance)) { card ->
            iconSizeControl(card)
            choice(card, getString(R.string.resolution), listOf(getString(R.string.resolution_native), getString(R.string.resolution_80), getString(R.string.resolution_60)), listOf(10, 8, 6).indexOf(AirPlayPersistence.loadDisplayScaleTenths(this)).coerceAtLeast(0)) { AirPlayPersistence.saveDisplayScaleTenths(this, listOf(10, 8, 6)[it]) }
            choice(card, getString(R.string.frame_rate), listOf(getString(R.string.frame_rate_30), getString(R.string.frame_rate_60)), if (AirPlayPersistence.loadFps(this) == 60) 1 else 0) { AirPlayPersistence.saveFps(this, if (it == 1) 60 else 30) }
            toggle(card, getString(R.string.efficient_video), getString(R.string.efficient_video_description), AirPlayPersistence.loadHevcEnabled(this)) { AirPlayPersistence.saveHevcEnabled(this, it) }
            toggle(card, getString(R.string.right_hand_drive), getString(R.string.right_hand_drive_description), AirPlayPersistence.loadRightHandDrive(this)) { AirPlayPersistence.saveRightHandDrive(this, it) }
            toggle(card, getString(R.string.full_screen), getString(R.string.full_screen_description), AirPlayPersistence.loadHideTopBar(this) && AirPlayPersistence.loadHideBottomBar(this)) {
                AirPlayPersistence.saveHideTopBar(this, it); AirPlayPersistence.saveHideBottomBar(this, it)
            }
        }
        section(content, getString(R.string.permissions_and_connection_help)) { card ->
            card.addView(label(getString(R.string.permissions_description), 16, MUTED))
            card.addView(button(getString(R.string.app_permissions), false) { openSystem(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }, matchButton(16, 60))
        }
        section(content, getString(R.string.about_and_diagnostics)) { card ->
            card.addView(button(getString(R.string.about_diplay), false) { page = "about"; render() }, matchButton(0, 60))
            exportButton = button(getString(if (exportInProgress) R.string.saving_report else R.string.save_diagnostic_report), false) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) exportDiagnostics()
                else chooseReportDestination()
            }.apply { isEnabled = !exportInProgress }
            card.addView(exportButton, matchButton(10, 60))
            val destination = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                R.string.report_destination_downloads
            } else {
                R.string.report_destination_picker
            }
            card.addView(label(getString(destination), 14, MUTED).apply { setPadding(0, dp(12), 0, 0) })
        }
    }

    private fun about(content: LinearLayout) {
        content.addView(label(getString(R.string.app_name), 40, TEXT, true))
        content.addView(label(getString(R.string.about_tagline), 20, MUTED).apply { setPadding(0, dp(8), 0, dp(24)) })
        section(content, getString(R.string.public_preview_title, version())) { card ->
            card.addView(label(getString(R.string.about_preview_body), 17, TEXT))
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
            isChecked = AirPlayPersistence.loadLocationReportingEnabled(this@DiPlayActivity)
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
        val selectedStream = AirPlayPersistence.loadNavigationAudioStreamType(this)
        choice(
            parent = parent,
            title = getString(R.string.navigation_channel),
            options = streamTypes.map { getString(R.string.navigation_stream_option, it) },
            current = streamTypes.indexOf(selectedStream).coerceAtLeast(0),
            reconnectOnChange = false,
        ) { selectedIndex ->
            AirPlayPersistence.saveNavigationAudioStreamType(
                this,
                streamTypes[selectedIndex],
            )
        }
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
                showSteeringWheelKeySelector(command, mappings) { updated ->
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

    private fun showSteeringWheelKeySelector(
        command: SteeringWheelCommand,
        mappings: SteeringWheelKeyMappings,
        onSave: (SteeringWheelKeyMappings) -> Unit,
    ) {
        val commonKeyCodes = SteeringWheelKeyMappings.commonKeyCodes
        val currentKeyCodes = mappings.keyCodesFor(command)
        val options = buildList {
            add(getString(R.string.steering_wheel_disabled))
            addAll(commonKeyCodes.map(::steeringKeyLabel))
            add(getString(R.string.steering_wheel_custom_key))
        }
        val customOptionIndex = options.lastIndex
        var pendingSelection = when {
            currentKeyCodes.isEmpty() -> 0
            currentKeyCodes.size == 1 && currentKeyCodes.single() in commonKeyCodes ->
                commonKeyCodes.indexOf(currentKeyCodes.single()) + 1
            else -> -1
        }
        AlertDialog.Builder(this)
            .setTitle(steeringWheelCommandLabel(command))
            .setSingleChoiceItems(
                options.toTypedArray(),
                pendingSelection,
            ) { _, index ->
                pendingSelection = index
            }
            .setPositiveButton(R.string.common_save) { _, _ ->
                when (pendingSelection) {
                    -1 -> Unit
                    0 -> onSave(mappings.withKeyCodes(command, emptyList()))
                    customOptionIndex ->
                        showCustomSteeringWheelKeyDialog(command, mappings, onSave)
                    else -> onSave(
                        mappings.withKeyCodes(
                            command,
                            listOf(commonKeyCodes[pendingSelection - 1]),
                        ),
                    )
                }
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    private fun showCustomSteeringWheelKeyDialog(
        command: SteeringWheelCommand,
        mappings: SteeringWheelKeyMappings,
        onSave: (SteeringWheelKeyMappings) -> Unit,
    ) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.steering_wheel_custom_key_hint)
            setSingleLine(true)
            mappings.keyCodesFor(command)
                .singleOrNull()
                ?.takeIf { it !in SteeringWheelKeyMappings.commonKeyCodes }
                ?.let { setText(it.toString()) }
        }
        val container = FrameLayout(this).apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(input, FrameLayout.LayoutParams(-1, dp(64)))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(steeringWheelCommandLabel(command))
            .setView(container)
            .setPositiveButton(R.string.common_save, null)
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val keyCode = input.text.toString().toIntOrNull()
                if (keyCode == null || !SteeringWheelKeyMappings.isValidKeyCode(keyCode)) {
                    input.error = getString(
                        R.string.steering_wheel_custom_key_error,
                        SteeringWheelKeyMappings.MIN_KEY_CODE,
                        SteeringWheelKeyMappings.MAX_KEY_CODE,
                    )
                    return@setOnClickListener
                }
                onSave(mappings.withKeyCodes(command, listOf(keyCode)))
                dialog.dismiss()
            }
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
                SteeringWheelCommand.SIRI -> R.string.steering_wheel_siri
            },
        )

    private fun steeringKeyLabel(keyCode: Int): String {
        val platformName = KeyEvent.keyCodeToString(keyCode)
            .removePrefix("KEYCODE_")
            .replace('_', ' ')
            .takeUnless { it == "UNKNOWN" }
            ?: getString(R.string.steering_wheel_key)
        return getString(R.string.steering_wheel_key_option, platformName, keyCode)
    }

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
                "diplay-navigation-test-audio",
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

    private fun connect() {
        if (setupError != null) { toast(setupError!!); return }
        val preferences = getSharedPreferences("diplay", MODE_PRIVATE)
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
        val service = Intent(this, DiPlaySessionService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(service)
        } else {
            startService(service)
        }
    }

    private fun refreshStatus() {
        val running = CarPlayBackgroundSession.hasSession()
        status?.text = when {
            setupError != null -> getString(R.string.status_setup_attention)
            CarPlayBackgroundSession.active -> getString(R.string.status_carplay_connected)
            running -> getString(R.string.status_connecting_iphone)
            else -> getString(R.string.status_ready)
        }
        if (lastRunning != running) {
            connectButton?.text = getString(if (running) R.string.open_carplay else R.string.connect_with_usb)
            disconnectButton?.visibility = if (running) View.VISIBLE else View.GONE
            disconnectButton?.isEnabled = true
            lastRunning = running
        }
        connectButton?.isEnabled = setupError == null
    }
    private fun reportFileName() = "DiPlay-${SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())}.txt"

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
        val fileName = reportFileName()
        Thread({
            val result = runCatching {
                val report = buildString {
                    appendLine("DiPlay ${version()} · private beta diagnostic report")
                    appendLine("Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
                    appendLine("Head unit: ${Build.MANUFACTURER} ${Build.MODEL}")
                    appendLine("Connection: USB")
                    appendLine("Authentication: local experimental beta identity; no remote fallback")
                    appendLine("Saved video preference (may differ from active session): ${if (AirPlayPersistence.loadHevcEnabled(appContext)) "HEVC" else "H.264"}; ${AirPlayPersistence.loadFps(appContext)} fps")
                    appendLine("Icon and text size: ${com.shilapi.xcertplay.airplay.CarPlayUiScale.label(AirPlayPersistence.loadUiScalePercent(appContext))}")
                    appendLine("Saved resolution preference (may differ from active session): ${AirPlayPersistence.loadDisplayScaleTenths(appContext) * 10}%")
                    appendLine("Navigation audio stream: ${AirPlayPersistence.loadNavigationAudioStreamType(appContext)}")
                    appendLine("AirPlay iAP relay: ${if (AirPlayPersistence.loadAirPlayIapRelayEnabled(appContext)) "enabled (transport only)" else "disabled"}")
                    appendLine("Session: ${if (CarPlayBackgroundSession.active) "active" else if (CarPlayBackgroundSession.hasSession()) "connecting" else "stopped"}")
                    appendLine("Head-unit board: ${Build.BOARD}; hardware: ${Build.HARDWARE}; build: ${Build.DISPLAY}")
                    appendLine()
                    appendLine("--- Last display negotiation (timestamps distinguish it from current settings) ---")
                    appendLine(DisplayDiagnosticSnapshot.report(appContext))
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
                        .setMessage(if (uri == null) "Downloads/DiPlay/$fileName" else getString(R.string.diagnostic_report_saved_selected))
                        .setPositiveButton(R.string.common_done, null).show()
                } else {
                    AlertDialog.Builder(this).setTitle(R.string.diagnostic_report_failed)
                        .setMessage(R.string.diagnostic_report_failed_message)
                        .setPositiveButton(R.string.common_choose_location) { _, _ -> chooseReportDestination() }
                        .setNegativeButton(R.string.common_close, null).show()
                }
            }
        }, "diplay-export").start()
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
        applyButtonStyle(this, primary)
        setPadding(dp(16), 0, dp(16), 0); minHeight = dp(56); stateListAnimator = null
        setOnClickListener { click() }
    }
    private fun applyButtonStyle(button: Button, primary: Boolean) {
        button.setTextColor(if (primary) BG else TEXT)
        button.background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(0x336F9FD9),
            rounded(if (primary) ACCENT else SURFACE, if (primary) ACCENT else BORDER),
            null,
        )
    }
    private fun rounded(color: Int, stroke: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(20).toFloat(); setStroke(dp(1), stroke) }
    private fun matchButton(top: Int = 0, height: Int = 68) = LinearLayout.LayoutParams(-1, dp(height)).apply { topMargin = dp(top) }
    private fun space(height: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(height)) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    companion object {
        private val BG = Color.rgb(12, 17, 27)
        private val SURFACE = Color.rgb(21, 30, 44)
        private val BORDER = Color.rgb(42, 56, 75)
        private val ACCENT = Color.rgb(166, 200, 255)
        private val TEXT = Color.rgb(241, 245, 252)
        private val MUTED = Color.rgb(168, 182, 202)
        private val WARNING = Color.rgb(255, 196, 128)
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
    }
}
