package com.shilapi.xcertplay

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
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
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.androidlink.AndroidLinkController
import com.shilapi.xcertplay.androidlink.AndroidLinkDisplayConfig
import com.shilapi.xcertplay.androidlink.AndroidLinkFailure
import com.shilapi.xcertplay.androidlink.AndroidLinkFailureKind
import com.shilapi.xcertplay.androidlink.AndroidLinkProjectionListener
import com.shilapi.xcertplay.androidlink.AndroidLinkStatus
import com.shilapi.xcertplay.androidlink.AndroidLinkTouchPoint
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier
import com.shilapi.xcertplay.transport.UsbProjectionTarget

private val ANDROID_LINK_FAILURE_WHITESPACE = Regex("\\s+")
private const val ANDROID_LINK_FAILURE_DETAIL_LIMIT = 240

internal fun sanitizeAndroidLinkFailureDetail(detail: String?): String? {
    val normalized = detail
        ?.replace(ANDROID_LINK_FAILURE_WHITESPACE, " ")
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?: return null
    return DiagnosticRedactor.redact(normalized)
        ?.take(ANDROID_LINK_FAILURE_DETAIL_LIMIT)
}

class AndroidLinkHostActivity : ComponentActivity() {
    private var controller: AndroidLinkController? = null
    private var renderer: AndroidLinkMediaRenderer? = null
    private var surface: Surface? = null
    private var status: AndroidLinkStatus = AndroidLinkStatus.IdentifyingDevice
    private var statusPanel: LinearLayout? = null
    private var connectionEyebrowView: TextView? = null
    private var statusTitle: TextView? = null
    private var statusDetail: TextView? = null
    private var connectionModeView: TextView? = null
    private var connectionRecoveryView: TextView? = null
    private var connectionStepViews: List<TextView> = emptyList()
    private var connectionStepIndex = 0
    private var retryButton: Button? = null
    private var sourceWidth = 0
    private var sourceHeight = 0
    private var hideTopBar = true
    private var hideBottomBar = true

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AirPlayPersistence.loadAppLanguage(newBase).wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialDevice = intent.usbDevice() ?: findAttachedAndroidPhone()
        if (!AirPlayPersistence.loadWiredEnabled(this) ||
            !AirPlayPersistence.loadWiredProjectionMode(this)
                .allows(UsbProjectionTarget.ICCOA_CARLINK) ||
            initialDevice == null ||
            !UsbProjectionDeviceClassifier.isAndroidLinkDevice(
                initialDevice.vendorId,
                initialDevice.productId,
            )
        ) {
            finish()
            return
        }
        ProjectionSessionCoordinator.registerIccoa(this)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideTopBar = AirPlayPersistence.loadHideTopBar(this)
        hideBottomBar = AirPlayPersistence.loadHideBottomBar(this)
        applySystemBars()
        setContentView(buildContentView())
        lateinit var mediaRenderer: AndroidLinkMediaRenderer
        mediaRenderer = AndroidLinkMediaRenderer(
            onFirstFrameRendered = { generation ->
                runOnUiThread {
                    if (mediaRenderer.isCurrentSession(generation)) {
                        controller?.notifyFirstFrameRendered()
                    }
                }
            },
            onFailure = { generation, error ->
                runOnUiThread {
                    if (mediaRenderer.isCurrentSession(generation)) {
                        controller?.notifyMediaFailure(error)
                    }
                }
            },
        )
        renderer = mediaRenderer
        surface?.let(mediaRenderer::setSurface)
        val start = {
            if (!isFinishing && !isDestroyed) {
                startController(initialDevice, mediaRenderer)
            }
        }
        if (CarPlayBackgroundSession.hasSession()) {
            CarPlayBackgroundSession.stop(this) { runOnUiThread(start) }
        } else {
            start()
        }
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = returnToHome()
            },
        )
    }

    private fun startController(
        initialDevice: UsbDevice,
        mediaRenderer: AndroidLinkMediaRenderer,
    ) {
        val display = resources.displayMetrics
        val width = (display.widthPixels / 16).coerceAtLeast(1) * 16
        val height = (display.heightPixels / 16).coerceAtLeast(1) * 16
        controller = AndroidLinkController(
            context = this,
            displayConfig = AndroidLinkDisplayConfig(
                width = width,
                height = height,
                densityDpi = display.densityDpi.coerceIn(120, 640),
            ),
            microphoneSupported =
                ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED,
            listener = object : AndroidLinkProjectionListener by mediaRenderer {
                override fun onVideoConfigured(mimeType: String, width: Int, height: Int) {
                    sourceWidth = width
                    sourceHeight = height
                    mediaRenderer.onVideoConfigured(mimeType, width, height)
                }
            },
            reportStatus = ::onStatus,
        ).also { it.start(initialDevice) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val device = intent.usbDevice()
        if (device != null &&
            !UsbProjectionDeviceClassifier.isAndroidLinkDevice(device.vendorId, device.productId)
        ) {
            return
        }
        setIntent(intent)
        controller?.onUsbIntent(intent)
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
        ProjectionSessionCoordinator.unregisterIccoa(this)
        controller?.close()
        controller = null
        renderer?.close()
        renderer = null
        surface?.release()
        surface = null
        connectionEyebrowView = null
        connectionModeView = null
        connectionRecoveryView = null
        connectionStepViews = emptyList()
        super.onDestroy()
    }

    internal fun stopForProtocolSwitch() {
        controller?.close()
        controller = null
        finish()
    }

    private fun buildContentView(): View {
        val root = FrameLayout(this).apply {
            setBackgroundColor(BACKGROUND)
        }
        val texture = TextureView(this).apply {
            contentDescription = getString(R.string.android_link_content_description)
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(
                    texture: SurfaceTexture,
                    width: Int,
                    height: Int,
                ) {
                    surface?.release()
                    surface = Surface(texture)
                    renderer?.setSurface(surface)
                }

                override fun onSurfaceTextureSizeChanged(
                    texture: SurfaceTexture,
                    width: Int,
                    height: Int,
                ) = Unit

                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                    surface?.let { renderer?.setSurface(null) }
                    surface?.release()
                    surface = null
                    return true
                }

                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
            }
            setOnTouchListener(::onProjectionTouch)
        }
        root.addView(
            texture,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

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
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(SURFACE)
            addView(
                ImageView(this@AndroidLinkHostActivity).apply {
                    setImageResource(com.shilapi.xcertplay.shared.R.mipmap.ic_launcher)
                    contentDescription = getString(R.string.app_name)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                },
                LinearLayout.LayoutParams(dp(64), dp(64)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                },
            )
            addView(
                TextView(this@AndroidLinkHostActivity).apply {
                    text = getString(R.string.app_name)
                    textSize = 24f
                    setTextColor(Color.WHITE)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    gravity = Gravity.CENTER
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
                text = getString(R.string.android_link_identifying)
            }.also { statusTitle = it },
        )
        center.addView(
            TextView(this).apply {
                setTextColor(MUTED)
                textSize = 18f
                setPadding(0, dp(8), 0, dp(30))
                setTextIsSelectable(true)
                text = getString(R.string.android_link_keep_connected)
            }.also { statusDetail = it },
        )
        val stepLabels = listOf(
            R.string.android_link_step_device,
            R.string.android_link_step_authentication,
            R.string.android_link_step_identity,
            R.string.android_link_step_projection,
        )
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
                text = getString(R.string.android_link_connection_mode)
                textSize = 24f
                setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(16), 0, dp(4))
            }.also { connectionModeView = it },
        )
        detail.addView(
            TextView(this).apply {
                text = getString(R.string.android_link_recovery_hint)
                textSize = 14f
                setTextColor(MUTED)
                setPadding(0, 0, 0, dp(24))
            }.also { connectionRecoveryView = it },
        )
        retryButton = actionButton(getString(R.string.retry_now), primary = true) {
            controller?.retry()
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
        detail.addView(
            actionButton(getString(R.string.back_to_geekplay), primary = false) {
                returnToHome()
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)),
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
        root.addView(
            panel,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        return root
    }

    private fun onStatus(next: AndroidLinkStatus) {
        status = next
        if (next is AndroidLinkStatus.Running) {
            connectionStepIndex = next.connectionStepIndex()
            statusPanel?.visibility = View.GONE
            applySystemBars()
            return
        }
        if (next !is AndroidLinkStatus.Failed) {
            connectionStepIndex = next.connectionStepIndex()
        }
        applySystemBars()
        statusPanel?.visibility = View.VISIBLE
        val failed = next is AndroidLinkStatus.Failed
        connectionEyebrowView?.text = getString(
            if (failed) R.string.connection_needs_attention else R.string.connection_in_progress,
        )
        connectionEyebrowView?.setTextColor(if (failed) WARNING else ACCENT)
        connectionRecoveryView?.text = getString(
            if (failed) R.string.android_link_retry_hint else R.string.android_link_recovery_hint,
        )
        retryButton?.visibility = if (
            failed && next.error.retryable
        ) {
            View.VISIBLE
        } else {
            View.GONE
        }
        when (next) {
            AndroidLinkStatus.IdentifyingDevice ->
                showStatus(R.string.android_link_identifying, R.string.android_link_keep_connected)
            AndroidLinkStatus.RequestingUsbPermission ->
                showStatus(
                    R.string.android_link_usb_permission,
                    R.string.android_link_usb_permission_detail,
                )
            AndroidLinkStatus.SwitchingUsbMode ->
                showStatus(
                    R.string.android_link_switching_usb,
                    R.string.android_link_keep_connected,
                )
            AndroidLinkStatus.WaitingForAccessory ->
                showStatus(
                    R.string.android_link_waiting_accessory,
                    R.string.android_link_keep_connected,
                )
            AndroidLinkStatus.WaitingForPhoneConfirmation ->
                showStatus(
                    R.string.android_link_waiting_phone,
                    R.string.android_link_waiting_phone_detail,
                )
            AndroidLinkStatus.Authenticating ->
                showStatus(
                    R.string.android_link_authenticating,
                    R.string.android_link_keep_connected,
                )
            AndroidLinkStatus.SendingCertificate ->
                showStatus(
                    R.string.android_link_sending_certificate,
                    R.string.android_link_keep_connected,
                )
            AndroidLinkStatus.PreparingDisplay ->
                showStatus(
                    R.string.android_link_preparing_display,
                    R.string.android_link_keep_connected,
                )
            is AndroidLinkStatus.Failed -> showFailure(next.error)
            AndroidLinkStatus.Running -> Unit
        }
        updateConnectionSteps(failed = failed)
    }

    private fun showStatus(title: Int, detail: Int) {
        statusTitle?.text = getString(title)
        statusDetail?.text = getString(detail)
    }

    private fun showFailure(failure: AndroidLinkFailure) {
        status = AndroidLinkStatus.Failed(failure)
        statusPanel?.visibility = View.VISIBLE
        statusTitle?.text = getString(R.string.android_link_connection_failed)
        statusDetail?.text = failureDescription(failure)
        retryButton?.visibility = if (failure.retryable) View.VISIBLE else View.GONE
    }

    private fun failureDescription(failure: AndroidLinkFailure): String = buildString {
        append(getString(failureText(failure.kind)))
        append("\n\n")
        append(getString(R.string.android_link_error_code, failure.kind.name))
        sanitizeAndroidLinkFailureDetail(failure.detail)?.let { detail ->
            append('\n')
            append(getString(R.string.android_link_error_detail, detail))
        }
    }

    private fun updateConnectionSteps(failed: Boolean) {
        val labels = intArrayOf(
            R.string.android_link_step_device,
            R.string.android_link_step_authentication,
            R.string.android_link_step_identity,
            R.string.android_link_step_projection,
        )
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

    private fun AndroidLinkStatus.connectionStepIndex(): Int = when (this) {
        AndroidLinkStatus.IdentifyingDevice,
        AndroidLinkStatus.RequestingUsbPermission,
        AndroidLinkStatus.SwitchingUsbMode,
        AndroidLinkStatus.WaitingForAccessory -> 0
        AndroidLinkStatus.WaitingForPhoneConfirmation,
        AndroidLinkStatus.Authenticating -> 1
        AndroidLinkStatus.SendingCertificate -> 2
        AndroidLinkStatus.PreparingDisplay,
        AndroidLinkStatus.Running -> 3
        is AndroidLinkStatus.Failed -> connectionStepIndex
    }

    private fun failureText(kind: AndroidLinkFailureKind): Int = when (kind) {
        AndroidLinkFailureKind.USB_PERMISSION_DENIED ->
            R.string.android_link_error_usb_permission
        AndroidLinkFailureKind.AOA_UNSUPPORTED ->
            R.string.android_link_error_aoa_unsupported
        AndroidLinkFailureKind.AOA_SWITCH_FAILED ->
            R.string.android_link_error_aoa_switch
        AndroidLinkFailureKind.PHONE_CONFIRMATION_TIMEOUT ->
            R.string.android_link_error_phone_confirmation
        AndroidLinkFailureKind.AUTHENTICATION_FAILED ->
            R.string.android_link_error_authentication
        AndroidLinkFailureKind.CERTIFICATE_MISSING ->
            R.string.android_link_error_certificate_missing
        AndroidLinkFailureKind.CERTIFICATE_REJECTED ->
            R.string.android_link_error_certificate_rejected
        AndroidLinkFailureKind.RTSP_TIMEOUT ->
            R.string.android_link_error_rtsp
        AndroidLinkFailureKind.DEVICE_DETACHED ->
            R.string.android_link_error_detached
        AndroidLinkFailureKind.USB_IO ->
            R.string.android_link_error_usb_io
        AndroidLinkFailureKind.MEDIA_CHANNEL_START_FAILED ->
            R.string.android_link_error_media_channel
        AndroidLinkFailureKind.INTERNAL ->
            R.string.android_link_error_internal
    }

    private fun onProjectionTouch(view: View, event: MotionEvent): Boolean {
        if (status !is AndroidLinkStatus.Running || view.width <= 0 || view.height <= 0) {
            return false
        }
        val points = ArrayList<AndroidLinkTouchPoint>(event.pointerCount)
        for (index in 0 until event.pointerCount) {
            points += AndroidLinkTouchPoint(
                id = event.getPointerId(index),
                x = event.getX(index).toInt(),
                y = event.getY(index).toInt(),
            )
        }
        controller?.sendTouch(
            action = event.action,
            displayWidth = view.width,
            displayHeight = view.height,
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            pointers = points,
        )
        return true
    }

    private fun actionButton(label: String, primary: Boolean, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 16f
            isAllCaps = false
            setTextColor(if (primary) Color.BLACK else Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(6).toFloat()
                setColor(if (primary) ACCENT else SURFACE)
                setStroke(dp(1), if (primary) ACCENT else BORDER)
            }
            setOnClickListener { action() }
        }

    private fun returnToHome() {
        controller?.close()
        startActivity(
            Intent(this, GeekPlayActivity::class.java)
                .putExtra("page", "settings")
                .putExtra("settings_category", "CONNECTION")
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
        finish()
    }

    private fun applySystemBars() {
        applyProjectionSystemBars(
            window = window,
            hideTopBar = hideTopBar,
            hideBottomBar = hideBottomBar,
            visibleBarColor = BACKGROUND,
        )
    }

    private fun findAttachedAndroidPhone(): UsbDevice? =
        (getSystemService(Context.USB_SERVICE) as? UsbManager)
            ?.deviceList
            ?.values
            ?.firstOrNull {
                UsbProjectionDeviceClassifier.isAndroidLinkDevice(it.vendorId, it.productId)
            }

    private fun Intent.usbDevice(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val BACKGROUND = 0xff0c111b.toInt()
        private const val SURFACE = 0xff171f2c.toInt()
        private const val BORDER = 0xff344054.toInt()
        private const val MUTED = 0xffa4adba.toInt()
        private const val ACCENT = 0xff70d7a4.toInt()
        private const val WARNING = 0xffffc480.toInt()
    }
}
