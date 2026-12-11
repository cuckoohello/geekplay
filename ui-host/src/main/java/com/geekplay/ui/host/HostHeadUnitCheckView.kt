package com.geekplay.ui.host

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

data class HostHeadUnitCheckPanel(
    val title: String,
    val note: String = "",
    val rows: List<HostDiagnosticRow> = emptyList(),
    val warningLabel: String? = null,
)

data class HostHeadUnitCheckUiState(
    val subtitle: String,
    val primary: HostHeadUnitCheckPanel,
    val secondary: HostHeadUnitCheckPanel,
    val footer: String = "",
    val details: List<HostDiagnosticRow> = emptyList(),
    val local: Boolean = false,
    val connected: Boolean = false,
    val showConnectionSettings: Boolean = false,
    val showSmoothnessOptimization: Boolean = false,
)

class HostHeadUnitCheckView(
    context: Context,
    private val palette: HostSettingsPalette,
    state: HostHeadUnitCheckUiState,
    private val fromConnectionStatus: Boolean = false,
    private val onBack: () -> Unit,
    private val onRefresh: (() -> Unit)? = null,
    private val onReturnToProjection: (() -> Unit)? = null,
    private val onOpenConnectionSettings: (() -> Unit)? = null,
    private val onExport: (() -> Unit)? = null,
    private val onConfigure: (() -> Unit)? = null,
    private val onOptimizeSmoothness: (() -> Unit)? = null,
) : FrameLayout(context) {
    private var snapshot = state
    private var detailsDialog: Dialog? = null
    private val controls = HostSettingsControls(context, palette)
    private var contentScroll: ScrollView? = null
    private var bodySize = 16f

    init {
        setBackgroundColor(palette.background)
        isClickable = true
        isFocusableInTouchMode = true
        renderContent()
    }

    fun render(state: HostHeadUnitCheckUiState) {
        if (snapshot == state) return
        snapshot = state
        renderContent()
    }

    fun dismissDetails() {
        detailsDialog?.dismiss()
        detailsDialog = null
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width > 0 && (width != oldWidth || height != oldHeight)) post {
            if (this.width == width && this.height == height) renderContent()
        }
    }

    private fun renderContent() {
        val (windowWidth, windowHeight) = context.hostVisibleWindowSize()
        val availableWidth = width.takeIf { it > 0 } ?: windowWidth
        val spec = context.hostLayoutSpec(availableWidth, height.takeIf { it > 0 } ?: windowHeight)
        val inset = context.dp((spec.widthDp * .02f).toInt().coerceIn(16, 36))
        val contentWidth = minOf(availableWidth - inset * 2, context.dp(1400)).coerceAtLeast(1)
        val topSpace = (spec.heightDp * .05f).toInt().coerceIn(12, 40)
        bodySize = (spec.shortSideDp / 32f).coerceIn(16f, 22f)
        val titleSize = 24f + (bodySize - 16f) * 2
        val scrollY = contentScroll?.scrollY ?: 0
        removeAllViews()
        val frame = column(context)
        addView(frame, LayoutParams(-1, -1))
        frame.addView(backButton(bodySize), LinearLayout.LayoutParams(-2, -2).apply { marginStart = inset })
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(inset, 0, inset, 0)
        }
        contentScroll = scroll
        frame.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val scrollContent = FrameLayout(context)
        scroll.addView(scrollContent, FrameLayout.LayoutParams(-1, -2))
        val content = column(context).apply { setPadding(0, context.dp(topSpace), 0, context.dp(12)) }
        scrollContent.addView(content, LayoutParams(contentWidth, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        val title = controls.text(context.getString(R.string.host_check_title), titleSize, palette.primaryText, bold = true)
        val heading = column(context).apply {
            addView(title)
            addView(controls.text(snapshot.subtitle, bodySize, palette.secondaryText),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(4) })
        }
        val headerActions = buildList {
            if (snapshot.connected) onReturnToProjection?.let { add(button(R.string.host_ui_return_to_projection, it)) }
            else if (snapshot.local) onRefresh?.let { add(button(R.string.host_check_again, it)) }
            if (snapshot.local) onConfigure?.let { add(button(R.string.host_check_configure, it, primary = true)) }
        }
        val actionsWidth = headerActions.sumOf { it.hostRequiredWidth() } + (headerActions.size - 1).coerceAtLeast(0) * context.dp(12)
        val inlineHeader = spec.fitsLandscapeColumns(contentWidth, title.hostRequiredWidth() + context.dp(16) + actionsWidth)
        val header = LinearLayout(context).apply {
            orientation = if (inlineHeader) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(heading, if (inlineHeader) LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = context.dp(16) }
                else LinearLayout.LayoutParams(-1, -2))
            if (headerActions.isNotEmpty()) addView(hostMeasuredActions(context, headerActions, alignment = Gravity.START),
                LinearLayout.LayoutParams(if (inlineHeader) -2 else -1, -2).apply { if (!inlineHeader) topMargin = context.dp(8) })
        }
        content.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) })
        content.addView(hostSettingsDivider(context, palette.outline), LinearLayout.LayoutParams(-1, context.dp(1)))

        val optimize = onOptimizeSmoothness?.takeIf { snapshot.showSmoothnessOptimization }?.let {
            button(R.string.host_optimize_video_smoothness, it)
        }
        val connectionSettings = onOpenConnectionSettings?.takeIf { snapshot.showConnectionSettings }?.let {
            button(R.string.host_check_open_settings, it, primary = true)
        }
        fun requiredWidth(panel: HostHeadUnitCheckPanel, action: View?): Int = maxOf(
            context.dp(192),
            controls.text(panel.title, bodySize + 5f, palette.primaryText, bold = true).hostRequiredWidth(),
            action?.hostRequiredWidth() ?: 0,
        )
        val dividerWidth = context.dp(1)
        val panelWidth = (contentWidth - inset * 2 - dividerWidth).coerceAtLeast(0)
        val parallel = spec.isLandscape && panelWidth * .55f >= requiredWidth(snapshot.primary, optimize) &&
            panelWidth * .45f >= requiredWidth(snapshot.secondary, connectionSettings)
        val body = LinearLayout(context).apply {
            orientation = if (parallel) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            isBaselineAligned = false
        }
        content.addView(body, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(16) })
        val rowHeight = (bodySize * 2.9f).toInt().coerceIn(48, 64)
        fun panelLayout(weight: Float) =
            if (parallel) LinearLayout.LayoutParams(0, -2, weight) else LinearLayout.LayoutParams(-1, -2)
        body.addView(panel(snapshot.primary, bodySize, rowHeight).apply {
            optimize?.let { addView(it, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(12) }) }
        }, panelLayout(11f).apply { if (parallel) marginEnd = inset else bottomMargin = context.dp(16) })
        if (parallel) body.addView(hostSettingsDivider(context, subduedOutline()), LinearLayout.LayoutParams(dividerWidth, -1))
        body.addView(panel(snapshot.secondary, bodySize, rowHeight).apply {
            connectionSettings?.let { addView(it, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(12) }) }
        }, panelLayout(9f).apply { if (parallel) marginStart = inset })
        if (snapshot.footer.isNotBlank()) content.addView(
            controls.text(snapshot.footer, bodySize, palette.secondaryText),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) },
        )
        val footerActions = buildList {
            if (snapshot.details.isNotEmpty()) add(button(R.string.host_check_details, ::showDetails))
            onExport?.let { add(button(R.string.host_check_export, it)) }
        }
        if (footerActions.isNotEmpty()) frame.addView(hostMeasuredActions(context, footerActions).apply {
            setPadding(0, context.dp(6), 0, context.dp((spec.heightDp * .04f).toInt().coerceIn(12, 28)))
        }, LinearLayout.LayoutParams(contentWidth, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        if (scrollY > 0) scroll.post { scroll.scrollTo(0, scrollY) }
    }

    private fun backButton(bodySize: Float) = LinearLayout(context).apply {
        val label = context.getString(if (fromConnectionStatus) R.string.host_check_back_to_connection else R.string.host_check_back)
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(48)
        minimumWidth = context.dp(44)
        contentDescription = label
        isFocusable = true
        background = hostSettingsStateBackground(context, Color.TRANSPARENT, palette.accentSurface, Color.TRANSPARENT, 8)
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_dp_back)
            imageTintList = ColorStateList.valueOf(palette.primaryText)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(context.dp(24), context.dp(24)))
        addView(controls.text(label, bodySize, palette.primaryText),
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
        setOnClickListener { onBack() }
    }

    private fun panel(panel: HostHeadUnitCheckPanel, bodySize: Float, rowHeight: Int) = column(context).apply {
        addView(controls.text(panel.title, bodySize + 5f, palette.primaryText, bold = true))
        if (panel.note.isNotBlank()) addView(controls.text(panel.note, bodySize, palette.secondaryText),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(4) })
        panel.rows.forEachIndexed { index, evidence ->
            addView(evidenceRow(context, palette, evidence, bodySize, rowHeight,
                if (evidence.label == panel.warningLabel) palette.warning else palette.secondaryText),
                LinearLayout.LayoutParams(-1, -2).apply { if (index == 0) topMargin = context.dp(8) })
        }
    }

    private fun showDetails() {
        dismissDetails()
        val actions = hostMeasuredActions(context, listOf(button(R.string.host_check_close, ::dismissDetails)))
        detailsDialog = showHostCheckDialog(context, palette, context.getString(R.string.host_check_details), actions) {
            snapshot.details.forEach { addView(evidenceRow(context, palette, it, 17f, 48)) }
        }
    }

    private fun button(text: Int, action: () -> Unit, primary: Boolean = false) =
        hostSettingsActionButton(context, context.getString(text), palette, primary = primary, onClick = action).apply {
            textSize = (bodySize - 1f).coerceIn(15f, 20f)
            minimumHeight = context.dp((bodySize * 2.55f).toInt().coerceIn(48, 56))
        }

    private fun subduedOutline() = (palette.outline and 0x00ffffff) or 0x66000000
}

