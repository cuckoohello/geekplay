package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.system.E01GocFirmwareAction
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import com.shilapi.xcertplay.system.E01GocFirmwareStage
import com.shilapi.xcertplay.system.E01GocOperationResult
import com.shilapi.xcertplay.system.E01GocRepairProgress
import com.shilapi.xcertplay.system.E01GocRepairProtocol
import com.shilapi.xcertplay.system.E01GocRepairStage
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver

internal const val EXTRA_E01_GOC_REPAIR_TEST =
    "com.shihab.geekplay.extra.E01_GOC_REPAIR_TEST"
internal const val EXTRA_E01_GOC_REPAIR_START =
    "com.shihab.geekplay.extra.E01_GOC_REPAIR_START"
internal const val EXTRA_E01_GOC_REPAIR_ADDRESS =
    "com.shihab.geekplay.extra.E01_GOC_REPAIR_ADDRESS"
internal const val EXTRA_E01_GOC_REPAIR_NAME =
    "com.shihab.geekplay.extra.E01_GOC_REPAIR_NAME"
internal const val EXTRA_E01_GOC_REPAIR_PROTOCOL =
    "com.shihab.geekplay.extra.E01_GOC_REPAIR_PROTOCOL"

class E01GocRepairActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private var startRequestConsumed = false
    private var operationInFlight = false
    private var validationHostLaunched = false
    private var reconnectScheduled = false
    private var lastProgress: E01GocRepairProgress? = null

    private val refresh = object : Runnable {
        override fun run() {
            driveRepair()
            handler.postDelayed(this, REFRESH_INTERVAL_MILLIS)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AirPlayPersistence.loadAppLanguage(newBase).wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!HeadUnitCapabilityResolver.read(this).gocFirmwareManagement) {
            startActivity(
                Intent(this, GeekPlayActivity::class.java)
                    .putExtra("page", "settings")
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
            finish()
            return
        }
        startRequestConsumed = savedInstanceState?.getBoolean(STATE_START_CONSUMED) ?: false
        showSystemBars()
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val progress = E01GocFirmwareManager.repairProgress(applicationContext)
                    if (progress.stage == E01GocRepairStage.FAILED) {
                        acknowledgeAndReturn()
                    }
                }
            },
        )
        render(E01GocFirmwareManager.repairProgress(applicationContext))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_START_CONSUMED, startRequestConsumed)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        showSystemBars()
        handler.removeCallbacks(refresh)
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private fun driveRepair() {
        var progress = E01GocFirmwareManager.repairProgress(applicationContext)
        if (
            !startRequestConsumed &&
            intent.getBooleanExtra(EXTRA_E01_GOC_REPAIR_START, false)
        ) {
            startRequestConsumed = true
            val address = intent.getStringExtra(EXTRA_E01_GOC_REPAIR_ADDRESS).orEmpty()
            val name = intent.getStringExtra(EXTRA_E01_GOC_REPAIR_NAME).orEmpty()
            val protocol = intent.getStringExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL)
                ?.let { saved ->
                    runCatching { E01GocRepairProtocol.valueOf(saved) }.getOrNull()
                }
                ?: E01GocRepairProtocol.CARPLAY
            startRepair(address, name, protocol)
            return
        }

        if (progress != lastProgress) {
            lastProgress = progress
            render(progress)
        }
        when (progress.stage) {
            E01GocRepairStage.CANDIDATE_READY -> launchCompatibilityTest(progress)
            E01GocRepairStage.HANDING_OFF -> installFirmware()
            E01GocRepairStage.REBOOTING,
            E01GocRepairStage.RECONNECTING -> scheduleReconnect()
            E01GocRepairStage.INSTALLING -> {
                val firmware = E01GocFirmwareManager.firmwareProgress(applicationContext)
                if (
                    progress.reconnectPending &&
                    firmware.action == E01GocFirmwareAction.INSTALL &&
                    firmware.stage == E01GocFirmwareStage.COMPLETED
                ) {
                    scheduleReconnect()
                }
            }
            else -> Unit
        }
    }

    private fun startRepair(
        address: String,
        name: String,
        protocol: E01GocRepairProtocol,
    ) {
        if (operationInFlight) return
        operationInFlight = true
        render(
            E01GocRepairProgress(
                protocol = protocol,
                stage = E01GocRepairStage.PREPARING_TEST,
                detail = "preparing-temporary-test",
                failure = null,
                failedStage = null,
                bluetoothAddress = address,
                bluetoothName = name,
                reconnectPending = false,
            ),
        )
        Thread(
            {
                val result = E01GocFirmwareManager.beginOneClickRepair(
                    applicationContext,
                    address,
                    name,
                    protocol,
                )
                if (result is E01GocOperationResult.Success) {
                    when (protocol) {
                        E01GocRepairProtocol.CARPLAY -> {
                            AirPlayPersistence.saveWirelessBluetoothAddress(
                                applicationContext,
                                address,
                            )
                            AirPlayPersistence.saveWirelessBluetoothName(
                                applicationContext,
                                name,
                            )
                        }
                        E01GocRepairProtocol.CARLIFE -> {
                            AirPlayPersistence.saveWirelessCarLifeBluetoothAddress(
                                applicationContext,
                                address,
                            )
                            AirPlayPersistence.saveWirelessCarLifeBluetoothName(
                                applicationContext,
                                name,
                            )
                        }
                    }
                }
                runOnUiThread {
                    operationInFlight = false
                    driveRepair()
                }
            },
            "geekplay-goc-repair-start",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun launchCompatibilityTest(progress: E01GocRepairProgress) {
        if (validationHostLaunched || operationInFlight) return
        if (progress.bluetoothAddress == null) return
        validationHostLaunched = true
        startActivity(repairHostIntent(progress, validation = true))
    }

    private fun installFirmware() {
        if (operationInFlight) return
        operationInFlight = true
        Thread(
            {
                E01GocFirmwareManager.installOneClickRepair(applicationContext)
                runOnUiThread {
                    operationInFlight = false
                    driveRepair()
                }
            },
            "geekplay-goc-repair-install",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun scheduleReconnect() {
        if (reconnectScheduled) return
        reconnectScheduled = true
        handler.postDelayed(
            {
                val progress =
                    E01GocFirmwareManager.consumePendingRepairReconnect(applicationContext)
                if (progress == null) {
                    reconnectScheduled = false
                    driveRepair()
                    return@postDelayed
                }
                startActivity(repairHostIntent(progress, validation = false))
                finish()
            },
            RECONNECT_DELAY_MILLIS,
        )
    }

    private fun repairHostIntent(
        progress: E01GocRepairProgress,
        validation: Boolean,
    ): Intent {
        val address = requireNotNull(progress.bluetoothAddress)
        val flags = if (validation) {
            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
        } else {
            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return when (progress.protocol) {
            E01GocRepairProtocol.CARPLAY ->
                Intent(this, CarPlayHostActivity::class.java)
                    .putExtra(EXTRA_E01_GOC_REPAIR_TEST, validation)
                    .putExtra(
                        EXTRA_E01_GOC_REPAIR_PROTOCOL,
                        E01GocRepairProtocol.CARPLAY.name,
                    )
                    .putExtra(EXTRA_E01_GOC_REPAIR_ADDRESS, address)
            E01GocRepairProtocol.CARLIFE ->
                CarLifeHostActivity.wirelessDirectRepairIntent(
                    context = this,
                    bluetoothAddress = address,
                    validation = validation,
                )
        }.addFlags(flags)
    }

    private fun acknowledgeAndReturn() {
        E01GocFirmwareManager.acknowledgeOneClickRepair(applicationContext)
        startActivity(
            Intent(this, GeekPlayActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("page", "settings"),
        )
        finish()
    }

    private fun render(progress: E01GocRepairProgress) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(BG)
        }
        val navigation = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(dp(30), dp(28), dp(20), dp(24))
            setBackgroundColor(SURFACE)
            addView(text(getString(R.string.app_name), 23, TEXT, true))
            addView(
                text(
                    getString(
                        R.string.settings_category_carplay,
                    ),
                    17,
                    ACCENT,
                    true,
                ).apply { setPadding(0, dp(28), 0, 0) },
            )
        }
        root.addView(
            navigation,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.20f),
        )

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(48), dp(34), dp(64), dp(34))
        }
        content.addView(text(getString(R.string.goc_repair_title), 30, TEXT, true))
        content.addView(
            text(
                getString(
                    when (progress.protocol) {
                        E01GocRepairProtocol.CARPLAY -> R.string.goc_repair_device
                        E01GocRepairProtocol.CARLIFE -> R.string.goc_repair_android_device
                    },
                    progress.bluetoothName?.ifBlank { null }
                        ?: getString(
                            when (progress.protocol) {
                                E01GocRepairProtocol.CARPLAY -> R.string.unnamed_iphone
                                E01GocRepairProtocol.CARLIFE -> R.string.unnamed_android_phone
                            },
                        ),
                ),
                15,
                MUTED,
            ).apply { setPadding(0, dp(8), 0, dp(24)) },
        )

        val failed = progress.stage == E01GocRepairStage.FAILED
        content.addView(
            text(
                getString(
                    when {
                        failed -> R.string.goc_repair_status_failed
                        progress.stage == E01GocRepairStage.REBOOTING ->
                            R.string.goc_repair_status_rebooting
                        progress.stage == E01GocRepairStage.RECONNECTING ->
                            when (progress.protocol) {
                                E01GocRepairProtocol.CARPLAY ->
                                    R.string.goc_repair_status_reconnecting
                                E01GocRepairProtocol.CARLIFE ->
                                    R.string.goc_repair_status_reconnecting_carlife
                            }
                        else -> R.string.goc_repair_status_running
                    },
                ),
                20,
                if (failed) WARNING else ACCENT,
                true,
            ),
        )

        val visibleStage = progress.failedStage ?: progress.stage
        val currentIndex = repairStepIndex(visibleStage, progress.protocol)
        val completed = if (failed) {
            currentIndex
        } else {
            completedRepairSteps(progress.stage, progress.protocol)
        }
        val labels = repairStepLabels(progress.protocol)
        val steps = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(18), 0, dp(10))
        }
        labels.forEachIndexed { index, label ->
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
            steps.addView(
                text("$marker  ${getString(label)}", 16, color, index <= currentIndex).apply {
                    setPadding(0, dp(9), 0, dp(9))
                },
            )
        }
        content.addView(steps)

        if (failed) {
            content.addView(
                text(getString(R.string.goc_operation_failure_reason), 13, MUTED, true).apply {
                    setPadding(0, dp(10), 0, dp(5))
                },
            )
            content.addView(text(progress.failure.orEmpty(), 15, WARNING))
            content.addView(
                Button(this).apply {
                    text = getString(R.string.goc_repair_confirm_return)
                    isAllCaps = false
                    textSize = 17f
                    setTextColor(BG)
                    backgroundTintList = ColorStateList.valueOf(ACCENT)
                    setOnClickListener { acknowledgeAndReturn() }
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(58),
                ).apply { topMargin = dp(24) },
            )
        } else {
            content.addView(
                text(
                    getString(
                        when (progress.protocol) {
                            E01GocRepairProtocol.CARPLAY ->
                                R.string.goc_repair_power_warning
                            E01GocRepairProtocol.CARLIFE ->
                                R.string.goc_repair_power_warning_carlife
                        },
                    ),
                    14,
                    MUTED,
                ).apply { setPadding(0, dp(12), 0, 0) },
            )
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.80f),
        )
        setContentView(root)
    }

    private fun repairStepLabels(protocol: E01GocRepairProtocol): List<Int> =
        when (protocol) {
            E01GocRepairProtocol.CARPLAY -> listOf(
                R.string.goc_repair_step_prepare,
                R.string.goc_repair_step_mfi,
                R.string.goc_repair_step_spp,
                R.string.goc_repair_step_install,
                R.string.goc_repair_step_reconnect,
            )
            E01GocRepairProtocol.CARLIFE -> listOf(
                R.string.goc_repair_step_prepare,
                R.string.goc_repair_step_spp_carlife,
                R.string.goc_repair_step_install,
                R.string.goc_repair_step_reconnect_carlife,
            )
        }

    private fun repairStepIndex(
        stage: E01GocRepairStage,
        protocol: E01GocRepairProtocol,
    ): Int = if (protocol == E01GocRepairProtocol.CARLIFE) {
        when (stage) {
            E01GocRepairStage.IDLE,
            E01GocRepairStage.PREPARING_TEST -> 0
            E01GocRepairStage.CANDIDATE_READY,
            E01GocRepairStage.MFI_PREPARING,
            E01GocRepairStage.MFI_READY,
            E01GocRepairStage.SPP_CONNECTING -> 1
            E01GocRepairStage.SPP_CONNECTED,
            E01GocRepairStage.HANDING_OFF,
            E01GocRepairStage.INSTALLING -> 2
            E01GocRepairStage.REBOOTING,
            E01GocRepairStage.RECONNECTING,
            E01GocRepairStage.COMPLETED -> 3
            E01GocRepairStage.FAILED -> 0
        }
    } else {
        when (stage) {
            E01GocRepairStage.IDLE,
            E01GocRepairStage.PREPARING_TEST -> 0
            E01GocRepairStage.CANDIDATE_READY,
            E01GocRepairStage.MFI_PREPARING,
            E01GocRepairStage.MFI_READY -> 1
            E01GocRepairStage.SPP_CONNECTING -> 2
            E01GocRepairStage.SPP_CONNECTED,
            E01GocRepairStage.HANDING_OFF,
            E01GocRepairStage.INSTALLING -> 3
            E01GocRepairStage.REBOOTING,
            E01GocRepairStage.RECONNECTING,
            E01GocRepairStage.COMPLETED -> 4
            E01GocRepairStage.FAILED -> 0
        }
    }

    private fun completedRepairSteps(
        stage: E01GocRepairStage,
        protocol: E01GocRepairProtocol,
    ): Int = if (protocol == E01GocRepairProtocol.CARLIFE) {
        when (stage) {
            E01GocRepairStage.IDLE,
            E01GocRepairStage.PREPARING_TEST -> 0
            E01GocRepairStage.CANDIDATE_READY,
            E01GocRepairStage.MFI_PREPARING,
            E01GocRepairStage.MFI_READY,
            E01GocRepairStage.SPP_CONNECTING -> 1
            E01GocRepairStage.SPP_CONNECTED,
            E01GocRepairStage.HANDING_OFF,
            E01GocRepairStage.INSTALLING -> 2
            E01GocRepairStage.REBOOTING,
            E01GocRepairStage.RECONNECTING -> 3
            E01GocRepairStage.COMPLETED -> 4
            E01GocRepairStage.FAILED -> 0
        }
    } else {
        when (stage) {
            E01GocRepairStage.IDLE,
            E01GocRepairStage.PREPARING_TEST -> 0
            E01GocRepairStage.CANDIDATE_READY,
            E01GocRepairStage.MFI_PREPARING,
            E01GocRepairStage.MFI_READY -> 1
            E01GocRepairStage.SPP_CONNECTING -> 2
            E01GocRepairStage.SPP_CONNECTED,
            E01GocRepairStage.HANDING_OFF,
            E01GocRepairStage.INSTALLING -> 3
            E01GocRepairStage.REBOOTING,
            E01GocRepairStage.RECONNECTING -> 4
            E01GocRepairStage.COMPLETED -> 5
            E01GocRepairStage.FAILED -> 0
        }
    }

    private fun text(
        value: String,
        sizeSp: Int,
        color: Int,
        bold: Boolean = false,
    ) = TextView(this).apply {
        text = value
        textSize = sizeSp.toFloat()
        setTextColor(color)
        typeface = Typeface.create(
            "sans-serif",
            if (bold) Typeface.BOLD else Typeface.NORMAL,
        )
    }

    private fun showSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            show(WindowInsetsCompat.Type.statusBars())
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val STATE_START_CONSUMED = "start_consumed"
        const val REFRESH_INTERVAL_MILLIS = 500L
        const val RECONNECT_DELAY_MILLIS = 4_000L
        val BG = Color.rgb(15, 17, 18)
        val SURFACE = Color.rgb(26, 29, 30)
        val ACCENT = Color.rgb(92, 214, 146)
        val TEXT = Color.rgb(239, 242, 240)
        val MUTED = Color.rgb(168, 176, 172)
        val WARNING = Color.rgb(235, 184, 94)
    }
}
