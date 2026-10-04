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
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.shilapi.xcertplay.androidlink.AndroidLinkController
import com.shilapi.xcertplay.androidlink.AndroidLinkDisplayConfig
import com.shilapi.xcertplay.androidlink.AndroidLinkFailure
import com.shilapi.xcertplay.androidlink.AndroidLinkFailureKind
import com.shilapi.xcertplay.androidlink.AndroidLinkProjectionListener
import com.shilapi.xcertplay.androidlink.AndroidLinkStatus
import com.shilapi.xcertplay.androidlink.AndroidLinkTouchPoint
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier

class AndroidLinkHostActivity : ComponentActivity() {
    private var controller: AndroidLinkController? = null
    private var renderer: AndroidLinkMediaRenderer? = null
    private var surface: Surface? = null
    private var status: AndroidLinkStatus = AndroidLinkStatus.IdentifyingDevice
    private var statusPanel: LinearLayout? = null
    private var statusTitle: TextView? = null
    private var statusDetail: TextView? = null
    private var retryButton: Button? = null
    private var sourceWidth = 0
    private var sourceHeight = 0

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AirPlayPersistence.loadAppLanguage(newBase).wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialDevice = intent.usbDevice() ?: findAttachedAndroidPhone()
        if (initialDevice == null ||
            !UsbProjectionDeviceClassifier.isAndroidLinkDevice(
                initialDevice.vendorId,
                initialDevice.productId,
            )
        ) {
            finish()
            return
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showSystemBars()
        setContentView(buildContentView())
        val mediaRenderer = AndroidLinkMediaRenderer(
            onFirstFrameRendered = {
                runOnUiThread { controller?.notifyFirstFrameRendered() }
            },
            onFailure = { error ->
                runOnUiThread { controller?.notifyMediaFailure(error) }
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
        if (status is AndroidLinkStatus.Running) applyFullscreen()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && status is AndroidLinkStatus.Running) applyFullscreen()
    }

    override fun onDestroy() {
        controller?.close()
        controller = null
        renderer?.close()
        renderer = null
        surface?.release()
        surface = null
        super.onDestroy()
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
            gravity = Gravity.CENTER
            setPadding(dp(36), dp(28), dp(36), dp(28))
        }
        statusPanel = panel
        statusTitle = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 28f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            text = getString(R.string.android_link_identifying)
        }.also {
            panel.addView(
                it,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        statusDetail = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(MUTED)
            textSize = 17f
            setPadding(0, dp(14), 0, 0)
            text = getString(R.string.android_link_keep_connected)
        }.also {
            panel.addView(
                it,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        retryButton = actionButton(getString(R.string.retry_now), primary = true) {
            controller?.retry()
        }.apply {
            visibility = View.GONE
        }.also {
            panel.addView(
                it,
                LinearLayout.LayoutParams(dp(240), dp(56)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(28)
                },
            )
        }
        panel.addView(
            actionButton(getString(R.string.android_link_return_home), primary = false) {
                returnToHome()
            },
            LinearLayout.LayoutParams(dp(240), dp(56)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(12)
            },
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
            statusPanel?.visibility = View.GONE
            applyFullscreen()
            return
        }
        showSystemBars()
        statusPanel?.visibility = View.VISIBLE
        retryButton?.visibility = if (
            next is AndroidLinkStatus.Failed && next.error.retryable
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
    }

    private fun showStatus(title: Int, detail: Int) {
        statusTitle?.text = getString(title)
        statusDetail?.text = getString(detail)
    }

    private fun showFailure(failure: AndroidLinkFailure) {
        status = AndroidLinkStatus.Failed(failure)
        showSystemBars()
        statusPanel?.visibility = View.VISIBLE
        statusTitle?.text = getString(R.string.android_link_connection_failed)
        statusDetail?.text = getString(failureText(failure.kind))
        retryButton?.visibility = if (failure.retryable) View.VISIBLE else View.GONE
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

    private fun applyFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).hide(
            WindowInsetsCompat.Type.systemBars(),
        )
    }

    private fun showSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = BACKGROUND
        window.navigationBarColor = BACKGROUND
        WindowInsetsControllerCompat(window, window.decorView).show(
            WindowInsetsCompat.Type.systemBars(),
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
    }
}
