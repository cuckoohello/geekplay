package com.shilapi.xcertplay

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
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
import com.shilapi.xcertplay.carlife.CarLifeConnectionController
import com.shilapi.xcertplay.carlife.CarLifeFailure
import com.shilapi.xcertplay.carlife.CarLifeFailureKind
import com.shilapi.xcertplay.carlife.CarLifeHardKeyMapper
import com.shilapi.xcertplay.carlife.CarLifeStatus
import com.shilapi.xcertplay.carlife.CarLifeTransport
import com.shilapi.xcertplay.carlife.CarLifeUsbTransition
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.network.WirelessBluetoothBackendResolver
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import com.shilapi.xcertplay.system.E01GocRepairProtocol
import com.shilapi.xcertplay.system.E01GocRepairStage
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier
import com.shilapi.xcertplay.transport.UsbProjectionTarget

private val CARLIFE_FAILURE_WHITESPACE = Regex("\\s+")
private const val CARLIFE_FAILURE_DETAIL_LIMIT = 240

internal fun sanitizeCarLifeFailureDetail(detail: String?): String? {
    val normalized = detail
        ?.replace(CARLIFE_FAILURE_WHITESPACE, " ")
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?: return null
    return DiagnosticRedactor.redact(normalized)
        ?.take(CARLIFE_FAILURE_DETAIL_LIMIT)
}

internal fun shouldOfferE01GocRepair(
    transport: CarLifeTransport,
    status: CarLifeStatus,
): Boolean =
    transport == CarLifeTransport.WIFI_DIRECT &&
        status is CarLifeStatus.Failed &&
        status.error.kind == CarLifeFailureKind.GOC_SPP_UNAVAILABLE

