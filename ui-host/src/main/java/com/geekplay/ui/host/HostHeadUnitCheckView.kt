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

    init {
        setBackgroundColor(palette.background)
        isClickable = true
        isFocusableInTouchMode = true
        renderContent(resources.displayMetrics.widthPixels)
    }

    fun render(state: HostHeadUnitCheckUiState) {
        if (snapshot == state) return
        snapshot = state
        renderContent(width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels)
    }

    fun dismissDetails() {
        detailsDialog?.dismiss()
        detailsDialog = null
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width > 0 && (width != oldWidth || height != oldHeight)) post {
            if (this.width == width && this.height == height) renderContent(width)
        }
    }

    private fun renderContent(width: Int) {
        val wide = width >= context.dp(840)
        val fullHeight = wide && height >= context.dp(650)
        val inset = context.dp(if (wide) 36 else 18)
        val contentWidth = minOf(width - inset * 2, context.dp(1400)).coerceAtLeast(1)
        val titleSize = if (wide) 36f else 24f
        val bodySize = if (wide) 22f else 16f
        removeAllViews()
        val frame = column(context)
        addView(frame, LayoutParams(-1, -1))
        frame.addView(backButton(bodySize), LinearLayout.LayoutParams(-2, -2).apply { marginStart = inset })
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(inset, 0, inset, 0)
        }
        frame.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val scrollContent = FrameLayout(context)
        scroll.addView(scrollContent, FrameLayout.LayoutParams(-1, -2))
        val content = column(context).apply {
            setPadding(0, context.dp(if (fullHeight) 40 else if (wide) 24 else 12), 0, context.dp(12))
        }
        scrollContent.addView(content, LayoutParams(contentWidth, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        val heading = column(context).apply {
            addView(controls.text(context.getString(R.string.host_check_title), titleSize, palette.primaryText, bold = true))
            addView(controls.text(snapshot.subtitle, bodySize, palette.secondaryText), LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = context.dp(if (fullHeight) 8 else 2)
            })
        }
        val header = LinearLayout(context).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(heading, if (wide) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-1, -2))
            val action = when {
                snapshot.connected -> onReturnToProjection
                snapshot.local -> onRefresh
                else -> null
            }
            val actions = buildList {
                if (action != null) add(button(if (snapshot.connected) R.string.host_ui_return_to_projection else R.string.host_check_again, action))
                if (snapshot.local && onConfigure != null) add(button(R.string.host_check_configure, onConfigure, primary = true))
            }
            if (actions.isNotEmpty()) addView(column(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                actions.forEachIndexed { index, child ->
                    addView(child, LinearLayout.LayoutParams(-2, -2).apply {
                        if (index > 0) marginStart = context.dp(12)
                    })
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { if (!wide) topMargin = context.dp(8) })
        }
        content.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(if (fullHeight) 24 else 12) })
        content.addView(hostSettingsDivider(context, palette.outline), LinearLayout.LayoutParams(-1, context.dp(1)))
        val body = LinearLayout(context).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            isBaselineAligned = false
        }
        content.addView(body, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(16) })
        fun panelLayout(weight: Float) =
            if (wide) LinearLayout.LayoutParams(0, -2, weight) else LinearLayout.LayoutParams(-1, -2)
        body.addView(panel(snapshot.primary, bodySize, wide, fullHeight).apply {
            onOptimizeSmoothness?.takeIf { snapshot.showSmoothnessOptimization }?.let {
                addView(button(R.string.host_optimize_video_smoothness, it), LinearLayout.LayoutParams(-2, -2).apply {
                    topMargin = context.dp(12)
                })
            }
        }, panelLayout(11f).apply {
            if (wide) marginEnd = inset else bottomMargin = context.dp(16)
        })
        if (wide) body.addView(hostSettingsDivider(context, subduedOutline()), LinearLayout.LayoutParams(context.dp(1), -1))
        body.addView(panel(snapshot.secondary, bodySize, wide, fullHeight).apply {
            onOpenConnectionSettings?.takeIf { snapshot.showConnectionSettings }?.let {
                addView(button(R.string.host_check_open_settings, it, primary = true), LinearLayout.LayoutParams(-2, -2).apply {
                    topMargin = context.dp(12)
                })
            }
        }, panelLayout(9f).apply { if (wide) marginStart = inset })
        if (snapshot.footer.isNotBlank() && !(wide && snapshot.local)) content.addView(
            controls.text(snapshot.footer, bodySize, palette.secondaryText),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) },
        )
        if (snapshot.details.isNotEmpty() || onExport != null) frame.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(6), 0, context.dp(if (wide) 28 else 12))
            if (snapshot.details.isNotEmpty()) addView(button(R.string.host_check_details, ::showDetails).apply {
                background = hostSettingsStateBackground(context, Color.TRANSPARENT, palette.surfaceElevated, Color.TRANSPARENT, 8)
                setPadding(0, paddingTop, paddingRight, paddingBottom)
            })
            if (wide && snapshot.local && snapshot.footer.isNotBlank()) {
                addView(controls.text(snapshot.footer, bodySize, palette.secondaryText),
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = context.dp(16) })
            } else {
                addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            }
            onExport?.let { addView(button(R.string.host_check_export, it)) }
        }, LinearLayout.LayoutParams(contentWidth, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
    }

    private fun backButton(bodySize: Float) = LinearLayout(context).apply {
        val label = context.getString(if (fromConnectionStatus) R.string.host_check_back_to_connection else R.string.host_check_back)
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(48)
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

    private fun panel(panel: HostHeadUnitCheckPanel, bodySize: Float, wide: Boolean, fullHeight: Boolean) = column(context).apply {
        addView(controls.text(panel.title, bodySize + 5f, palette.primaryText, bold = true))
        if (panel.note.isNotBlank()) addView(controls.text(panel.note, bodySize, palette.secondaryText),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(if (fullHeight) 6 else 2) })
        panel.rows.forEachIndexed { index, evidence ->
            addView(evidenceRow(context, palette, evidence, bodySize, if (fullHeight) 64 else if (wide) 58 else 48,
                if (evidence.label == panel.warningLabel) palette.warning else palette.secondaryText),
                LinearLayout.LayoutParams(-1, -2).apply { if (index == 0) topMargin = context.dp(8) })
        }
    }

    private fun showDetails() {
        dismissDetails()
        detailsDialog = showHostCheckDialog(context, palette, context.getString(R.string.host_check_details)) {
            snapshot.details.forEach { addView(evidenceRow(context, palette, it, 17f, 48)) }
            addView(button(R.string.host_check_close, ::dismissDetails))
        }
    }

    private fun button(text: Int, action: () -> Unit, primary: Boolean = false) =
        hostSettingsActionButton(context, context.getString(text), palette, primary = primary, onClick = action).apply {
            if (resources.displayMetrics.widthPixels >= context.dp(840)) {
                textSize = 20f
                minHeight = context.dp(56)
                minimumHeight = minHeight
                setPadding(context.dp(22), paddingTop, context.dp(22), paddingBottom)
            }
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
    dialog = showHostCheckDialog(context, palette, context.getString(R.string.host_check_export)) {
        val controls = HostSettingsControls(context, palette)
        val roomy = context.resources.displayMetrics.widthPixels >= context.dp(580)
        addView(controls.text(context.getString(R.string.host_check_export_summary), if (roomy) 20f else 17f, palette.secondaryText))
        fun option(title: Int, note: Int, button: Int, primary: Boolean, action: (() -> Unit)?) {
            addView(hostSettingsDivider(context, palette.outline), LinearLayout.LayoutParams(-1, context.dp(1)))
            val control = hostSettingsActionButton(context, context.getString(button), palette, primary, onClick = {
                dialog.dismiss()
                action?.invoke()
            }).apply {
                isEnabled = action != null
                if (roomy) {
                    textSize = 18f
                    minHeight = context.dp(56)
                    minimumHeight = minHeight
                }
            }
            addView(LinearLayout(context).apply {
                orientation = if (roomy) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(12), 0, context.dp(12))
                addView(column(context).apply {
                    addView(controls.text(context.getString(title), if (roomy) 21f else 19f, palette.primaryText, bold = true))
                    addView(controls.text(context.getString(note), if (roomy) 18f else 16f, palette.secondaryText))
                }, if (roomy) LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = context.dp(16) }
                    else LinearLayout.LayoutParams(-1, -2))
                if (action != null) addView(control, LinearLayout.LayoutParams(-2, -2).apply {
                    if (!roomy) topMargin = context.dp(8)
                })
            })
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
        addView(hostSettingsActionButton(context, context.getString(android.R.string.cancel), palette) { dialog.dismiss() },
            LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END; topMargin = context.dp(12) })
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
    dialog = showHostCheckDialog(context, palette, context.getString(R.string.host_check_phone_download)) {
        val controls = HostSettingsControls(context, palette)
        val screenWidth = context.resources.displayMetrics.widthPixels
        val roomy = screenWidth >= context.dp(580)
        val qrSize = minOf(context.dp(if (roomy) 248 else 212), screenWidth - context.dp(80))
        addView(LinearLayout(context).apply {
            orientation = if (roomy) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(context).apply {
                setImageBitmap(bitmap)
                contentDescription = context.getString(R.string.host_check_download_qr)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LinearLayout.LayoutParams(qrSize, qrSize).apply { gravity = Gravity.CENTER_HORIZONTAL })
            addView(column(context).apply {
                addView(controls.text(context.getString(R.string.host_check_use_camera), 19f, palette.primaryText, bold = true))
                addView(controls.text(context.getString(R.string.host_check_scan_description), 17f, palette.secondaryText))
                addView(controls.text(context.getString(R.string.host_check_manual_address), 16f, palette.secondaryText),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) })
                addView(controls.text(address, 16f, palette.primaryText).apply {
                    typeface = Typeface.MONOSPACE
                    setTextIsSelectable(true)
                }, LinearLayout.LayoutParams(-1, -2))
            }, if (roomy) LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dp(20) }
                else LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(10) })
        })
        addView(LinearLayout(context).apply {
            orientation = if (roomy) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(hostSettingsActionButton(context, context.getString(R.string.host_check_other_ways), palette, onClick = otherWays))
            addView(hostSettingsActionButton(context, context.getString(R.string.host_check_close_download), palette) { dialog.dismiss() })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(16) })
    }
    return dialog
}

internal fun showHostCheckDialog(
    context: Context,
    palette: HostSettingsPalette,
    title: String,
    build: LinearLayout.() -> Unit,
): Dialog {
    val content = column(context).apply {
        setPadding(context.dp(24), context.dp(20), context.dp(24), context.dp(20))
        background = hostRoundedBackground(context, palette.surface, 8, palette.outline)
        addView(hostSettingsTitle(context, title, palette.primaryText, 24f))
        addView(View(context), LinearLayout.LayoutParams(1, context.dp(12)))
        build()
    }
    return Dialog(context).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(ScrollView(context).apply { addView(content) })
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        show()
        window?.setLayout(minOf(context.dp(690), context.resources.displayMetrics.widthPixels - context.dp(32)), -2)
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