fun showHostCheckExport(
    context: Context,
    palette: HostSettingsPalette,
    onDownload: (() -> Unit)?,
    onSave: (() -> Unit)?,
    onShare: (() -> Unit)?,
    onReport: (() -> Unit)? = null,
): Dialog {
    lateinit var dialog: Dialog
    val cancel = hostSettingsActionButton(context, context.getString(android.R.string.cancel), palette) { dialog.dismiss() }
    dialog = showHostCheckDialog(context, palette, context.getString(R.string.host_check_export), hostMeasuredActions(context, listOf(cancel))) {
        val controls = HostSettingsControls(context, palette, metricsProvider = {
            HostSettingsMetrics.of(0f).copy(titleSizeSp = 19f, noteSizeSp = 16f)
        })
        addView(controls.text(context.getString(R.string.host_check_export_summary), 17f, palette.secondaryText))
        fun option(title: Int, note: Int, button: Int, primary: Boolean, action: (() -> Unit)?) {
            addView(hostSettingsDivider(context, palette.outline), LinearLayout.LayoutParams(-1, context.dp(1)))
            val control = hostSettingsActionButton(context, context.getString(button), palette, primary, onClick = {
                dialog.dismiss()
                action?.invoke()
            })
            if (action == null) addView(column(context).apply {
                setPadding(0, context.dp(8), 0, context.dp(8))
                addView(controls.text(context.getString(title), 19f, palette.primaryText, bold = true))
                addView(controls.text(context.getString(note), 16f, palette.secondaryText))
            }) else addView(controls.settingRow(context.getString(title), hostMeasuredActions(context, listOf(control)), context.getString(note)))
        }
        addView(View(context), LinearLayout.LayoutParams(1, context.dp(16)))
        option(R.string.host_check_download_option,
            if (onDownload == null) R.string.host_check_no_network else R.string.host_check_same_network,
            R.string.host_check_download_link, onDownload != null, onDownload)
        if (onSave != null) option(R.string.host_check_file_option, R.string.host_check_save_description,
            R.string.host_check_save_file, onDownload == null, onSave)
        if (onShare != null) option(R.string.host_check_system_share, R.string.host_check_share_description,
            R.string.host_check_share, onDownload == null && onSave == null, onShare)
        if (onReport != null) option(R.string.host_report_title, R.string.host_report_export_note,
            R.string.host_report_compose, false, onReport)
        if (onDownload == null && onSave == null && onShare == null && onReport == null) {
            addView(controls.text(context.getString(R.string.host_check_no_export_target), 16f, palette.secondaryText))
        }
    }
    return dialog
}

