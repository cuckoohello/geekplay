package com.geekplay.ui.host

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.StateListDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import androidx.core.graphics.drawable.DrawableCompat
import kotlin.math.roundToInt

fun hostProductLogo(
    context: Context,
    productDisplayName: String,
): ImageView =
    ImageView(context).apply {
        contentDescription = context.getString(
            R.string.host_ui_product_logo,
            productDisplayName,
        )
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        context.hostProductLogoResource().takeIf { it != 0 }?.let(::setImageResource)
    }

fun Context.hostProductLogoResource(): Int =
    applicationInfo.logo.takeIf { it != 0 } ?: applicationInfo.icon

fun hostSettingsTitle(
    context: Context,
    text: CharSequence,
    color: Int,
    sizeSp: Float,
): TextView = TextView(context).apply {
    this.text = text
    setTextColor(color)
    textSize = sizeSp
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    gravity = Gravity.START or Gravity.CENTER_VERTICAL
    includeFontPadding = false
    letterSpacing = 0f
    maxLines = 2
}

fun hostSettingsStateBackground(
    context: Context,
    normalColor: Int,
    focusedColor: Int,
    outlineColor: Int,
    radiusDp: Int,
): StateListDrawable = StateListDrawable().apply {
    addState(
        intArrayOf(android.R.attr.state_pressed),
        hostRoundedBackground(context, focusedColor, radiusDp, outlineColor),
    )
    addState(
        intArrayOf(android.R.attr.state_focused),
        hostRoundedBackground(context, focusedColor, radiusDp, outlineColor),
    )
    addState(
        intArrayOf(),
        hostRoundedBackground(context, normalColor, radiusDp, outlineColor),
    )
}

fun hostSettingsActionButton(
    context: Context,
    text: CharSequence,
    palette: HostSettingsPalette,
    primary: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
): Button = Button(context).apply {
    this.text = text
    setTextColor(
        when {
            primary -> palette.buttonText
            else -> palette.primaryText
        },
    )
    textSize = 15f
    isAllCaps = false
    letterSpacing = 0f
    minWidth = 0
    minHeight = context.dp(TOUCH_TARGET_MIN_DP)
    setPadding(context.dp(16), 0, context.dp(16), 0)
    isFocusable = true
    stateListAnimator = null
    val backgroundColor = when {
        danger -> palette.danger
        primary -> palette.accent
        else -> palette.surfaceElevated
    }
    background = hostSettingsStateBackground(
        context = context,
        normalColor = backgroundColor,
        focusedColor = palette.accentSurface,
        outlineColor = if (primary) palette.accent else palette.outline,
        radiusDp = 8,
    )
    setOnClickListener { onClick() }
}

fun hostSettingsIconButton(
    context: Context,
    iconResource: Int,
    description: String,
    palette: HostSettingsPalette,
    onClick: () -> Unit,
): ImageButton = ImageButton(context).apply {
    setImageResource(iconResource)
    imageTintList = ColorStateList.valueOf(palette.primaryText)
    contentDescription = description
    setPadding(context.dp(12), context.dp(12), context.dp(12), context.dp(12))
    background = hostSettingsStateBackground(
        context = context,
        normalColor = palette.surfaceElevated,
        focusedColor = palette.accentSurface,
        outlineColor = palette.outline,
        radiusDp = 8,
    )
    setOnClickListener { onClick() }
}

/**
 * One selectable row of the three-pane group list.
 *
 * The row follows the head-unit list grammar: title on the start edge, a short note pushed to the
 * end edge, and a trailing chevron. The note describes the group's contents; it is never a current
 * value, because one group holds several independent settings.
 *
 * The whole row is the touch target, and it is at least [minimumHeightDp] tall so a head unit can
 * be operated reliably while driving.
 */
