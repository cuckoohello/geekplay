package com.geekplay.ui.host

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.graphics.drawable.DrawableCompat
import java.io.Closeable
import kotlin.math.max
import kotlin.math.roundToInt

data class HostUiCallbacks(
    val onTouch: (View, MotionEvent) -> Boolean,
    val onOpenSettings: () -> Unit,
    val onRetryConnection: () -> Unit,
    val onLayoutSizeChanged: (width: Int, height: Int) -> Unit,
    val commands: HostCommandCallbacks,
)

enum class HostVideoOutput {
    TEXTURE,
    DIRECT_SURFACE,
}

interface HostVideoSurfaceListener {
    fun onSurfaceAvailable(surface: Surface, width: Int, height: Int)
    fun onSurfaceSizeChanged(width: Int, height: Int)
    fun onSurfaceDestroyed(surface: Surface)
}

data class HostVideoGeometry(
    val canvasWidth: Int,
    val canvasHeight: Int,
    val areaLeft: Int,
    val areaTop: Int,
    val areaWidth: Int,
    val areaHeight: Int,
    val scaleMode: HostVideoScaleMode = HostVideoScaleMode.COVER,
) {
    init {
        require(canvasWidth > 0 && canvasHeight > 0)
        require(areaWidth > 0 && areaHeight > 0)
    }
}

enum class HostVideoScaleMode {
    COVER,
    FIT,
}

interface HostUiShell : Closeable {
    val root: FrameLayout
    val videoView: View
    val videoContentBounds: RectF?

    fun setVideoSurfaceListener(listener: HostVideoSurfaceListener?)
    fun setVideoGeometry(geometry: HostVideoGeometry?)
    fun render(state: HostUiState)
    fun renderSettings(state: HostSettingsUiState)
    fun setLogText(text: CharSequence)
    fun scrollLogsToBottom()
    fun setStageMaxWidth(widthPixels: Int)
    fun addContentOverlay(view: View, layoutParams: FrameLayout.LayoutParams)
    fun removeContentOverlay(view: View)
    fun navigateSettingsBack(): Boolean
    fun settingsNavigationDestination(): String?
}

interface HostWaitingUi : Closeable {
    val view: View

    fun render(state: HostUiState)
    fun setStageMaxWidth(widthPixels: Int)
}

