package com.geekplay.ui.host

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.geekplay.vehicle.audio.AudioOutputRole

data class HeadUnitSetupAction(
    val label: String,
    val primary: Boolean = false,
    val enabled: Boolean = true,
    val run: () -> Unit,
)

/** Shared check-page layout for the three opt-in configuration tasks. */
class HostHeadUnitSetupView(context: Context, private val palette: HostSettingsPalette) : FrameLayout(context) {
    private val controls = HostSettingsControls(context, palette)
    private val wide get() = (width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) >= context.dp(840)
    private val textSize get() = if (wide) 22f else 16f
    private var previousTitle: String? = null
    private var previousScroll: ScrollView? = null

    init {
        setBackgroundColor(palette.background)
        isClickable = true
        isFocusableInTouchMode = true
    }

    fun audioChannelPicker(
        role: AudioOutputRole, onSelect: (Int) -> Unit, onDismiss: () -> Unit, onConfirm: () -> Unit,
    ) = HostAudioChannelPicker(context, controls, role, onSelect, onDismiss, onConfirm = onConfirm, parentWindowToken = windowToken)

    fun show(
        title: String,
        subtitle: String,
        backLabel: String,
        onBack: () -> Unit,
        footer: String,
        actions: List<HeadUnitSetupAction> = emptyList(),
        content: Content.() -> Unit,
    ) {
        val preserveY = if (title == previousTitle) previousScroll?.scrollY ?: 0 else 0
        previousTitle = title
        removeAllViews()
        val inset = context.dp(if (wide) 36 else 18)
        val page = column()
        addView(page, LayoutParams(-1, -1))
        page.addView(controls.action("←  $backLabel", onClick = onBack).apply {
            background = hostSettingsStateBackground(context, Color.TRANSPARENT, palette.surfaceElevated, Color.TRANSPARENT, 8)
            minWidth = 0
            minimumWidth = 0
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = inset })
        val scroll = ScrollView(context)
        previousScroll = scroll
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val frame = FrameLayout(context)
        scroll.addView(frame)
        val pageWidth = minOf((width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) - inset * 2, context.dp(1400))
            .coerceAtLeast(1)
        val main = column().apply { setPadding(0, context.dp(if (wide) 32 else 12), 0, context.dp(8)) }
        frame.addView(main, LayoutParams(pageWidth, -2, Gravity.CENTER_HORIZONTAL))
        main.addView(controls.text(title, if (wide) 36f else 24f, palette.primaryText, bold = true))
        main.addView(note(subtitle), LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(6) })
        main.addView(hostSettingsDivider(context, palette.outline), LinearLayout.LayoutParams(-1, context.dp(1)).apply {
            topMargin = context.dp(16); bottomMargin = context.dp(12)
        })
        Content(main).content()
        val foot = column().apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(8), 0, context.dp(if (wide) 24 else 12))
            addView(note(footer), if (wide) LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = context.dp(12) }
                else LinearLayout.LayoutParams(-1, -2))
            if (actions.isNotEmpty()) addView(controls.actionRow(actions.map(::action)),
                LinearLayout.LayoutParams(-2, -2).apply { if (!wide) topMargin = context.dp(8); gravity = Gravity.END })
        }
        page.addView(foot, LinearLayout.LayoutParams(pageWidth, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        if (preserveY > 0) scroll.post { scroll.scrollTo(0, preserveY) }
    }

    inner class Content(private val parent: LinearLayout) {
        fun entry(title: String, description: String, value: String = "", run: () -> Unit) {
            addRow(title, value, description, run = run)
        }

        fun reading(title: String, value: String, warning: Boolean = false) = addRow(title, value, warning = warning)

        fun caption(text: String): TextView = note(text).also(parent::addView)

        fun title(text: String) {
            parent.addView(controls.text(text, textSize + 5f, palette.primaryText, bold = true))
        }

        fun columns(left: Content.() -> Unit, right: Content.() -> Unit) {
            val row = column().apply { orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
            parent.addView(row)
            val first = column()
            val second = column()
            row.addView(first, if (wide) LinearLayout.LayoutParams(0, -2, 11f).apply { marginEnd = context.dp(36) }
                else LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(18) })
            if (wide) row.addView(hostSettingsDivider(context, subduedOutline()), LinearLayout.LayoutParams(context.dp(1), -1))
            row.addView(second, if (wide) LinearLayout.LayoutParams(0, -2, 9f).apply { marginStart = context.dp(36) }
                else LinearLayout.LayoutParams(-1, -2))
            Content(first).left()
            Content(second).right()
        }

        fun microphoneMeter() = controls.microphoneMeter(HostMicrophoneTestUiState()).also(parent::addView)

        fun binding(
            title: String,
            value: String,
            action: HeadUnitSetupAction,
            actionDescription: String? = null,
            secondaryAction: HeadUnitSetupAction? = null,
        ) {
            parent.addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = context.dp(if (wide) 62 else 56)
                setPadding(0, context.dp(5), 0, context.dp(5))
                val copy = column().apply {
                    addView(controls.text(title, textSizeForRow(), palette.primaryText, bold = true))
                    addView(note(value))
                }
                fun button(spec: HeadUnitSetupAction) = hostSettingsActionButton(
                    context, spec.label, palette, primary = spec.primary, onClick = spec.run,
                ).apply { isEnabled = spec.enabled }
                val primaryButton = button(action).apply {
                    contentDescription = actionDescription
                }
                if (secondaryAction == null) {
                    addView(copy, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = context.dp(10) })
                    addView(primaryButton, LinearLayout.LayoutParams(-2, -2))
                } else {
                    orientation = LinearLayout.VERTICAL
                    addView(copy, LinearLayout.LayoutParams(-1, -2))
                    addView(LinearLayout(context).apply {
                        gravity = Gravity.END or Gravity.CENTER_VERTICAL
                        addView(button(secondaryAction), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = context.dp(8) })
                        addView(primaryButton, LinearLayout.LayoutParams(-2, -2))
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(6) })
                }
            }, LinearLayout.LayoutParams(-1, -2))
            parent.addView(hostSettingsDivider(context, subduedOutline()), LinearLayout.LayoutParams(-1, context.dp(1)))
        }

        private fun addRow(title: String, value: String, description: String? = null, warning: Boolean = false, run: (() -> Unit)? = null) {
            val row = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = context.dp(when {
                    run != null -> if (wide) 94 else 72
                    else -> if (wide) 62 else 48
                })
                setPadding(0, context.dp(6), 0, context.dp(6))
                addView(column().apply {
                    addView(controls.text(title, textSizeForRow(), palette.primaryText, bold = true))
                    description?.takeIf { it.isNotEmpty() }?.let { addView(note(it)) }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = context.dp(16) })
                if (value.isNotEmpty() || run != null) addView(controls.text(
                    if (run == null) value else if (value.isEmpty()) "›" else "$value   ›", textSizeForRow(),
                    if (warning) palette.warning else palette.secondaryText,
                ).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(if (run == null) 0 else -2, -2, if (run == null) 1f else 0f))
                if (run != null) {
                    isFocusable = true
                    background = hostSettingsStateBackground(context, Color.TRANSPARENT, palette.surfaceElevated, Color.TRANSPARENT, 8)
                    setOnClickListener { run() }
                }
            }
            parent.addView(row, LinearLayout.LayoutParams(-1, -2))
            parent.addView(hostSettingsDivider(context, subduedOutline()), LinearLayout.LayoutParams(-1, context.dp(1)))
        }

        private fun textSizeForRow() = this@HostHeadUnitSetupView.textSize
    }

    private fun note(text: String) = controls.text(text, if (wide) 20f else 15f, palette.secondaryText)
    private fun action(action: HeadUnitSetupAction) = controls.action(action.label, action.primary, onClick = action.run).apply {
        isEnabled = action.enabled
        alpha = if (isEnabled) 1f else 0.55f
    }
    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun subduedOutline() = (palette.outline and 0x00ffffff) or 0x66000000
}