fun hostSettingsGroupRow(
    context: Context,
    title: CharSequence,
    note: CharSequence?,
    palette: HostSettingsPalette,
    metrics: HostSettingsMetrics,
    selected: Boolean,
    minimumHeightDp: Int,
    onClick: () -> Unit,
): LinearLayout = LinearLayout(context).apply {
    id = R.id.host_settings_group_row
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    isClickable = true
    isFocusable = true
    isSelected = selected
    contentDescription = title
    minimumHeight = context.dp(minimumHeightDp)
    setPadding(context.dp(14), context.dp(8), context.dp(8), context.dp(8))
    background = hostSettingsStateBackground(
        context = context,
        normalColor = if (selected) palette.accentSurface else Color.TRANSPARENT,
        focusedColor = palette.accentSurface,
        outlineColor = if (selected) palette.accent else Color.TRANSPARENT,
        radiusDp = 8,
    )
    addView(
        TextView(context).apply {
            text = title
            textSize = metrics.titleSizeSp
            includeFontPadding = false
            letterSpacing = 0f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(if (selected) palette.accentSurfaceText else palette.primaryText)
            if (selected) {
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
        },
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ),
    )
    addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
    note?.takeIf { it.isNotBlank() }?.let { text ->
        addView(
            TextView(context).apply {
                id = R.id.host_settings_group_note
                this.text = text
                // One step below the group title, so the note reads as secondary at a glance.
                textSize = metrics.noteSizeSp
                includeFontPadding = false
                letterSpacing = 0f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.END
                setTextColor(
                    if (selected) palette.accentSurfaceText else palette.secondaryText,
                )
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = context.dp(8) },
        )
    }
    addView(
        ImageView(context).apply {
            setImageResource(R.drawable.ic_settings_chevron_right)
            imageTintList = ColorStateList.valueOf(
                if (selected) palette.accentSurfaceText else palette.secondaryText,
            )
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },
        LinearLayout.LayoutParams(context.dp(18), context.dp(18)),
    )
    setOnClickListener { onClick() }
}

fun hostSettingsDivider(context: Context, color: Int): View =
    View(context).apply { setBackgroundColor(color) }

fun hostSettingsWorkspaceContent(
    context: Context,
    spec: HostLayoutSpec,
    controls: HostSettingsControls,
    buildBlocks: LinearLayout.() -> Unit,
): LinearLayout {
    val blocks = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        buildBlocks()
    }
    return LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(
            context.dp(spec.contentHorizontalPaddingDp),
            context.dp(spec.contentVerticalPaddingDp),
            context.dp(spec.contentHorizontalPaddingDp),
            context.dp(24),
        )
        // No page heading: the rail already marks the active category and the group list marks the
        // active group, so a repeated title would only restate the selection.
        if (spec.usesTwoColumnContent && blocks.childCount > 1) {
            addView(
                buildSettingsColumns(
                    context = context,
                    blocks = blocks,
                    preferredColumnWidthDp =
                        if (spec.isUltraWide720Landscape) 704 else null,
                ),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        } else {
            val availableWidthDp = (
                spec.settingsWorkspaceWidthDp - spec.contentHorizontalPaddingDp * 2
                ).roundToInt()
                .coerceAtLeast(1)
            // The reference content column is 1054dp; a narrower surface uses everything it has.
            val contentWidthDp = minOf(
                HostSettingsMetrics.REFERENCE_CONTENT_WIDTH_DP.toInt(),
                availableWidthDp,
            )
            addView(
                blocks,
                LinearLayout.LayoutParams(
                    context.dp(contentWidthDp),
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    gravity = Gravity.START
                },
            )
        }
    }
}

fun clearHostSettingsListeners(view: View) {
    if (view !is AdapterView<*>) view.setOnClickListener(null)
    if (view is Spinner) view.onItemSelectedListener = null
    if (view is Switch) view.setOnCheckedChangeListener(null)
    if (view is SeekBar) view.setOnSeekBarChangeListener(null)
    if (view is ViewGroup) {
        for (index in 0 until view.childCount) {
            clearHostSettingsListeners(view.getChildAt(index))
        }
    }
}

/** Minimum touch target for any interactive control on a head unit. */
internal const val TOUCH_TARGET_MIN_DP = 44

internal class HostSettingsSeekBar(context: Context) : SeekBar(context) {
    var progressBeforeTouch: Int? = null

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            val initialProgress = progressBeforeTouch
            progressBeforeTouch = null
            if (initialProgress != null) progress = initialProgress
        }
        return super.onTouchEvent(event)
    }
}