abstract class BaseHostUiShell(
    private val context: Context,
    private val settingsUi: HostSettingsView,
    private val callbacks: HostUiCallbacks,
    private val waitingUi: HostWaitingUi,
    private val palette: HostSettingsPalette,
    videoOutput: HostVideoOutput,
) : HostUiShell {
    private val settingsView = settingsUi.view
    override val root = FrameLayout(context).apply {
        setBackgroundColor(Color.BLACK)
    }
    private val textureVideoView =
        if (videoOutput == HostVideoOutput.TEXTURE) {
            TextureView(context).apply { isOpaque = false }
        } else {
            null
        }
    private val surfaceVideoView =
        if (videoOutput == HostVideoOutput.DIRECT_SURFACE) SurfaceView(context) else null
    private val directVideoViewport = surfaceVideoView?.let { surface ->
        object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                // Resolve child bounds before measuring it; requesting a new layout
                // from an onLayout callback can leave the old Surface size for a frame.
                applyVideoGeometry(
                    MeasureSpec.getSize(widthMeasureSpec),
                    MeasureSpec.getSize(heightMeasureSpec),
                )
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }.apply {
            clipChildren = true
            addView(surface, matchParent())
        }
    }
    override val videoView: View = textureVideoView ?: checkNotNull(directVideoViewport)
    private var videoSurfaceListener: HostVideoSurfaceListener? = null
    private var currentVideoSurface: Surface? = null
    private var ownsCurrentVideoSurface = false
    private var videoGeometry: HostVideoGeometry? = null
    final override var videoContentBounds: RectF? = null
        private set
    private val textureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(
            texture: android.graphics.SurfaceTexture,
            width: Int,
            height: Int,
        ) {
            publishVideoSurface(Surface(texture), owned = true, width, height)
        }

        override fun onSurfaceTextureSizeChanged(
            texture: android.graphics.SurfaceTexture,
            width: Int,
            height: Int,
        ) {
            videoSurfaceListener?.onSurfaceSizeChanged(width, height)
        }

        override fun onSurfaceTextureDestroyed(texture: android.graphics.SurfaceTexture): Boolean {
            clearVideoSurface()
            return true
        }

        override fun onSurfaceTextureUpdated(texture: android.graphics.SurfaceTexture) = Unit
    }
    private val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            publishVideoSurface(
                surface = holder.surface,
                owned = false,
                width = videoView.width,
                height = videoView.height,
            )
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            if (currentVideoSurface !== holder.surface) {
                publishVideoSurface(
                    holder.surface,
                    owned = false,
                    videoView.width,
                    videoView.height,
                )
            } else {
                videoSurfaceListener?.onSurfaceSizeChanged(videoView.width, videoView.height)
            }
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            if (currentVideoSurface === holder.surface) clearVideoSurface()
        }
    }
    private val chromeHost = FrameLayout(context)
    private val gestureLayer = View(context).apply {
        isClickable = true
        setOnTouchListener { view, event -> callbacks.onTouch(view, event) }
    }
    private val logView = TextView(context).apply {
        setTextColor(palette.primaryText)
        setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
        textSize = 11f
        typeface = Typeface.MONOSPACE
        text = ""
    }
    private val logScroll = object : ScrollView(context) {
        override fun onInterceptTouchEvent(event: MotionEvent): Boolean = false
        override fun onTouchEvent(event: MotionEvent): Boolean = false
    }.apply {
        setBackgroundColor(palette.surface)
        isFillViewport = false
        isFocusable = false
        addView(
            logView,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> scrollLogsToBottom() }
    }
    private val floatingSettingsButton = hostSettingsButton(
        context = context,
        backgroundColor = palette.surfaceElevated,
        iconColor = palette.primaryText,
        onClick = callbacks.onOpenSettings,
    ).apply {
        elevation = context.dp(4).toFloat()
    }
    private val mediaMutedNotice = TextView(context).apply {
        background = hostRoundedBackground(
            context = context,
            color = palette.surfaceElevated,
            radiusDp = 12,
            strokeColor = palette.outline,
        )
        val audioIcon = DrawableCompat.wrap(
            requireNotNull(context.getDrawable(R.drawable.ic_settings_audio)).mutate(),
        ).also { DrawableCompat.setTint(it, palette.primaryText) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(audioIcon, null, null, null)
        compoundDrawablePadding = context.dp(12)
        setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
        setTextColor(palette.primaryText)
        textSize = 14f
        text = context.getString(
            R.string.host_ui_media_muted_message,
            context.getString(R.string.host_ui_media_muted),
            context.getString(R.string.host_ui_media_muted_description),
        )
        visibility = View.GONE
        elevation = context.dp(4).toFloat()
    }
    private val layoutListener =
        View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                callbacks.onLayoutSizeChanged(right - left, bottom - top)
            }
        }

    init {
        textureVideoView?.surfaceTextureListener = textureListener
        surfaceVideoView?.holder?.addCallback(surfaceCallback)
        root.addView(videoView, matchParent())
        root.addView(gestureLayer, matchParent())
        root.addView(chromeHost, matchParent())
        chromeHost.addView(waitingUi.view, matchParent())
        chromeHost.addView(
            logScroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ).apply {
                setMargins(context.dp(12), context.dp(12), context.dp(12), context.dp(12))
            },
        )
        chromeHost.addView(
            floatingSettingsButton,
            FrameLayout.LayoutParams(
                context.dp(52),
                context.dp(52),
                Gravity.BOTTOM or Gravity.END,
            ).apply {
                setMargins(context.dp(16), 0, context.dp(16), context.dp(16))
            },
        )
        chromeHost.addView(
            mediaMutedNotice,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START,
            ).apply {
                setMargins(context.dp(16), 0, context.dp(16), context.dp(16))
            },
        )
        chromeHost.addView(settingsView, matchParent())
        ViewCompat.setOnApplyWindowInsetsListener(chromeHost) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                systemBars.left,
                systemBars.top,
                systemBars.right,
                systemBars.bottom,
            )
            insets
        }
        ViewCompat.requestApplyInsets(chromeHost)
        videoView.addOnLayoutChangeListener(layoutListener)
    }

    override fun setVideoSurfaceListener(listener: HostVideoSurfaceListener?) {
        if (videoSurfaceListener === listener) return
        val surface = currentVideoSurface
        if (surface != null) videoSurfaceListener?.onSurfaceDestroyed(surface)
        videoSurfaceListener = listener
        if (surface != null && surface.isValid && listener != null) {
            listener.onSurfaceAvailable(surface, videoView.width, videoView.height)
        }
    }

    override fun setVideoGeometry(geometry: HostVideoGeometry?) {
        videoGeometry = geometry
        applyVideoGeometry()
    }

    override fun render(state: HostUiState) {
        val resolved = HostUiVisibility.resolve(state)
        val settingsButtonVisible =
            resolved.settingsButton && (resolved.logs || !resolved.stage)
        val mutedNoticeVisible =
            state.mediaMuted &&
                state.connection.phase == HostConnectionPhase.CONNECTED &&
                !state.settingsOpen
        waitingUi.render(state)
        gestureLayer.visibility = visibility(resolved.gestureLayer)
        logScroll.visibility = visibility(resolved.logs)
        waitingUi.view.visibility = visibility(resolved.stage)
        floatingSettingsButton.visibility = visibility(settingsButtonVisible)
        mediaMutedNotice.visibility = visibility(mutedNoticeVisible)
        (mediaMutedNotice.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            params.width = FrameLayout.LayoutParams.MATCH_PARENT
            params.marginEnd = context.dp(if (settingsButtonVisible) 84 else 16)
            mediaMutedNotice.layoutParams = params
        }
        settingsView.visibility = visibility(resolved.settings)
    }

    override fun renderSettings(state: HostSettingsUiState) {
        settingsUi.render(state)
    }

    override fun setLogText(text: CharSequence) {
        logView.text = text
    }

    override fun scrollLogsToBottom() {
        logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
    }

    override fun setStageMaxWidth(widthPixels: Int) {
        waitingUi.setStageMaxWidth(widthPixels)
    }

    override fun addContentOverlay(view: View, layoutParams: FrameLayout.LayoutParams) {
        val chromeIndex = root.indexOfChild(chromeHost)
        root.addView(
            view,
            if (chromeIndex >= 0) chromeIndex else root.childCount,
            layoutParams,
        )
    }

    override fun removeContentOverlay(view: View) {
        root.removeView(view)
    }

    override fun navigateSettingsBack(): Boolean = settingsUi.navigateBack()

    override fun settingsNavigationDestination(): String? =
        settingsUi.navigationDestination()

    override fun close() {
        videoView.removeOnLayoutChangeListener(layoutListener)
        ViewCompat.setOnApplyWindowInsetsListener(chromeHost, null)
        gestureLayer.setOnTouchListener(null)
        floatingSettingsButton.setOnClickListener(null)
        setVideoSurfaceListener(null)
        textureVideoView?.surfaceTextureListener = null
        surfaceVideoView?.holder?.removeCallback(surfaceCallback)
        clearVideoSurface()
        videoGeometry = null
        settingsUi.close()
        waitingUi.close()
    }

    private fun publishVideoSurface(
        surface: Surface,
        owned: Boolean,
        width: Int,
        height: Int,
    ) {
        if (currentVideoSurface === surface) {
            videoSurfaceListener?.onSurfaceSizeChanged(width, height)
            return
        }
        clearVideoSurface()
        currentVideoSurface = surface
        ownsCurrentVideoSurface = owned
        videoSurfaceListener?.onSurfaceAvailable(surface, width, height)
    }

    private fun clearVideoSurface() {
        val surface = currentVideoSurface ?: return
        val owned = ownsCurrentVideoSurface
        currentVideoSurface = null
        ownsCurrentVideoSurface = false
        try {
            videoSurfaceListener?.onSurfaceDestroyed(surface)
        } finally {
            if (owned) surface.release()
        }
    }

    private fun applyVideoGeometry(
        viewportWidth: Int = videoView.width,
        viewportHeight: Int = videoView.height,
    ) {
        val surface = surfaceVideoView ?: return
        val geometry = videoGeometry
        if (geometry == null || viewportWidth <= 0 || viewportHeight <= 0) {
            videoContentBounds = null
            val previous = surface.layoutParams as FrameLayout.LayoutParams
            if (previous.width != ViewGroup.LayoutParams.MATCH_PARENT ||
                previous.height != ViewGroup.LayoutParams.MATCH_PARENT
            ) surface.layoutParams = matchParent()
            return
        }
        val widthScale = viewportWidth.toFloat() / geometry.areaWidth
        val heightScale = viewportHeight.toFloat() / geometry.areaHeight
        val scale = when (geometry.scaleMode) {
            HostVideoScaleMode.COVER -> max(widthScale, heightScale)
            HostVideoScaleMode.FIT -> minOf(widthScale, heightScale)
        }
        val areaDisplayWidth = geometry.areaWidth * scale
        val areaDisplayHeight = geometry.areaHeight * scale
        val next = FrameLayout.LayoutParams(
            (geometry.canvasWidth * scale).roundToInt().coerceAtLeast(1),
            (geometry.canvasHeight * scale).roundToInt().coerceAtLeast(1),
        ).apply {
            leftMargin = (
                -geometry.areaLeft * scale +
                    (viewportWidth - areaDisplayWidth) / 2f
                ).roundToInt()
            topMargin = (
                -geometry.areaTop * scale +
                    (viewportHeight - areaDisplayHeight) / 2f
                ).roundToInt()
        }
        // Use the exact integer compositor bounds for both output and touch mapping.
        videoContentBounds = RectF(
            next.leftMargin.toFloat(), next.topMargin.toFloat(),
            (next.leftMargin + next.width).toFloat(),
            (next.topMargin + next.height).toFloat(),
        )
        val previous = surface.layoutParams as FrameLayout.LayoutParams
        if (previous.width != next.width || previous.height != next.height ||
            previous.leftMargin != next.leftMargin || previous.topMargin != next.topMargin
        ) surface.layoutParams = next
    }

    private fun matchParent(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        )
}

internal fun hostSettingsButton(
    context: Context,
    backgroundColor: Int,
    iconColor: Int,
    onClick: () -> Unit,
): ImageButton = ImageButton(context).apply {
    setImageResource(R.drawable.ic_host_settings)
    imageTintList = ColorStateList.valueOf(iconColor)
    background = hostRoundedBackground(context, backgroundColor, 8)
    setPadding(context.dp(14), context.dp(14), context.dp(14), context.dp(14))
    contentDescription = context.getString(R.string.host_ui_open_settings)
    setOnClickListener { onClick() }
}

internal fun hostRoundedBackground(
    context: Context,
    color: Int,
    radiusDp: Int,
    strokeColor: Int? = null,
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = context.dp(radiusDp).toFloat()
    setColor(color)
    strokeColor?.let { setStroke(context.dp(1), it) }
}

fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density + 0.5f).toInt()

private fun visibility(visible: Boolean): Int = if (visible) View.VISIBLE else View.GONE
