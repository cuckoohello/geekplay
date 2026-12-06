package com.geekplay.ui.host

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.drawable.DrawableCompat
import com.geekplay.configuration.ProjectionReturnMethod
import java.io.Closeable
import kotlin.math.max
import kotlin.math.roundToInt

data class HostUiCallbacks(
    val onTouch: (View, MotionEvent) -> Boolean,
    val onOpenSettings: () -> Unit,
    val onRetryConnection: () -> Unit,
    val onLayoutSizeChanged: (width: Int, height: Int) -> Unit,
    val commands: HostCommandCallbacks,
    val onOpenSoftwareUpdates: () -> Unit = onOpenSettings,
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
    var debugLogsCollapsed: Boolean

    fun setVideoSurfaceListener(listener: HostVideoSurfaceListener?)
    fun setVideoGeometry(geometry: HostVideoGeometry?)
    fun setPalette(palette: HostSettingsPalette)
    fun render(state: HostUiState)
    fun renderSettings(state: HostSettingsUiState)
    fun setLogText(text: CharSequence)
    fun scrollLogsToBottom()
    fun setStageMaxWidth(widthPixels: Int)
    fun addContentOverlay(view: View, layoutParams: FrameLayout.LayoutParams)
    fun removeContentOverlay(view: View)
    fun navigateSettingsBack(): Boolean
    fun settingsNavigationDestination(): String?
    fun restoreSettingsNavigationDestination(destination: String) = Unit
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
    private val waitingUiFactory: (HostSettingsPalette) -> HostWaitingUi,
    palette: HostSettingsPalette,
    videoOutput: HostVideoOutput,
) : HostUiShell {
    private var currentPalette = palette
    private var waitingUi = waitingUiFactory(palette)
    private var stageMaxWidth = Int.MAX_VALUE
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
    private var returnPlateSizeDp = MAX_RETURN_PLATE_DP
    private var renderedReturnPlateSizeDp = 0
    private val chromeHost = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val height = MeasureSpec.getSize(heightMeasureSpec)
            if (width > 0 && height > 0) {
                val visibleVideo = videoContentBounds?.let(::RectF)?.takeIf { it.intersect(0f, 0f, width.toFloat(), height.toFloat()) }
                val spec = context.hostLayoutSpec(visibleVideo?.width()?.roundToInt() ?: width,
                    visibleVideo?.height()?.roundToInt() ?: height)
                val plateSize = (spec.shortSideDp * .10f).roundToInt().coerceIn(MIN_RETURN_PLATE_DP, MAX_RETURN_PLATE_DP)
                if (plateSize != returnPlateSizeDp) {
                    returnPlateSizeDp = plateSize
                    updateReturnButtonVisibility()
                }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
    private var latestState: HostUiState? = null
    private var returnButtonVisible = false
    private val returnGesture = HostReturnGestureController(context.dp(72).toFloat())
    private val hideReturnButton = Runnable {
        returnButtonVisible = false
        updateReturnButtonVisibility()
    }
    private val returnTapDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapUp(event: MotionEvent): Boolean {
            returnButtonVisible = true
            updateReturnButtonVisibility()
            root.removeCallbacks(hideReturnButton)
            root.postDelayed(hideReturnButton, 3_000L)
            return true
        }
    }).apply {
        setIsLongpressEnabled(false)
        setOnDoubleTapListener(null)
    }
    private val gestureLayer = View(context).apply {
        isClickable = true
        setOnTouchListener { view, event -> onHostTouch(view, event) }
    }
    private val logView = TextView(context).apply {
        setTextColor(currentPalette.primaryText)
        setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
        textSize = 11f
        typeface = Typeface.MONOSPACE
        text = ""
    }
    private val logScroll = ScrollView(context).apply {
        setBackgroundColor(currentPalette.surface)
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
    final override var debugLogsCollapsed = false
        set(value) {
            field = value
            logHeader.visibility = visibility(!value)
            logScroll.visibility = visibility(!value)
            logBadge.visibility = visibility(value)
            logPanel.contentDescription = context.getString(
                if (value) R.string.host_ui_logs_expand else R.string.host_ui_logs_collapse,
            )
            logPanel.dragHandleHeight = if (value) Int.MAX_VALUE else context.dp(44)
            logPanel.layoutParams = logPanelLayoutParams()
        }
    private val logHeader = TextView(context).apply {
        text = context.getString(R.string.host_ui_logs_title)
        textSize = 12f
        setTextColor(currentPalette.primaryText)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(12), 0, context.dp(12), 0)
    }
    private val logBadge = TextView(context).apply {
        text = context.getString(R.string.host_ui_logs_short)
        textSize = 12f
        setTextColor(currentPalette.primaryText)
        gravity = Gravity.CENTER
        visibility = View.GONE
    }
    private val logPanel = HostDraggableOverlay(context).apply {
        maximumWidthPixels = context.dp(720)
        maximumHeightPixels = context.dp(360)
        dragHandleHeight = context.dp(44)
        setBackgroundColor(currentPalette.surface)
        isFocusable = true
        contentDescription = context.getString(R.string.host_ui_logs_collapse)
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(logHeader, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(44)))
            addView(logScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }, matchParent())
        addView(logBadge, matchParent())
        setOnClickListener {
            debugLogsCollapsed = !debugLogsCollapsed
        }
    }
    private var floatingReturnButton: ImageButton? = null
    private val mediaMutedNotice = TextView(context).apply {
        background = hostRoundedBackground(
            context = context,
            color = currentPalette.surfaceElevated,
            radiusDp = 12,
            strokeColor = currentPalette.outline,
        )
        val audioIcon = DrawableCompat.wrap(
            requireNotNull(context.getDrawable(R.drawable.ic_settings_audio)).mutate(),
        ).also { DrawableCompat.setTint(it, currentPalette.primaryText) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(audioIcon, null, null, null)
        compoundDrawablePadding = context.dp(12)
        setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
        setTextColor(currentPalette.primaryText)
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
            logPanel,
            logPanelLayoutParams(),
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

    override fun setPalette(palette: HostSettingsPalette) {
        if (currentPalette == palette) return
        currentPalette = palette
        chromeHost.removeView(waitingUi.view)
        waitingUi.close()
        waitingUi = waitingUiFactory(palette)
        waitingUi.setStageMaxWidth(stageMaxWidth)
        chromeHost.addView(waitingUi.view, 0, matchParent())
        logView.setTextColor(palette.primaryText)
        logBadge.setTextColor(palette.primaryText)
        logPanel.setBackgroundColor(palette.surface)
        logHeader.setTextColor(palette.primaryText)
        logScroll.setBackgroundColor(palette.surface)
        mediaMutedNotice.setTextColor(palette.primaryText)
        mediaMutedNotice.background = hostRoundedBackground(context, palette.surfaceElevated, 12, palette.outline)
        mediaMutedNotice.compoundDrawablesRelative[0]?.let { DrawableCompat.setTint(it, palette.primaryText) }
        floatingReturnButton?.let {
            it.setOnClickListener(null)
            chromeHost.removeView(it)
        }
        floatingReturnButton = null
        updateReturnButtonVisibility()
        latestState?.let(::render)
    }

    override fun render(state: HostUiState) {
        val resolved = HostUiVisibility.resolve(state)
        if (latestState?.returnMethod != state.returnMethod ||
            !state.showsProjection
        ) {
            returnGesture.reset()
            root.removeCallbacks(hideReturnButton)
            returnButtonVisible = false
        }
        latestState = state
        val mutedNoticeVisible = state.mediaMuted && state.showsProjection
        waitingUi.render(state)
        gestureLayer.visibility = visibility(resolved.gestureLayer)
        logPanel.visibility = visibility(resolved.logs)
        waitingUi.view.visibility = visibility(resolved.stage)
        mediaMutedNotice.visibility = visibility(mutedNoticeVisible)
        updateReturnButtonVisibility()
        settingsView.visibility = visibility(resolved.settings)
    }

    private fun onHostTouch(view: View, event: MotionEvent): Boolean {
        val state = latestState ?: return true
        if (!state.showsProjection) return true
        if (state.returnMethod == ProjectionReturnMethod.SCREEN_BUTTON) {
            val handled = callbacks.onTouch(view, event)
            returnTapDetector.onTouchEvent(event)
            return handled
        }
        return when (returnGesture.onTouch(event)) {
            HostReturnGestureAction.FORWARD -> callbacks.onTouch(view, event)
            HostReturnGestureAction.CANCEL_PROJECTION -> {
                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                try { callbacks.onTouch(view, cancel) } finally { cancel.recycle() }
                true
            }
            HostReturnGestureAction.CONSUME -> true
            HostReturnGestureAction.RETURN_TO_HOST -> {
                callbacks.commands.connection(HostConnectionCommand.OpenConnectionStatus)
                true
            }
        }
    }

    private fun updateReturnButtonVisibility() {
        val enabled = latestState?.let {
            HostUiVisibility.resolve(it).returnButton
        } == true
        val sizeDp = maxOf(MIN_RETURN_TOUCH_DP, returnPlateSizeDp)
        val sizePx = context.dp(sizeDp)
        if (!enabled) {
            floatingReturnButton?.let {
                it.setOnClickListener(null)
                chromeHost.removeView(it)
            }
            floatingReturnButton = null
        } else {
            val button = floatingReturnButton ?: hostReturnButton(
                context = context,
                backgroundColor = currentPalette.surfaceElevated,
                iconColor = currentPalette.primaryText,
                plateSizeDp = returnPlateSizeDp,
                touchSizeDp = sizeDp,
                onClick = { callbacks.commands.connection(HostConnectionCommand.OpenConnectionStatus) },
            ).also {
                it.elevation = context.dp(4).toFloat()
                floatingReturnButton = it
                renderedReturnPlateSizeDp = returnPlateSizeDp
                chromeHost.addView(
                    it,
                    chromeHost.indexOfChild(mediaMutedNotice),
                    FrameLayout.LayoutParams(sizePx, sizePx, Gravity.BOTTOM or Gravity.END).apply {
                        setMargins(context.dp(16), 0, context.dp(16), context.dp(16))
                    },
                )
            }
            if (renderedReturnPlateSizeDp != returnPlateSizeDp || button.layoutParams.width != sizePx) {
                button.layoutParams = (button.layoutParams as FrameLayout.LayoutParams).apply {
                    width = sizePx
                    height = sizePx
                }
                button.setReturnPlate(context, currentPalette.surfaceElevated, returnPlateSizeDp, sizeDp)
                renderedReturnPlateSizeDp = returnPlateSizeDp
            }
            button.visibility = visibility(returnButtonVisible)
        }
        val visible = enabled && returnButtonVisible
        (mediaMutedNotice.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            val margin = context.dp(if (visible) sizeDp + 32 else 16)
            if (params.width != FrameLayout.LayoutParams.MATCH_PARENT || params.marginEnd != margin) {
                params.width = FrameLayout.LayoutParams.MATCH_PARENT
                params.marginEnd = margin
                mediaMutedNotice.layoutParams = params
            }
        }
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
        stageMaxWidth = widthPixels
        waitingUi.setStageMaxWidth(widthPixels)
    }

    override fun addContentOverlay(view: View, layoutParams: FrameLayout.LayoutParams) {
        // Keep overlays above the home but below logs, settings and other host actions.
        chromeHost.addView(
            view,
            chromeHost.indexOfChild(logPanel),
            layoutParams,
        )
    }

    override fun removeContentOverlay(view: View) {
        chromeHost.removeView(view)
    }

    override fun navigateSettingsBack(): Boolean = settingsUi.navigateBack()

    override fun settingsNavigationDestination(): String? =
        settingsUi.navigationDestination()

    override fun restoreSettingsNavigationDestination(destination: String) =
        settingsUi.restoreNavigationDestination(destination)

    override fun close() {
        root.removeCallbacks(hideReturnButton)
        videoView.removeOnLayoutChangeListener(layoutListener)
        gestureLayer.setOnTouchListener(null)
        logPanel.setOnClickListener(null)
        floatingReturnButton?.setOnClickListener(null)
        setVideoSurfaceListener(null)
        textureVideoView?.surfaceTextureListener = null
        surfaceVideoView?.holder?.removeCallback(surfaceCallback)
        clearVideoSurface()
        videoGeometry = null
        settingsUi.close()
        waitingUi.close()
    }

    private fun logPanelLayoutParams(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(
            if (debugLogsCollapsed) context.dp(72) else FrameLayout.LayoutParams.MATCH_PARENT,
            if (debugLogsCollapsed) context.dp(48) else FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.BOTTOM or Gravity.START,
        ).apply {
            setMargins(context.dp(12), context.dp(12), context.dp(12), context.dp(12))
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

    private companion object {
        const val MIN_RETURN_TOUCH_DP = 48
        const val MIN_RETURN_PLATE_DP = 32
        const val MAX_RETURN_PLATE_DP = 64
    }
}

internal fun hostReturnButton(
    context: Context,
    backgroundColor: Int,
    iconColor: Int,
    plateSizeDp: Int,
    touchSizeDp: Int,
    onClick: () -> Unit,
): ImageButton = ImageButton(context).apply {
    setImageResource(R.drawable.ic_dp_back)
    imageTintList = ColorStateList.valueOf(iconColor)
    scaleType = ImageView.ScaleType.FIT_CENTER
    setReturnPlate(context, backgroundColor, plateSizeDp, touchSizeDp)
    contentDescription = context.getString(R.string.host_ui_return_to_geekplay)
    isFocusable = true
    setOnClickListener { onClick() }
}

private fun ImageButton.setReturnPlate(context: Context, backgroundColor: Int, plateSizeDp: Int, touchSizeDp: Int) {
    val plate = hostRoundedBackground(context, backgroundColor, 8)
    val touchSizePx = context.dp(touchSizeDp)
    val inset = (touchSizePx - context.dp(plateSizeDp)) / 2
    background = if (inset == 0) plate else InsetDrawable(plate, inset)
    val iconSizePx = context.dp((plateSizeDp * .5f).roundToInt().coerceAtLeast(20))
    val iconInset = (touchSizePx - iconSizePx) / 2
    setPadding(iconInset, iconInset, iconInset, iconInset)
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