class HostSettingsControls(
    private val context: Context,
    val palette: HostSettingsPalette,
    /**
     * The row/type ladder of the surface these controls build.
     *
     * Read through a provider because one settings view outlives window resizes: every rebuild
     * re-reads the ladder for the width the surface now owns.
     */
    private val metricsProvider: () -> HostSettingsMetrics = {
        HostSettingsMetrics.of(
            contentWidthDp = HostSettingsMetrics.REFERENCE_CONTENT_WIDTH_DP,
            heightDp = 720f,
            railWidthDp = 160,
        )
    },
) {
    val metrics: HostSettingsMetrics
        get() = metricsProvider()

    /**
     * One settings group.
     *
     * The reference head-unit surface has no card chrome: a group is a heading followed by rows
     * separated by hairlines. Keeping that grammar means the detail pane reads as one continuous
     * list instead of a stack of floating panels.
     */
    fun section(
        title: CharSequence,
        description: CharSequence? = null,
        build: LinearLayout.() -> Unit,
    ): LinearLayout = LinearLayout(context).apply {
        id = R.id.host_settings_section
        orientation = LinearLayout.VERTICAL
        addView(
            text(title, metrics.sectionTitleSizeSp, palette.primaryText, bold = true).apply {
                setPadding(0, context.dp(14), 0, context.dp(6))
            },
        )
        description?.takeIf { it.isNotBlank() }?.let {
            addView(
                text(it, metrics.noteSizeSp, palette.secondaryText).apply {
                    setPadding(0, 0, 0, context.dp(6))
                },
            )
        }
        val firstRow = childCount
        build()
        // The reference head-unit surface separates consecutive rows with a hairline instead of
        // wrapping them in cards. Inserting the rules after the group is built keeps every row
        // builder free of chrome.
        for (index in (firstRow until childCount - 1).reversed()) {
            addView(
                View(context).apply { setBackgroundColor(dividerColor()) },
                index + 1,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    context.dp(1).coerceAtLeast(1),
                ),
            )
        }
    }

    private fun dividerColor(): Int {
        val outline = palette.outline
        return Color.argb(
            0x33,
            Color.red(outline),
            Color.green(outline),
            Color.blue(outline),
        )
    }

    fun status(
        title: CharSequence,
        value: CharSequence,
        attention: Boolean = false,
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        minimumHeight = context.dp(metrics.rowHeightDp)
        setPadding(0, context.dp(10), 0, context.dp(10))
        addView(text(title, metrics.titleSizeSp, palette.primaryText, bold = true))
        addView(
            text(
                value,
                metrics.noteSizeSp,
                if (attention) palette.warning else palette.secondaryText,
            ).apply {
                setPadding(0, context.dp(6), 0, 0)
            },
        )
    }

    fun toggle(
        label: CharSequence,
        description: CharSequence,
        checked: Boolean,
        onChanged: (Boolean) -> Unit,
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // The whole row toggles. The switch itself is a visual affordance whose touch target is
        // raised to the 44dp minimum so a head unit can be operated while driving.
        isClickable = true
        isFocusable = true
        minimumHeight = context.dp(metrics.rowHeightDp)
        contentDescription = label
        setPadding(0, context.dp(8), 0, context.dp(8))
        val copy = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(label, metrics.titleSizeSp, palette.primaryText))
            addView(
                text(description, metrics.noteSizeSp, palette.secondaryText).apply {
                    setPadding(0, context.dp(4), context.dp(12), 0)
                },
            )
        }
        addView(
            copy,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val control = Switch(context).apply {
            isChecked = checked
            showText = false
            contentDescription = label
            isFocusable = false
            isClickable = false
            minimumWidth = context.dp(TOUCH_TARGET_MIN_DP)
            minimumHeight = context.dp(TOUCH_TARGET_MIN_DP)
            tint(this)
            setOnCheckedChangeListener { _, value -> onChanged(value) }
        }
        addView(
            control,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                context.dp(TOUCH_TARGET_MIN_DP),
            ),
        )
        setOnClickListener {
            control.isChecked = !control.isChecked
        }
    }

    fun <Value : Any> segmented(
        label: CharSequence,
        options: List<Pair<Value, CharSequence>>,
        selected: Value,
        isEnabled: (Value) -> Boolean = { true },
        onSelected: (Value) -> Unit,
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(text(label, 13f, palette.secondaryText, bold = true))
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val buttons = linkedMapOf<Value, Button>()
        var active = selected
        fun refresh() {
            buttons.forEach { (value, button) ->
                styleChoice(button, value == active)
            }
        }
        options.forEachIndexed { index, (value, optionLabel) ->
            val button = Button(context).apply {
                text = optionLabel
                textSize = metrics.noteSizeSp
                isAllCaps = false
                letterSpacing = 0f
                minWidth = 0
                minHeight = context.dp(metrics.actionHeightDp)
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(context.dp(10), 0, context.dp(10), 0)
                contentDescription = optionLabel
                this.isEnabled = isEnabled(value)
                alpha = if (this.isEnabled) 1f else 0.45f
                setOnClickListener {
                    if (!isEnabled(value)) return@setOnClickListener
                    active = value
                    refresh()
                    onSelected(value)
                }
            }
            buttons[value] = button
            row.addView(
                button,
                LinearLayout.LayoutParams(0, context.dp(metrics.actionHeightDp), 1f).apply {
                    if (index > 0) marginStart = context.dp(8)
                },
            )
        }
        refresh()
        addView(
            row,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(8) },
        )
    }

    fun <Value : Any> dropdown(
        label: CharSequence,
        options: List<Pair<Value, CharSequence>>,
        selected: Value,
        onSelected: (Value) -> Unit,
    ): View = LinearLayout(context).apply {
        require(options.isNotEmpty())
        orientation = LinearLayout.VERTICAL
        addView(text(label, 13f, palette.secondaryText, bold = true))
        val values = options.map(Pair<Value, CharSequence>::first)
        val labels = options.map { it.second.toString() }
        var active = selected
        val spinner = Spinner(context).apply {
            contentDescription = label
            isFocusable = true
            background = hostSettingsStateBackground(
                context = context,
                normalColor = palette.surfaceElevated,
                focusedColor = palette.accentSurface,
                outlineColor = palette.outline,
                radiusDp = 8,
            )
            adapter = object : ArrayAdapter<String>(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                labels,
            ) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    style(super.getView(position, convertView, parent))

                override fun getDropDownView(
                    position: Int,
                    convertView: View?,
                    parent: ViewGroup,
                ): View = style(super.getDropDownView(position, convertView, parent))

                private fun style(view: View): View = view.apply {
                    (this as? TextView)?.apply {
                        setTextColor(palette.primaryText)
                        textSize = 15f
                        setPadding(context.dp(14), 0, context.dp(14), 0)
                    }
                    setBackgroundColor(palette.surfaceElevated)
                }
            }
            setSelection(values.indexOf(selected).takeIf { it >= 0 } ?: 0, false)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long,
                ) {
                    val value = values[position]
                    if (value == active) return
                    active = value
                    onSelected(value)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        addView(
            spinner,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.dp(48),
            ).apply { topMargin = context.dp(8) },
        )
    }

    fun <Value : Any> choices(
        label: CharSequence,
        options: List<Pair<Value, CharSequence>>,
        selected: Value,
        horizontal: Boolean = false,
        compact: Boolean = false,
        isEnabled: (Value) -> Boolean = { true },
        onSelected: (Value) -> Unit,
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        if (label.isNotBlank()) {
            addView(text(label, 13f, palette.secondaryText, bold = true))
        }
        val compactRow = compact && options.size <= 3
        val column = LinearLayout(context).apply {
            orientation =
                if (horizontal || compactRow) {
                    LinearLayout.HORIZONTAL
                } else {
                    LinearLayout.VERTICAL
                }
        }
        val buttons = linkedMapOf<Value, Button>()
        fun refresh(active: Value) {
            buttons.forEach { (value, button) -> styleChoice(button, value == active) }
        }
        options.forEachIndexed { index, (value, optionLabel) ->
            val button = Button(context).apply {
                text = optionLabel
                textSize = metrics.noteSizeSp
                gravity =
                    if (compactRow) Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL
                isAllCaps = false
                letterSpacing = 0f
                minWidth = 0
                minHeight = context.dp(metrics.slimRowHeightDp)
                setPadding(context.dp(14), 0, context.dp(14), 0)
                contentDescription = optionLabel
                this.isEnabled = isEnabled(value)
                alpha = if (this.isEnabled) 1f else 0.45f
                setOnClickListener {
                    if (!isEnabled(value)) return@setOnClickListener
                    refresh(value)
                    onSelected(value)
                }
            }
            buttons[value] = button
            column.addView(
                button,
                if (horizontal || compactRow) {
                    LinearLayout.LayoutParams(
                        0,
                        context.dp(metrics.slimRowHeightDp),
                        1f,
                    ).apply {
                        if (index > 0) marginStart = context.dp(6)
                    }
                } else {
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        context.dp(metrics.slimRowHeightDp),
                    ).apply {
                        if (index > 0) topMargin = context.dp(6)
                    }
                },
            )
        }
        refresh(selected)
        addView(
            column,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (label.isNotBlank()) topMargin = context.dp(8)
            },
        )
    }

    fun slider(
        label: CharSequence,
        values: List<Int>,
        selected: Int,
        valueLabel: (Int) -> CharSequence,
        onChanged: (Int) -> Unit,
    ): View = LinearLayout(context).apply {
        require(values.isNotEmpty()) { "Settings slider must have values" }
        orientation = LinearLayout.VERTICAL
        val selectedIndex = values.indexOf(selected).takeIf { it >= 0 } ?: 0
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            text(label, metrics.titleSizeSp, palette.primaryText, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val value = text(
            valueLabel(values[selectedIndex]),
            metrics.noteSizeSp,
            palette.accent,
            bold = true,
        )
        header.addView(value)
        addView(header)
        addView(
            HostSettingsSeekBar(context).apply {
                max = values.lastIndex
                progress = selectedIndex
                splitTrack = false
                progressTintList = ColorStateList.valueOf(palette.accent)
                thumbTintList = ColorStateList.valueOf(palette.accent)
                contentDescription = label
                setOnSeekBarChangeListener(
                    object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(
                            seekBar: SeekBar,
                            progress: Int,
                            fromUser: Boolean,
                        ) {
                            val next = values.getOrNull(progress) ?: return
                            value.text = valueLabel(next)
                            if (fromUser && progressBeforeTouch == null) onChanged(next)
                        }

                        override fun onStartTrackingTouch(seekBar: SeekBar) {
                            progressBeforeTouch = seekBar.progress
                        }

                        override fun onStopTrackingTouch(seekBar: SeekBar) {
                            val initialProgress = progressBeforeTouch
                            progressBeforeTouch = null
                            if (initialProgress != null && seekBar.progress != initialProgress) {
                                values.getOrNull(seekBar.progress)?.let(onChanged)
                            }
                        }
                    },
                )
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(4) },
        )
    }

    fun input(
        label: CharSequence,
        value: String,
        password: Boolean = false,
        numeric: Boolean = false,
        maxLength: Int = 1024,
        onChanged: (String) -> Unit,
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(text(label, 13f, palette.secondaryText, bold = true))
        addView(
            EditText(context).apply {
                filters = arrayOf(android.text.InputFilter.LengthFilter(maxLength))
                setText(value)
                setSelection(text.length)
                textSize = 16f
                setTextColor(palette.primaryText)
                setHintTextColor(palette.secondaryText)
                backgroundTintList = ColorStateList.valueOf(palette.accent)
                minHeight = context.dp(46)
                isSingleLine = true
                inputType = when {
                    numeric -> InputType.TYPE_CLASS_NUMBER
                    password ->
                        InputType.TYPE_CLASS_TEXT or
                            InputType.TYPE_TEXT_VARIATION_PASSWORD or
                            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    else ->
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                }
                addTextChangedListener(afterTextChanged(onChanged))
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(2) },
        )
    }

    fun action(
        label: CharSequence,
        primary: Boolean = false,
        danger: Boolean = false,
        onClick: () -> Unit,
    ): Button = hostSettingsActionButton(
        context = context,
        text = label,
        palette = palette,
        primary = primary,
        danger = danger,
        onClick = onClick,
    ).apply {
        // The reference action is a fixed-width button, not a stretched bar. Several actions sit
        // side by side and stay right-aligned, so one action does not grow to the row width.
        minWidth = context.dp(metrics.actionWidthDp)
        minimumHeight = context.dp(metrics.actionHeightDp)
        textSize = metrics.noteSizeSp
    }

    /**
     * Right-aligned actions that stack when their fixed widths exceed the measured pane.
     */
    fun actionRow(actions: List<View>): View {
        val actionWidth = context.dp(metrics.actionWidthDp)
        val gap = context.dp(12)
        return object : LinearLayout(context) {
            init {
                gravity = Gravity.END
                actions.forEach { addView(it, LayoutParams(actionWidth, LayoutParams.WRAP_CONTENT)) }
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                    Int.MAX_VALUE
                } else {
                    MeasureSpec.getSize(widthMeasureSpec) - paddingStart - paddingEnd
                }.coerceAtLeast(0)
                val stack = childCount * actionWidth + (childCount - 1) * gap > width
                orientation = if (stack) VERTICAL else HORIZONTAL
                for (index in 0 until childCount) {
                    val params = getChildAt(index).layoutParams as LayoutParams
                    params.width = minOf(actionWidth, width)
                    params.topMargin = if (stack && index > 0) gap else 0
                    params.marginStart = if (!stack && index > 0) gap else 0
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
    }

    fun microphoneMeter(state: HostMicrophoneTestUiState): View =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(
                text(
                    state.status,
                    13f,
                    if (state.running) palette.success else palette.secondaryText,
                ),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            row.addView(
                text(
                    context.getString(R.string.host_settings_percent, state.peakPercent),
                    14f,
                    palette.primaryText,
                    bold = true,
                ),
            )
            addView(row)
            addView(
                ProgressBar(
                    context,
                    null,
                    android.R.attr.progressBarStyleHorizontal,
                ).apply {
                    max = 100
                    progress = state.peakPercent.coerceIn(0, 100)
                    progressTintList = ColorStateList.valueOf(palette.accent)
                    progressBackgroundTintList = ColorStateList.valueOf(palette.inactiveTrack)
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    context.dp(10),
                ).apply { topMargin = context.dp(6) },
            )
        }

    fun text(
        value: CharSequence,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
    ): TextView = TextView(context).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        includeFontPadding = false
        letterSpacing = 0f
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun styleChoice(button: Button, selected: Boolean) {
        button.isSelected = selected
        button.setTextColor(
            if (selected) palette.accentSurfaceText else palette.secondaryText,
        )
        button.typeface = Typeface.create(
            if (selected) "sans-serif-medium" else "sans-serif",
            Typeface.NORMAL,
        )
        button.stateListAnimator = null
        button.background = hostSettingsStateBackground(
            context = context,
            normalColor = if (selected) palette.accentSurface else palette.surfaceElevated,
            focusedColor = palette.accentSurface,
            outlineColor = if (selected) palette.accent else palette.outline,
            radiusDp = 8,
        )
    }

    private fun tint(switch: Switch) {
        val thumbColors = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(),
            ),
            intArrayOf(palette.accent, palette.secondaryText),
        )
        val trackColors = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(),
            ),
            intArrayOf(palette.accentTrack, palette.inactiveTrack),
        )
        switch.thumbDrawable?.mutate()?.let { drawable ->
            DrawableCompat.setTintList(drawable, thumbColors)
        }
        switch.trackDrawable?.mutate()?.let { drawable ->
            DrawableCompat.setTintList(drawable, trackColors)
        }
    }

    private fun afterTextChanged(onChanged: (String) -> Unit): TextWatcher =
        object : TextWatcher {
            override fun beforeTextChanged(
                text: CharSequence?,
                start: Int,
                count: Int,
                after: Int,
            ) = Unit

            override fun onTextChanged(
                text: CharSequence?,
                start: Int,
                before: Int,
                count: Int,
            ) = Unit

            override fun afterTextChanged(text: Editable?) {
                onChanged(text?.toString().orEmpty())
            }
        }
}

private fun buildSettingsColumns(
    context: Context,
    blocks: LinearLayout,
    preferredColumnWidthDp: Int? = null,
): LinearLayout {
    val left = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val right = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    var index = 0
    while (blocks.childCount > 0) {
        val child = blocks.getChildAt(0)
        val layoutParams = child.layoutParams
        blocks.removeViewAt(0)
        val target = if (index % 2 == 0) left else right
        target.addView(child, layoutParams)
        index += 1
    }
    return LinearLayout(context).apply {
        id = R.id.host_settings_content_columns
        orientation = LinearLayout.HORIZONTAL
        addView(
            left,
            preferredColumnWidthDp?.let { width ->
                LinearLayout.LayoutParams(
                    context.dp(width),
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            } ?: LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        addView(
            right,
            (preferredColumnWidthDp?.let { width ->
                LinearLayout.LayoutParams(
                    context.dp(width),
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            } ?: LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)).apply {
                marginStart = context.dp(16)
            },
        )
    }
}