fun showHostCheckDownload(
    context: Context,
    palette: HostSettingsPalette,
    bitmap: Bitmap,
    address: String,
    otherWays: () -> Unit,
): Dialog {
    lateinit var dialog: Dialog
    val actions = hostMeasuredActions(context, listOf(
        hostSettingsActionButton(context, context.getString(R.string.host_check_other_ways), palette, onClick = otherWays),
        hostSettingsActionButton(context, context.getString(R.string.host_check_close_download), palette) { dialog.dismiss() },
    ))
    dialog = showHostCheckDialog(context, palette, context.getString(R.string.host_check_phone_download), actions) {
        val controls = HostSettingsControls(context, palette)
        val qr = ImageView(context).apply {
            setImageBitmap(bitmap)
            contentDescription = context.getString(R.string.host_check_download_qr)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val addressView = controls.text(address, 16f, palette.primaryText).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        val instructions = column(context).apply {
            addView(controls.text(context.getString(R.string.host_check_use_camera), 19f, palette.primaryText, bold = true))
            addView(controls.text(context.getString(R.string.host_check_scan_description), 17f, palette.secondaryText))
            addView(controls.text(context.getString(R.string.host_check_manual_address), 16f, palette.secondaryText),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) })
            addView(addressView, LinearLayout.LayoutParams(-1, -2))
        }
        addView(object : LinearLayout(context) {
            init {
                gravity = Gravity.CENTER_VERTICAL
                addView(qr, LayoutParams(-2, -2))
                addView(instructions, LayoutParams(-1, -2))
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val (width, height) = context.hostVisibleWindowSize()
                val available = MeasureSpec.getSize(widthMeasureSpec).takeIf { it > 0 }
                    ?: (context.hostDialogWidth(690, 32) - context.dp(48)).coerceAtLeast(1)
                val spec = context.hostLayoutSpec(width, height)
                val qrSize = minOf(context.dp(248), (height * .52f).toInt().coerceAtLeast(context.dp(144)), available)
                val gap = context.dp(20)
                val inline = spec.fitsLandscapeColumns(available, qrSize + gap + maxOf(context.dp(160), addressView.hostRequiredWidth()))
                orientation = if (inline) HORIZONTAL else VERTICAL
                (qr.layoutParams as LayoutParams).apply {
                    this.width = qrSize
                    this.height = qrSize
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                (instructions.layoutParams as LayoutParams).apply {
                    this.width = if (inline) 0 else LayoutParams.MATCH_PARENT
                    weight = if (inline) 1f else 0f
                    marginStart = if (inline) gap else 0
                    topMargin = if (inline) 0 else context.dp(10)
                    resolveLayoutDirection(layoutDirection)
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        })
    }
    return dialog
}

internal fun showHostCheckDialog(
    context: Context,
    palette: HostSettingsPalette,
    title: String,
    footer: View? = null,
    build: LinearLayout.() -> Unit,
): Dialog {
    val panel = column(context).apply {
        setPadding(context.dp(24), context.dp(20), context.dp(24), context.dp(20))
        background = hostRoundedBackground(context, palette.surface, 8, palette.outline)
        val content = column(context).apply {
            addView(hostSettingsTitle(context, title, palette.primaryText, 24f))
            addView(View(context), LinearLayout.LayoutParams(1, context.dp(12)))
            build()
        }
        addView(ScrollView(context).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        if (footer != null) addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) })
    }
    return Dialog(context).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(panel)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        show()
        fitHostWindowWidth(context, 690, 32)
    }
}

private fun evidenceRow(
    context: Context,
    palette: HostSettingsPalette,
    evidence: HostDiagnosticRow,
    bodySize: Float,
    heightDp: Int,
    valueColor: Int = palette.secondaryText,
) = column(context).apply {
    val controls = HostSettingsControls(context, palette)
    addView(LinearLayout(context).apply {
        minimumHeight = context.dp(heightDp)
        setPadding(0, context.dp(6), 0, context.dp(6))
        gravity = Gravity.CENTER_VERTICAL
        addView(controls.text(evidence.label, bodySize, palette.primaryText, bold = true),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = context.dp(12) })
        addView(controls.text(evidence.value, bodySize, valueColor).apply { gravity = Gravity.END },
            LinearLayout.LayoutParams(0, -2, 1.15f))
    }, LinearLayout.LayoutParams(-1, -2))
    addView(hostSettingsDivider(context, (palette.outline and 0x00ffffff) or 0x66000000),
        LinearLayout.LayoutParams(-1, context.dp(1)))
}

private fun column(context: Context) = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