class CarLifeHostActivity : ComponentActivity() {
    private val projectionPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    private var controller: CarLifeConnectionController? = null
    private var transport = CarLifeTransport.USB_AOA
    private var status: CarLifeStatus = CarLifeStatus.IdentifyingDevice
    private var projectionContainer: FrameLayout? = null
    private var statusPanel: LinearLayout? = null
    private var gestureOverlay: View? = null
    private var gestureSequenceActive = false
    private var gestureTracking = false
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private var connectionEyebrowView: TextView? = null
    private var statusTitle: TextView? = null
    private var statusDetail: TextView? = null
    private var connectionRecoveryView: TextView? = null
    private var connectionStepViews: List<TextView> = emptyList()
    private var connectionStepIndex = 0
    private var retryButton: Button? = null
    private var gocRepairButton: Button? = null
    private var backButton: Button? = null
    private var gocSppFailureDetected = false
    private var temporaryValidationCompleting = false
    private var hideTopBar = true
    private var hideBottomBar = true
    private val hardKeyMapper = CarLifeHardKeyMapper()
    private val steeringWheelCommandDeduplicator = SteeringWheelCommandDeduplicator()
    private var e01CenterKeyBridge: E01CenterKeyBridge? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AirPlayPersistence.loadAppLanguage(newBase).wrap(newBase))
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        handleProjectionKey(event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        handleProjectionKey(event) || super.onKeyUp(keyCode, event)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        transport = intent.carLifeTransport()
        val initialDevice = if (transport == CarLifeTransport.USB_AOA) {
            intent.usbDevice() ?: findAttachedCarLifePhone()
        } else {
            null
        }
        if (
            !CarLifeBackgroundSession.hasSession() &&
            !acceptsLaunch(transport, initialDevice)
        ) {
            finish()
            return
        }
        if (
            !CarLifeBackgroundSession.acceptsResume(
                intent.getStringExtra(GeekPlaySessionService.EXTRA_REQUEST_ID),
            )
        ) {
            finish()
            return
        }

        ProjectionSessionCoordinator.registerCarLife(this)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideTopBar = AirPlayPersistence.loadHideTopBar(this)
        hideBottomBar = AirPlayPersistence.loadHideBottomBar(this)
        applySystemBars()
        setContentView(buildContentView())
        initializeE01CenterKeyBridge()
        requestProjectionPermissions()

        val start = {
            if (!isFinishing && !isDestroyed) startController(initialDevice)
        }
        if (CarPlayBackgroundSession.hasSession()) {
            CarPlayBackgroundSession.stop(this) { runOnUiThread(start) }
        } else {
            start()
        }
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (!isRepairFlowLocked()) returnToHome()
                }
            },
        )
    }

    override fun onResume() {
        super.onResume()
        if (CarLifeBackgroundSession.isOwner(this)) {
            CarLifeBackgroundSession.projectionForeground = true
        }
        controller?.onResume()
    }

    override fun onPause() {
        controller?.onPause()
        if (CarLifeBackgroundSession.isOwner(this)) {
            CarLifeBackgroundSession.projectionForeground = false
        }
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (isRepairFlowLocked()) return
        val resumeRequestId =
            intent.getStringExtra(GeekPlaySessionService.EXTRA_REQUEST_ID)
        if (
            resumeRequestId != null &&
            CarLifeBackgroundSession.hasSession() &&
            CarLifeBackgroundSession.acceptsResume(resumeRequestId)
        ) {
            setIntent(intent)
            transport = requireNotNull(CarLifeBackgroundSession.request).transport
            startController(null)
            return
        }
        val nextTransport = intent.carLifeTransport()
        if (nextTransport != CarLifeTransport.USB_AOA) {
            if (!acceptsLaunch(nextTransport, null)) return
            setIntent(intent)
            restartController(nextTransport, null)
            return
        }
        val device = intent.usbDevice() ?: return
        if (!acceptsLaunch(nextTransport, device)) return
        if (transport != nextTransport) {
            setIntent(intent)
            restartController(nextTransport, device)
            return
        }
        val mode = AirPlayPersistence.loadEffectiveWiredProjectionMode(this)
        if (
            UsbProjectionDeviceClassifier.classifyAttachment(
                device,
                mode.routingMode(),
                expectedAccessoryTarget = expectedCarLifeAccessoryTarget(),
            ) != UsbProjectionTarget.CARLIFE
        ) {
            return
        }
        setIntent(intent)
        controller?.onUsbAttached(device)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applySystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applySystemBars()
    }

    override fun onDestroy() {
        ProjectionSessionCoordinator.unregisterCarLife(this)
        e01CenterKeyBridge?.stop()
        e01CenterKeyBridge = null
        if (isCarLifeRepairLaunch()) {
            CarLifeBackgroundSession.stop()
        } else {
            CarLifeBackgroundSession.releaseUi(this)
        }
        controller = null
        projectionContainer?.removeAllViews()
        projectionContainer = null
        gestureOverlay = null
        connectionEyebrowView = null
        connectionRecoveryView = null
        connectionStepViews = emptyList()
        gocRepairButton = null
        backButton = null
        super.onDestroy()
    }

    private fun handleProjectionKey(event: KeyEvent): Boolean {
        val mappings = AirPlayPersistence.loadSteeringWheelKeyMappings(this)
        if (
            event.action == KeyEvent.ACTION_DOWN &&
            event.repeatCount == 0 &&
            mappings.bindings[event.keyCode] == SteeringWheelCommand.PLAY_PAUSE
        ) {
            return dispatchPlayPause(source = "activity")
        }
        val protocolKey = hardKeyMapper.protocolKey(
            keyCode = event.keyCode,
            action = event.action,
            repeatCount = event.repeatCount,
            mappings = mappings,
        ) ?: return false
        return controller?.sendHardKey(protocolKey) == true
    }

    private fun initializeE01CenterKeyBridge() {
        val bridge = E01CenterKeyBridge(
            context = this,
            onPlayPause = {
                dispatchPlayPause(source = "e01-popview")
            },
        )
        if (bridge.start()) e01CenterKeyBridge = bridge
    }

    @Synchronized
    private fun dispatchPlayPause(source: String): Boolean {
        if (
            !steeringWheelCommandDeduplicator.shouldDispatch(
                SteeringWheelCommand.PLAY_PAUSE,
                source,
            )
        ) {
            return true
        }
        val sent = controller?.sendHardKey(hardKeyMapper.toggleMedia()) == true
        if (!sent) {
            steeringWheelCommandDeduplicator.reset(SteeringWheelCommand.PLAY_PAUSE)
        }
        return sent
    }

    private fun requestProjectionPermissions() {
        val missing = listOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ).filter { permission ->
            ContextCompat.checkSelfPermission(this, permission) !=
                PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) projectionPermissions.launch(missing.toTypedArray())
    }

    internal fun stopForProtocolSwitch() {
        CarLifeBackgroundSession.stop()
        controller = null
        finish()
    }

    private fun startController(initialDevice: UsbDevice?) {
        controller = CarLifeBackgroundSession.claim(
            context = applicationContext,
            candidate = this,
            requested = CarLifeBackgroundRequest(
                transport = transport,
                sppValidationOnly = isOneClickRepairTest(),
                repairBluetoothAddress = repairBluetoothAddress(),
            ),
            initialDevice = initialDevice,
            reportStatus = ::onStatus,
            onProjectionView = ::showProjectionView,
        )
    }

    private fun restartController(
        nextTransport: CarLifeTransport,
        initialDevice: UsbDevice?,
    ) {
        CarLifeBackgroundSession.stop()
        controller = null
        transport = nextTransport
        status = initialStatus()
        connectionStepIndex = 0
        setContentView(buildContentView())
        startController(initialDevice)
    }

    private fun showProjectionView(view: View?) {
        val container = projectionContainer ?: return
        container.removeAllViews()
        if (view != null) {
            (view.parent as? ViewGroup)?.removeView(view)
            view.contentDescription = getString(R.string.carlife_content_description)
            container.addView(
                view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER,
                ),
            )
            if (hasWindowFocus()) controller?.onResume()
        }
    }

    private fun buildContentView(): View {
        val root = FrameLayout(this).apply {
            setBackgroundColor(BACKGROUND)
        }
        projectionContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }.also {
            root.addView(
                it,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        gestureOverlay = View(this).apply {
            isClickable = true
            setOnTouchListener { view, event -> onHostTouch(view, event) }
        }.also {
            root.addView(
                it,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BACKGROUND)
            isClickable = true
        }
        statusPanel = panel
        val columns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val routeColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(24), dp(12), dp(24))
            setBackgroundColor(SURFACE)
            addView(
                ImageView(this@CarLifeHostActivity).apply {
                    setImageResource(com.shilapi.xcertplay.shared.R.mipmap.ic_launcher)
                    contentDescription = getString(R.string.app_name)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                },
                LinearLayout.LayoutParams(dp(64), dp(64)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                },
            )
            addView(
                TextView(this@CarLifeHostActivity).apply {
                    text = getString(R.string.app_name)
                    textSize = 20f
                    setTextColor(Color.WHITE)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setSingleLine(true)
                    setPadding(0, dp(12), 0, 0)
                },
            )
        }

        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(40), dp(24), dp(40), dp(24))
        }
        center.addView(
            TextView(this).apply {
                text = getString(R.string.connection_in_progress)
                textSize = 15f
                setTextColor(ACCENT)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }.also { connectionEyebrowView = it },
        )
        center.addView(
            TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 34f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(8), 0, 0)
                text = getString(initialStatusTitle())
            }.also { statusTitle = it },
        )
        center.addView(
            TextView(this).apply {
                setTextColor(MUTED)
                textSize = 18f
                setPadding(0, dp(8), 0, dp(30))
                setTextIsSelectable(true)
                text = getString(connectionInstruction())
            }.also { statusDetail = it },
        )
        val stepLabels = connectionStepLabels()
        val steps = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        connectionStepViews = stepLabels.mapIndexed { index, label ->
            TextView(this).apply {
                text = "${if (index == 0) "●" else "○"}  ${getString(label)}"
                textSize = 14f
                setTextColor(if (index == 0) ACCENT else MUTED)
                gravity = Gravity.CENTER
                setSingleLine(true)
                setPadding(dp(2), dp(10), dp(2), dp(10))
                steps.addView(
                    this,
                    LinearLayout.LayoutParams(0, dp(52), 1f),
                )
            }
        }
        center.addView(steps)

        val detail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(24), dp(28), dp(24))
            setBackgroundColor(SURFACE)
        }
        detail.addView(
            TextView(this).apply {
                text = getString(R.string.current_connection)
                textSize = 18f
                setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            },
        )
        detail.addView(
            TextView(this).apply {
                text = getString(connectionModeLabel())
                textSize = 24f
                setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(16), 0, dp(4))
            },
        )
        detail.addView(
            TextView(this).apply {
                text = getString(R.string.carlife_recovery_hint)
                textSize = 14f
                setTextColor(MUTED)
                setPadding(0, 0, 0, dp(24))
            }.also { connectionRecoveryView = it },
        )
        retryButton = actionButton(getString(R.string.retry_now), primary = true) {
            CarLifeBackgroundSession.retryNow()
        }.apply {
            visibility = View.GONE
        }.also {
            detail.addView(
                it,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)).apply {
                    bottomMargin = dp(10)
                },
            )
        }
        gocRepairButton = actionButton(
            getString(R.string.open_goc_firmware_management),
            primary = false,
        ) {
            openGocRepair()
        }.apply {
            visibility = View.GONE
        }.also {
            detail.addView(
                it,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)).apply {
                    bottomMargin = dp(10)
                },
            )
        }
        backButton = actionButton(getString(R.string.back_to_geekplay), primary = false) {
                returnToHome()
            }.apply {
                visibility = if (isRepairFlowLocked()) View.GONE else View.VISIBLE
            }.also {
                detail.addView(
                    it,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)),
                )
            }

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
        root.addView(
            panel,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        return root
    }

    private fun onStatus(next: CarLifeStatus) {
        status = next
        val repairTest = isOneClickRepairTest()
        if (repairTest) {
            val validated = E01GocFirmwareManager.recordTemporaryCarLifeStatus(this, next)
            if (validated) {
                completeTemporarySppValidation()
                return
            }
            if (next is CarLifeStatus.SppConnected) {
                val repair = E01GocFirmwareManager.repairProgress(applicationContext)
                when {
                    repair.protocol == E01GocRepairProtocol.CARLIFE &&
                        repair.stage == E01GocRepairStage.SPP_CONNECTED ->
                        completeTemporarySppValidation()
                    repair.protocol == E01GocRepairProtocol.CARLIFE &&
                        repair.stage in setOf(
                            E01GocRepairStage.HANDING_OFF,
                            E01GocRepairStage.INSTALLING,
                            E01GocRepairStage.REBOOTING,
                            E01GocRepairStage.RECONNECTING,
                        ) -> showGocRepairAndFinish()
                    else -> failTemporarySppValidation("temporary-validation-state-lost")
                }
                return
            }
            if (next is CarLifeStatus.Failed) {
                failTemporarySppValidation(
                    next.error.detail ?: next.error.kind.name,
                )
                return
            }
        }
        if (
            next is CarLifeStatus.Failed &&
            failCarLifeRepairReconnect(next.error.detail ?: next.error.kind.name)
        ) {
            return
        }
        gocSppFailureDetected =
            HeadUnitCapabilityResolver.read(this).gocFirmwareManagement &&
                !repairTest &&
                shouldOfferE01GocRepair(transport, next)
        gocRepairButton?.visibility =
            if (gocSppFailureDetected) View.VISIBLE else View.GONE
        styleActionButton(retryButton, primary = !gocSppFailureDetected)
        styleActionButton(gocRepairButton, primary = gocSppFailureDetected)
        if (next is CarLifeStatus.Running) {
            WirelessCarLifeDeviceRegistry.recordSuccessfulSession(
                context = applicationContext,
                transport = transport,
                bluetoothAddressOverride = repairBluetoothAddress(),
            )
            if (shouldCompleteCarLifeRepair()) {
                E01GocFirmwareManager.markOneClickRepairCompleted(
                    applicationContext,
                    E01GocRepairProtocol.CARLIFE,
                    requireNotNull(repairBluetoothAddress()),
                )
            }
            connectionStepIndex = next.connectionStepIndex()
            statusPanel?.visibility = View.GONE
            applySystemBars()
            return
        }
        if (next !is CarLifeStatus.Failed) {
            connectionStepIndex = next.connectionStepIndex()
        }
        applySystemBars()
        statusPanel?.visibility = View.VISIBLE
        val failed = next is CarLifeStatus.Failed
        connectionEyebrowView?.text = getString(
            if (failed) R.string.connection_needs_attention else R.string.connection_in_progress,
        )
        connectionEyebrowView?.setTextColor(if (failed) WARNING else ACCENT)
        connectionRecoveryView?.text = getString(
            when {
                failed && CarLifeBackgroundSession.isRetryScheduled() ->
                    R.string.connection_retry_scheduled
                failed -> R.string.carlife_retry_hint
                else -> R.string.carlife_recovery_hint
            },
        )
        retryButton?.visibility =
            if (failed && next.error.retryable) View.VISIBLE else View.GONE
        when (next) {
            CarLifeStatus.IdentifyingDevice ->
                showStatus(R.string.carlife_identifying, connectionInstruction())
            CarLifeStatus.PreparingHotspot ->
                showStatus(
                    wirelessPreparingTitle(),
                    wirelessPreparingDetail(),
                )
            CarLifeStatus.StartingProtocol ->
                showStatus(R.string.carlife_starting_protocol, connectionInstruction())
            CarLifeStatus.WaitingForWirelessPhone ->
                showStatus(
                    R.string.wireless_carlife_waiting_phone,
                    wirelessWaitingDetail(),
                )
            CarLifeStatus.WaitingForWirelessSpp ->
                showStatus(
                    R.string.wireless_carlife_waiting_spp,
                    R.string.wireless_carlife_waiting_spp_detail,
                )
            CarLifeStatus.SppConnected ->
                showStatus(
                    R.string.wireless_carlife_spp_connected,
                    R.string.wireless_carlife_spp_connected_detail,
                )
            CarLifeStatus.RequestingUsbPermission ->
                showStatus(
                    R.string.carlife_usb_permission,
                    R.string.carlife_usb_permission_detail,
                )
            CarLifeStatus.SwitchingUsbMode ->
                showStatus(R.string.carlife_switching_usb, R.string.carlife_phone_prompt_detail)
            is CarLifeStatus.NegotiatingProtocol -> {
                statusTitle?.text = getString(
                    R.string.carlife_negotiating,
                    next.progressPercent,
                )
                statusDetail?.text = getString(phonePromptDetail())
            }
            CarLifeStatus.Authenticating ->
                showStatus(R.string.carlife_authenticating, connectionInstruction())
            CarLifeStatus.PreparingDisplay ->
                showStatus(R.string.carlife_preparing_display, connectionInstruction())
            is CarLifeStatus.Failed -> showFailure(next.error)
            CarLifeStatus.Running -> Unit
        }
        updateConnectionSteps(failed)
    }

    private fun showStatus(title: Int, detail: Int) {
        statusTitle?.text = getString(title)
        statusDetail?.text = getString(detail)
    }

    private fun showFailure(failure: CarLifeFailure) {
        statusPanel?.visibility = View.VISIBLE
        statusTitle?.text = getString(R.string.carlife_connection_failed)
        statusDetail?.text = failureDescription(failure)
        retryButton?.visibility = if (failure.retryable) View.VISIBLE else View.GONE
    }

    private fun failureDescription(failure: CarLifeFailure): String = buildString {
        append(getString(failureText(failure.kind)))
        append("\n\n")
        append(getString(R.string.carlife_error_code, failure.code))
        sanitizeCarLifeFailureDetail(failure.detail)?.let { detail ->
            append('\n')
            append(getString(R.string.carlife_error_detail, detail))
        }
    }

    private fun updateConnectionSteps(failed: Boolean) {
        val labels = connectionStepLabels()
        connectionStepViews.forEachIndexed { index, view ->
            val prefix = when {
                failed && index == connectionStepIndex -> "!"
                index < connectionStepIndex -> "✓"
                index == connectionStepIndex -> "●"
                else -> "○"
            }
            view.text = "$prefix  ${getString(labels[index])}"
            view.setTextColor(
                when {
                    failed && index == connectionStepIndex -> WARNING
                    index <= connectionStepIndex -> ACCENT
                    else -> MUTED
                },
            )
        }
    }

    private fun CarLifeStatus.connectionStepIndex(): Int = when (this) {
        CarLifeStatus.IdentifyingDevice,
        CarLifeStatus.PreparingHotspot,
        CarLifeStatus.StartingProtocol,
        CarLifeStatus.WaitingForWirelessPhone,
        CarLifeStatus.RequestingUsbPermission,
        CarLifeStatus.SwitchingUsbMode -> 0
        CarLifeStatus.WaitingForWirelessSpp,
        CarLifeStatus.SppConnected,
        is CarLifeStatus.NegotiatingProtocol -> 1
        CarLifeStatus.Authenticating -> 2
        CarLifeStatus.PreparingDisplay,
        CarLifeStatus.Running -> 3
        is CarLifeStatus.Failed -> connectionStepIndex
    }

    private fun failureText(kind: CarLifeFailureKind): Int = when (kind) {
        CarLifeFailureKind.PROTOCOL_INITIALIZATION ->
            R.string.carlife_error_protocol_initialization
        CarLifeFailureKind.USB_PERMISSION_DENIED -> R.string.carlife_error_usb_permission
        CarLifeFailureKind.AOA_UNSUPPORTED -> R.string.carlife_error_aoa_unsupported
        CarLifeFailureKind.AOA_SWITCH_TIMEOUT -> R.string.carlife_error_aoa_switch
        CarLifeFailureKind.HOTSPOT_UNAVAILABLE -> wirelessNetworkUnavailableText()
        CarLifeFailureKind.WIRELESS_PROTOCOL_UNSUPPORTED ->
            R.string.wireless_carlife_error_protocol_unavailable
        CarLifeFailureKind.PROTOCOL_TIMEOUT -> R.string.carlife_error_protocol
        CarLifeFailureKind.VERSION_UNSUPPORTED -> R.string.carlife_error_version
        CarLifeFailureKind.AUTHENTICATION_FAILED -> R.string.carlife_error_authentication
        CarLifeFailureKind.PHONE_UNSUPPORTED -> R.string.carlife_error_phone_unsupported
        CarLifeFailureKind.SCREEN_PERMISSION_REQUIRED -> R.string.carlife_error_screen_permission
        CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT -> wirelessDiscoveryText()
        CarLifeFailureKind.WIRELESS_BLUETOOTH_NOT_CONNECTED ->
            R.string.wireless_carlife_error_bluetooth_not_connected
        CarLifeFailureKind.GOC_SPP_UNAVAILABLE ->
            R.string.wireless_carlife_error_goc_spp
        CarLifeFailureKind.BLUETOOTH_SPP_UNAVAILABLE ->
            R.string.wireless_carlife_error_android_spp
        CarLifeFailureKind.MICROPHONE_PERMISSION_REQUIRED ->
            R.string.carlife_error_microphone_permission
        CarLifeFailureKind.DEVICE_DETACHED -> R.string.carlife_error_detached
        CarLifeFailureKind.HEARTBEAT_TIMEOUT -> R.string.carlife_error_heartbeat
        CarLifeFailureKind.NETWORK_DISCONNECTED -> wirelessDisconnectedText()
        CarLifeFailureKind.MEDIA_START_FAILED -> R.string.carlife_error_media
        CarLifeFailureKind.INTERNAL -> R.string.carlife_error_internal
    }

    private fun actionButton(label: String, primary: Boolean, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 16f
            isAllCaps = false
            styleActionButton(this, primary)
            setOnClickListener { action() }
        }

    private fun styleActionButton(button: Button?, primary: Boolean) {
        button ?: return
        button.setTextColor(if (primary) Color.BLACK else Color.WHITE)
        button.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(6).toFloat()
            setColor(if (primary) ACCENT else SURFACE)
            setStroke(dp(1), if (primary) ACCENT else BORDER)
        }
    }

    private fun openGocRepair() {
        if (!gocSppFailureDetected) return
        val address = AirPlayPersistence.loadWirelessCarLifeBluetoothAddress(this)
        val name = AirPlayPersistence.loadWirelessCarLifeBluetoothName(this)
        CarLifeBackgroundSession.stop()
        controller = null
        startActivity(
            Intent(this, E01GocRepairActivity::class.java)
                .putExtra(EXTRA_E01_GOC_REPAIR_START, true)
                .putExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL, E01GocRepairProtocol.CARLIFE.name)
                .putExtra(EXTRA_E01_GOC_REPAIR_ADDRESS, address)
                .putExtra(EXTRA_E01_GOC_REPAIR_NAME, name),
        )
        finish()
    }

    private fun completeTemporarySppValidation() {
        if (temporaryValidationCompleting) return
        temporaryValidationCompleting = true
        CarLifeBackgroundSession.stop()
        controller = null
        Thread(
            {
                E01GocFirmwareManager.requestOneClickRepairHandoff(applicationContext)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    showGocRepairAndFinish()
                }
            },
            "geekplay-carlife-repair-handoff",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun failTemporarySppValidation(detail: String) {
        if (temporaryValidationCompleting) return
        temporaryValidationCompleting = true
        CarLifeBackgroundSession.stop()
        controller = null
        Thread(
            {
                E01GocFirmwareManager.abortOneClickRepair(applicationContext, detail)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    showGocRepairAndFinish()
                }
            },
            "geekplay-carlife-repair-abort",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun returnToHome() {
        if (isRepairFlowLocked()) return
        startActivity(
            Intent(this, GeekPlayActivity::class.java)
                .putExtra("page", "settings")
                .putExtra("settings_category", "CONNECTION")
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
        CarLifeBackgroundSession.projectionForeground = false
        finish()
    }

    private fun showGocRepairAndFinish() {
        startActivity(
            Intent(this, E01GocRepairActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
        finish()
    }

    private fun shouldCompleteCarLifeRepair(): Boolean {
        if (
            transport != CarLifeTransport.WIFI_DIRECT ||
            isOneClickRepairTest() ||
            !isCarLifeRepairLaunch()
        ) {
            return false
        }
        val repair = E01GocFirmwareManager.repairProgress(applicationContext)
        return repair.protocol == E01GocRepairProtocol.CARLIFE &&
            repair.stage == E01GocRepairStage.RECONNECTING &&
            repair.bluetoothAddress.equals(repairBluetoothAddress(), ignoreCase = true)
    }

    private fun failCarLifeRepairReconnect(detail: String): Boolean {
        if (
            transport != CarLifeTransport.WIFI_DIRECT ||
            isOneClickRepairTest() ||
            !isCarLifeRepairLaunch()
        ) {
            return false
        }
        val address = repairBluetoothAddress() ?: return false
        val failed = E01GocFirmwareManager.markOneClickRepairReconnectFailed(
            applicationContext,
            E01GocRepairProtocol.CARLIFE,
            address,
            detail,
        )
        if (!failed) return false
        CarLifeBackgroundSession.stop()
        controller = null
        showGocRepairAndFinish()
        return true
    }

    private fun isRepairFlowLocked(): Boolean =
        isCarLifeRepairLaunch() &&
            E01GocFirmwareManager.repairProgress(applicationContext).inProgress

    private fun applySystemBars() {
        applyProjectionSystemBars(
            window = window,
            hideTopBar = hideTopBar,
            hideBottomBar = hideBottomBar,
            visibleBarColor = BACKGROUND,
        )
    }

    private fun acceptsLaunch(
        requestedTransport: CarLifeTransport,
        device: UsbDevice?,
    ): Boolean = when (requestedTransport) {
        CarLifeTransport.WIFI_HOTSPOT ->
            acceptsWirelessLaunch(WirelessHotspotMode.HEAD_UNIT_HOTSPOT)
        CarLifeTransport.WIFI_DIRECT ->
            (
                isCarLifeRepairLaunch() ||
                    (
                        acceptsWirelessLaunch(WirelessHotspotMode.WIFI_P2P) &&
                            WirelessBluetoothBackendResolver.isAvailable(this)
                        )
                )
        CarLifeTransport.USB_AOA -> {
            val mode = AirPlayPersistence.loadEffectiveWiredProjectionMode(this)
            AirPlayPersistence.loadWiredEnabled(this) &&
                mode.allows(UsbProjectionTarget.CARLIFE) &&
                device != null &&
                UsbProjectionDeviceClassifier.classifyAttachment(
                    device,
                    mode.routingMode(),
                    expectedAccessoryTarget = expectedCarLifeAccessoryTarget(),
                ) == UsbProjectionTarget.CARLIFE
        }
    }

    private fun acceptsWirelessLaunch(mode: WirelessHotspotMode): Boolean =
        AirPlayPersistence.loadWirelessEnabled(this) &&
            AirPlayPersistence.loadEffectiveWirelessProjectionMode(this) ==
            WirelessProjectionMode.CARLIFE &&
            AirPlayPersistence.loadWirelessCarLifeNetworkMode(this) == mode

    private fun initialStatus(): CarLifeStatus =
        if (transport != CarLifeTransport.USB_AOA) {
            CarLifeStatus.PreparingHotspot
        } else {
            CarLifeStatus.IdentifyingDevice
        }

    private fun initialStatusTitle(): Int = when (transport) {
        CarLifeTransport.WIFI_HOTSPOT -> R.string.wireless_carlife_hotspot_preparing
        CarLifeTransport.WIFI_DIRECT -> R.string.wireless_carlife_p2p_preparing
        CarLifeTransport.USB_AOA -> R.string.carlife_identifying
    }

    private fun connectionModeLabel(): Int = when (transport) {
        CarLifeTransport.WIFI_HOTSPOT ->
            R.string.wireless_carlife_hotspot_connection_mode
        CarLifeTransport.WIFI_DIRECT ->
            R.string.wireless_carlife_p2p_connection_mode
        CarLifeTransport.USB_AOA -> R.string.carlife_connection_mode
    }

    private fun connectionInstruction(): Int = when (transport) {
        CarLifeTransport.WIFI_HOTSPOT -> R.string.wireless_carlife_hotspot_keep_connected
        CarLifeTransport.WIFI_DIRECT -> R.string.wireless_carlife_p2p_keep_connected
        CarLifeTransport.USB_AOA -> R.string.carlife_keep_connected
    }

    private fun phonePromptDetail(): Int = when (transport) {
        CarLifeTransport.WIFI_HOTSPOT ->
            R.string.wireless_carlife_hotspot_phone_prompt_detail
        CarLifeTransport.WIFI_DIRECT ->
            R.string.wireless_carlife_p2p_phone_prompt_detail
        CarLifeTransport.USB_AOA -> R.string.carlife_phone_prompt_detail
    }

    private fun wirelessPreparingTitle(): Int = when (transport) {
        CarLifeTransport.WIFI_HOTSPOT -> R.string.wireless_carlife_hotspot_preparing
        CarLifeTransport.WIFI_DIRECT -> R.string.wireless_carlife_p2p_preparing
        CarLifeTransport.USB_AOA -> R.string.carlife_identifying
    }

    private fun wirelessPreparingDetail(): Int = when (transport) {
        CarLifeTransport.WIFI_HOTSPOT ->
            R.string.wireless_carlife_hotspot_preparing_detail
        CarLifeTransport.WIFI_DIRECT -> R.string.wireless_carlife_p2p_preparing_detail
        CarLifeTransport.USB_AOA -> R.string.carlife_phone_prompt_detail
    }

    private fun wirelessWaitingDetail(): Int = when (transport) {
        CarLifeTransport.WIFI_HOTSPOT -> R.string.wireless_carlife_hotspot_waiting_detail
        CarLifeTransport.WIFI_DIRECT -> R.string.wireless_carlife_p2p_waiting_detail
        CarLifeTransport.USB_AOA -> R.string.carlife_phone_prompt_detail
    }

    private fun wirelessNetworkUnavailableText(): Int = when (transport) {
        CarLifeTransport.WIFI_HOTSPOT -> R.string.wireless_carlife_hotspot_error_network
        CarLifeTransport.WIFI_DIRECT -> R.string.wireless_carlife_p2p_error_network
        CarLifeTransport.USB_AOA -> R.string.carlife_error_internal
    }

    private fun wirelessDiscoveryText(): Int = when (transport) {
        CarLifeTransport.WIFI_HOTSPOT -> R.string.wireless_carlife_hotspot_error_discovery
        CarLifeTransport.WIFI_DIRECT -> R.string.wireless_carlife_p2p_error_discovery
        CarLifeTransport.USB_AOA -> R.string.carlife_error_protocol
    }

    private fun wirelessDisconnectedText(): Int = when (transport) {
        CarLifeTransport.WIFI_HOTSPOT ->
            R.string.wireless_carlife_hotspot_error_disconnected
        CarLifeTransport.WIFI_DIRECT -> R.string.wireless_carlife_p2p_error_disconnected
        CarLifeTransport.USB_AOA -> R.string.carlife_error_detached
    }

    private fun connectionStepLabels(): IntArray =
        intArrayOf(
            if (transport != CarLifeTransport.USB_AOA) {
                R.string.wireless_carlife_step_network
            } else {
                R.string.carlife_step_device
            },
            R.string.carlife_step_protocol,
            R.string.carlife_step_authentication,
            R.string.carlife_step_projection,
        )

    private fun findAttachedCarLifePhone(): UsbDevice? {
        val mode = AirPlayPersistence.loadEffectiveWiredProjectionMode(this)
        return (getSystemService(Context.USB_SERVICE) as? UsbManager)
            ?.deviceList
            ?.values
            ?.firstOrNull {
                UsbProjectionDeviceClassifier.classifyAttachment(
                    it,
                    mode.routingMode(),
                    expectedAccessoryTarget = expectedCarLifeAccessoryTarget(),
                ) == UsbProjectionTarget.CARLIFE
            }
    }

    private fun expectedCarLifeAccessoryTarget(): UsbProjectionTarget =
        if (CarLifeUsbTransition.isExpected(this)) {
            UsbProjectionTarget.CARLIFE
        } else {
            UsbProjectionTarget.NONE
        }

    private fun isOneClickRepairTest(): Boolean =
        isCarLifeRepairLaunch() &&
            intent.getBooleanExtra(EXTRA_E01_GOC_REPAIR_TEST, false)

    private fun isCarLifeRepairLaunch(): Boolean =
        intent.getStringExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL) ==
            E01GocRepairProtocol.CARLIFE.name &&
            !intent.getStringExtra(EXTRA_E01_GOC_REPAIR_ADDRESS).isNullOrBlank()

    private fun repairBluetoothAddress(): String? =
        intent.getStringExtra(EXTRA_E01_GOC_REPAIR_ADDRESS)
            ?.takeIf { isCarLifeRepairLaunch() }

    private fun Intent.usbDevice(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }

    private fun Intent.carLifeTransport(): CarLifeTransport =
        CarLifeTransport.fromIntentValue(getStringExtra(EXTRA_TRANSPORT))

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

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
                    return true
                }
            }
        }
        if (!gestureSequenceActive) return false
        if (!gestureTracking || event.pointerCount != THREE_FINGER_COUNT) {
            when (event.actionMasked) {
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    gestureSequenceActive = false
                    gestureTracking = false
                }
                MotionEvent.ACTION_POINTER_UP -> gestureTracking = false
            }
            return true
        }
        if (event.actionMasked == MotionEvent.ACTION_MOVE) {
            val deltaX = kotlin.math.abs(pointerCentroid(event, horizontal = true) - gestureStartX)
            val deltaY = pointerCentroid(event, horizontal = false) - gestureStartY
            if (
                deltaY >= dp(THREE_FINGER_SWIPE_DISTANCE_DP) &&
                deltaY >= deltaX * THREE_FINGER_SWIPE_DIRECTION_RATIO
            ) {
                gestureSequenceActive = false
                gestureTracking = false
                returnToHome()
                return true
            }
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

    companion object {
        private const val EXTRA_TRANSPORT =
            "com.shilapi.xcertplay.extra.CARLIFE_TRANSPORT"
        private const val THREE_FINGER_COUNT = 3
        private const val THREE_FINGER_SWIPE_DISTANCE_DP = 72
        private const val THREE_FINGER_SWIPE_DIRECTION_RATIO = 1.2f

        internal fun wirelessHotspotIntent(context: Context): Intent =
            Intent(context, CarLifeHostActivity::class.java)
                .putExtra(EXTRA_TRANSPORT, CarLifeTransport.WIFI_HOTSPOT.intentValue)

        internal fun wirelessDirectIntent(context: Context): Intent =
            Intent(context, CarLifeHostActivity::class.java)
                .putExtra(EXTRA_TRANSPORT, CarLifeTransport.WIFI_DIRECT.intentValue)

        internal fun wirelessDirectRepairIntent(
            context: Context,
            bluetoothAddress: String,
            validation: Boolean,
        ): Intent =
            wirelessDirectIntent(context)
                .putExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL, E01GocRepairProtocol.CARLIFE.name)
                .putExtra(EXTRA_E01_GOC_REPAIR_ADDRESS, bluetoothAddress)
                .putExtra(EXTRA_E01_GOC_REPAIR_TEST, validation)

        private val BACKGROUND = GeekPlayTheme.BACKGROUND
        private val SURFACE = GeekPlayTheme.SURFACE
        private val BORDER = GeekPlayTheme.BORDER
        private val MUTED = GeekPlayTheme.MUTED
        private val ACCENT = GeekPlayTheme.ACCENT
        private val WARNING = GeekPlayTheme.WARNING
    }
}
