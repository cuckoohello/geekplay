package com.geekplay.ui.host

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.StateListDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.method.PasswordTransformationMethod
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
import android.widget.AbsListView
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
            danger -> palette.danger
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

internal fun View.hostRequiredWidth(): Int {
    val unconstrained = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    measure(unconstrained, unconstrained)
    return measuredWidth
}

/** Keep the same actions and order when an inline row no longer fits. */
internal fun hostMeasuredActions(
    context: Context,
    actions: List<View>,
    preferredWidth: Int = 0,
    alignment: Int = Gravity.END,
): LinearLayout = object : LinearLayout(context) {
    init {
        gravity = alignment
        actions.forEach { addView(it, LayoutParams(preferredWidth, LayoutParams.WRAP_CONTENT)) }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE
            else (MeasureSpec.getSize(widthMeasureSpec) - paddingStart - paddingEnd).coerceAtLeast(0)
        val visible = actions.filter { it.visibility != View.GONE }
        val widths = visible.map { maxOf(preferredWidth, it.hostRequiredWidth()) }
        val gap = context.dp(12)
        val stacked = widths.sum() + (visible.size - 1).coerceAtLeast(0) * gap > available
        orientation = if (stacked) VERTICAL else HORIZONTAL
        visible.forEachIndexed { index, action ->
            val params = action.layoutParams as LayoutParams
            params.width = minOf(widths[index], available)
            params.marginStart = if (stacked || index == 0) 0 else gap
            params.topMargin = if (stacked && index > 0) gap else 0
            params.resolveLayoutDirection(layoutDirection)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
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
 * Title and summary are stacked; summaries can wrap without losing content to an ellipsis.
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
    orientation = LinearLayout.VERTICAL
    gravity = Gravity.CENTER_VERTICAL
    isClickable = true
    isFocusable = true
    isSelected = selected
    contentDescription = listOfNotNull(title, note).joinToString(", ")
    minimumHeight = context.dp(minimumHeightDp)
    setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
    background = hostSettingsStateBackground(
        context = context,
        normalColor = if (selected) palette.accentSurface else Color.TRANSPARENT,
        focusedColor = palette.accentSurface,
        outlineColor = Color.TRANSPARENT,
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
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        },
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ),
    )
    note?.takeIf { it.isNotBlank() }?.let { text ->
        addView(
            TextView(context).apply {
                id = R.id.host_settings_group_note
                this.text = text
                // One step below the group title, so the note reads as secondary at a glance.
                textSize = metrics.noteSizeSp
                includeFontPadding = false
                letterSpacing = 0f
                ellipsize = null
                gravity = Gravity.START
                setTextColor(
                    palette.secondaryText,
                )
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(4) },
        )
    }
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
            context.dp((24 * controls.metrics.scale).roundToInt().coerceAtLeast(12)),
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
            addView(
                blocks,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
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

internal class HostSettingsSpinner(context: Context) : Spinner(context) {
    private var activeIndex = 0
    var onValueSelected: ((Int) -> Unit)? = null
    var onLockedTap: (() -> Unit)? = null

    init {
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position == activeIndex) return
                activeIndex = position
                onValueSelected?.invoke(position)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    fun updateSelection(index: Int) {
        // Leave a pending user selection intact until Android delivers its callback.
        if (index == activeIndex) return
        activeIndex = index
        setSelection(index, false)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        if (enabled) onLockedTap = null
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) {
            if (event.actionMasked == MotionEvent.ACTION_UP) onLockedTap?.invoke()
            return true
        }
        return super.dispatchTouchEvent(event)
    }
}

internal class HostSettingsSegmented<Value : Any>(
    context: Context,
    private val options: List<Pair<Value, CharSequence>>,
    selected: Value,
    private val optionEnabled: (Value) -> Boolean,
    private val onSelected: (Value) -> Unit,
    private val style: (Button, Boolean) -> Unit,
    textSizeSp: Float,
    actionHeightDp: Int,
) : LinearLayout(context) {
    private val buttons = linkedMapOf<Value, Button>()
    private var active = selected

    init {
        orientation = HORIZONTAL
        isBaselineAligned = false
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        options.forEachIndexed { index, (value, label) ->
            val button = Button(context).apply {
                text = label
                textSize = textSizeSp
                isAllCaps = false
                minWidth = 0
                minHeight = context.dp(actionHeightDp)
                includeFontPadding = false
                setPadding(context.dp(10), 0, context.dp(10), 0)
                contentDescription = label
                setOnClickListener {
                    if (!optionEnabled(value) || value == active) return@setOnClickListener
                    active = value
                    renderSelection()
                    onSelected(value)
                }
            }
            buttons[value] = button
            addView(button, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (index > 0) marginStart = context.dp(6)
            })
        }
        renderSelection()
    }

    fun updateSelection(value: Value) {
        if (value != active) active = value
        renderSelection()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        renderSelection()
    }

    private fun renderSelection() {
        buttons.forEach { (value, button) ->
            button.isEnabled = this.isEnabled && optionEnabled(value)
            style(button, value == active)
        }
    }
}

class HostSettingsControls(
    private val context: Context,
    var palette: HostSettingsPalette,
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
    private val sectionHeadingsVisible: () -> Boolean = { true },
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
        if (sectionHeadingsVisible()) addView(
            text(title, metrics.sectionTitleSizeSp, palette.primaryText, bold = true).apply {
                setPadding(0, context.dp(14), 0, context.dp(6))
            },
        )
        description?.takeIf { sectionHeadingsVisible() && it.isNotBlank() }?.let {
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
            0x99,
            Color.red(outline),
            Color.green(outline),
            Color.blue(outline),
        )
    }

    fun status(
        title: CharSequence,
        value: CharSequence,
        attention: Boolean = false,
    ): View = settingRow(
        label = title,
        control = text(value, metrics.titleSizeSp, if (attention) palette.warning else palette.secondaryText).apply {
            gravity = Gravity.END
        },
    )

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
        val inset = context.dp((8 * metrics.scale).roundToInt().coerceAtLeast(4))
        setPadding(0, inset, 0, inset)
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
            thumbDrawable = android.graphics.drawable.InsetDrawable(
                android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(palette.secondaryText)
                    val diameter = context.dp((28 * metrics.scale).roundToInt().coerceAtLeast(20))
                    setSize(diameter, diameter)
                }, context.dp((4 * metrics.scale).roundToInt().coerceAtLeast(2)),
            )
            trackDrawable = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = context.dp((18 * metrics.scale).roundToInt().coerceAtLeast(12)).toFloat()
                setColor(palette.inactiveTrack)
                setSize(context.dp((60 * metrics.scale).roundToInt().coerceAtLeast(44)), context.dp((36 * metrics.scale).roundToInt().coerceAtLeast(24)))
            }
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
            if (isEnabled && control.isEnabled) control.isChecked = !control.isChecked
        }
    }

    fun settingRow(
        label: CharSequence,
        control: View,
        description: CharSequence? = null,
        controlWidthDp: Int? = null,
    ): LinearLayout = object : LinearLayout(context) {
        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(metrics.rowHeightDp)
            val inset = context.dp((12 * metrics.scale).roundToInt().coerceAtLeast(6))
            setPadding(0, inset, 0, inset)
            val copy = LinearLayout(context).apply {
                orientation = VERTICAL
                addView(text(label, metrics.titleSizeSp, palette.primaryText, bold = true))
                description?.takeIf { it.isNotBlank() }?.let {
                    addView(text(it, metrics.noteSizeSp, palette.secondaryText))
                }
            }
            addView(copy, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(control, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val widthMode = MeasureSpec.getMode(widthMeasureSpec)
            val width = MeasureSpec.getSize(widthMeasureSpec) - paddingStart - paddingEnd
            val copyView = getChildAt(0) as LinearLayout
            val titleView = copyView.getChildAt(0)
            val contentView = getChildAt(1)
            val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            titleView.measure(unspecified, unspecified)
            contentView.measure(unspecified, unspecified)
            val preferredControlWidth = controlWidthDp?.let(context::dp) ?: contentView.measuredWidth
            val gap = context.dp(24)
            // Measure the actual pair before deciding whether the row needs a second line.
            val stacked = widthMode != MeasureSpec.UNSPECIFIED &&
                titleView.measuredWidth + gap + preferredControlWidth > width
            orientation = if (stacked) VERTICAL else HORIZONTAL
            val copy = getChildAt(0).layoutParams as LayoutParams
            copy.width = if (stacked) LayoutParams.MATCH_PARENT else if (widthMode == MeasureSpec.UNSPECIFIED) LayoutParams.WRAP_CONTENT else 0
            copy.weight = if (stacked || widthMode == MeasureSpec.UNSPECIFIED) 0f else 1f
            val action = getChildAt(1).layoutParams as LayoutParams
            action.width = if (stacked) LayoutParams.MATCH_PARENT else preferredControlWidth
            action.marginStart = if (stacked) 0 else gap
            action.topMargin = if (stacked) context.dp(8) else 0
            action.resolveLayoutDirection(layoutDirection)
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    /** Shared value-and-action layout; neither child competes for a fixed control slot. */
    fun valueActionRow(label: CharSequence, value: TextView, action: View): LinearLayout {
        value.gravity = Gravity.END
        val content = object : LinearLayout(context) {
            init {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                addView(value, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
                addView(action, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                value.measure(unspecified, unspecified)
                action.measure(unspecified, unspecified)
                val available = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                    Int.MAX_VALUE
                } else MeasureSpec.getSize(widthMeasureSpec) - paddingStart - paddingEnd
                val gap = context.dp(12)
                val stack = value.measuredWidth + action.measuredWidth + gap > available
                orientation = if (stack) VERTICAL else HORIZONTAL
                val valueParams = value.layoutParams as LayoutParams
                valueParams.width = if (stack) LayoutParams.MATCH_PARENT else LayoutParams.WRAP_CONTENT
                val actionParams = action.layoutParams as LayoutParams
                actionParams.width = if (stack) minOf(action.measuredWidth, available.coerceAtLeast(0)) else LayoutParams.WRAP_CONTENT
                actionParams.marginStart = if (stack) 0 else gap
                actionParams.topMargin = if (stack) gap else 0
                // Old Android needs relative margins resolved before the intrinsic-size pass.
                actionParams.resolveLayoutDirection(layoutDirection)
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
        return settingRow(label, content)
    }

    private fun choiceControlWidthDp(labels: List<CharSequence>, slots: Int, paddingDp: Int): Int {
        val paint = text("", metrics.noteSizeSp, palette.primaryText, bold = true).paint
        val widest = labels.maxOfOrNull { paint.measureText(it.toString()) } ?: 0f
        val required = (widest + context.dp(paddingDp)) * slots + context.dp(6) * (slots - 1)
        return maxOf((330 * metrics.scale).toInt(), kotlin.math.ceil(required / context.resources.displayMetrics.density).toInt())
    }

    fun <Value : Any> segmented(
        label: CharSequence,
        options: List<Pair<Value, CharSequence>>,
        selected: Value,
        isEnabled: (Value) -> Boolean = { true },
        tag: Any? = null,
        onSelected: (Value) -> Unit,
    ): View {
        val control = HostSettingsSegmented(
            context = context,
            options = options,
            selected = selected,
            optionEnabled = isEnabled,
            onSelected = onSelected,
            style = ::styleChoice,
            textSizeSp = metrics.noteSizeSp,
            actionHeightDp = metrics.actionHeightDp,
        ).apply { this.tag = tag }
        return settingRow(
            label,
            control,
            controlWidthDp = choiceControlWidthDp(options.map { it.second }, options.size, 20),
        )
    }

    fun <Value : Any> dropdown(
        label: CharSequence,
        options: List<Pair<Value, CharSequence>>,
        selected: Value,
        description: CharSequence? = null,
        onSelected: (Value) -> Unit,
    ): View {
        require(options.isNotEmpty())
        val spinner = HostSettingsSpinner(context).apply {
            contentDescription = label
            minimumHeight = context.dp(metrics.actionHeightDp)
            background = hostSettingsStateBackground(
                context, palette.surfaceElevated, palette.accentSurface, palette.outline, 8,
            )
            val selectedIndex = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
            adapter = object : ArrayAdapter<String>(
                context, android.R.layout.simple_spinner_dropdown_item, options.map { it.second.toString() },
            ) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    style(super.getView(position, convertView, parent), true, false)
                override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                    style(
                        super.getDropDownView(position, convertView, parent),
                        false,
                        position == selectedIndex,
                    )
                private fun style(
                    view: View,
                    showArrow: Boolean,
                    selected: Boolean,
                ): View = view.apply {
                    minimumHeight = context.dp(metrics.actionHeightDp)
                    if (!showArrow) {
                        layoutParams = AbsListView.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            context.dp(metrics.actionHeightDp),
                        )
                    }
                    (this as? TextView)?.apply {
                        setTextColor(if (selected) palette.accentSurfaceText else palette.primaryText)
                        textSize = metrics.noteSizeSp
                        typeface = Typeface.create(
                            "sans-serif",
                            if (selected) Typeface.BOLD else Typeface.NORMAL,
                        )
                        setPadding(context.dp(14), context.dp(6), context.dp(14), context.dp(6))
                        val arrow = if (showArrow) androidx.core.content.ContextCompat.getDrawable(context, R.drawable.ic_dropdown_arrow)?.mutate()?.apply {
                            DrawableCompat.setTint(this, palette.secondaryText)
                            setBounds(0, 0, context.dp(24), context.dp(24))
                        } else null
                        setCompoundDrawablesRelative(null, null, arrow, null)
                    }
                    setBackgroundColor(
                        if (selected) palette.accentSurface else palette.surfaceElevated,
                    )
                }
            }
            updateSelection(selectedIndex)
            onValueSelected = { position -> options.getOrNull(position)?.let { onSelected(it.first) } }
            applyHostDropdownPopup(context, palette)
        }
        return settingRow(label, spinner, description,
            controlWidthDp = choiceControlWidthDp(options.map { it.second }, 1, 60))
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
    ): View {
        val editor = EditText(context).apply {
            filters = arrayOf(android.text.InputFilter.LengthFilter(maxLength))
            setText(value)
            setSelection(text.length)
            textSize = metrics.noteSizeSp
            setTextColor(palette.primaryText)
            setHintTextColor(palette.secondaryText)
            background = hostSettingsStateBackground(
                context, palette.surfaceElevated, palette.accentSurface, palette.outline, 8,
            )
            setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(8))
            minHeight = context.dp(metrics.actionHeightDp)
            contentDescription = label
            isSingleLine = true
            inputType = when {
                numeric -> InputType.TYPE_CLASS_NUMBER
                password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
        }
        var lastValue = editor.text.toString()
        editor.addTextChangedListener(afterTextChanged { next ->
            if (next != lastValue) {
                lastValue = next
                onChanged(next)
            }
        })
        val control = if (password) LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(editor, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(ImageButton(context).apply {
                setImageResource(R.drawable.ic_host_visibility)
                imageTintList = ColorStateList.valueOf(palette.secondaryText)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(context.dp(10), context.dp(10), context.dp(10), context.dp(10))
                background = hostSettingsStateBackground(context, Color.TRANSPARENT, palette.accentSurface, Color.TRANSPARENT, 8)
                contentDescription = context.getString(R.string.host_settings_show_password)
                setOnClickListener {
                    val start = editor.selectionStart
                    val end = editor.selectionEnd
                    val hide = editor.transformationMethod == null
                    editor.transformationMethod = if (hide) PasswordTransformationMethod.getInstance() else null
                    if (start >= 0 && end >= 0) editor.setSelection(start, end)
                    setImageResource(if (hide) R.drawable.ic_host_visibility else R.drawable.ic_host_visibility_off)
                    contentDescription = context.getString(if (hide) R.string.host_settings_show_password else R.string.host_settings_hide_password)
                }
            }, LinearLayout.LayoutParams(context.dp(TOUCH_TARGET_MIN_DP), context.dp(metrics.actionHeightDp)).apply {
                marginStart = context.dp(6)
            })
        } else editor
        return settingRow(label, control, controlWidthDp = (330 * metrics.scale).toInt())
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

    fun actionRow(actions: List<View>): View = hostMeasuredActions(context, actions, context.dp(metrics.actionWidthDp))

    fun microphoneMeter(state: HostMicrophoneTestUiState): HostMicrophoneMeter =
        HostMicrophoneMeter(context, this).apply { render(state) }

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
            intArrayOf(palette.buttonText, palette.secondaryText),
        )
        val trackColors = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(),
            ),
            intArrayOf(palette.accent, palette.inactiveTrack),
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

class HostMicrophoneMeter(context: Context, private val controls: HostSettingsControls) : LinearLayout(context) {
    private val palette = controls.palette
    private val status = controls.text("", controls.metrics.noteSizeSp, palette.secondaryText)
    private val value = controls.text("", controls.metrics.noteSizeSp, palette.primaryText, bold = true)
    private val level = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(palette.accent)
        progressBackgroundTintList = ColorStateList.valueOf(palette.inactiveTrack)
    }

    init {
        orientation = VERTICAL
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(status, LayoutParams(0, -2, 1f))
            addView(value)
        })
        addView(level, LayoutParams(-1, context.dp(10)).apply { topMargin = context.dp(6) })
    }

    fun render(state: HostMicrophoneTestUiState) {
        status.text = state.status
        status.setTextColor(if (state.running) palette.success else palette.secondaryText)
        value.text = context.getString(R.string.host_settings_percent, state.peakPercent)
        level.progress = state.peakPercent.coerceIn(0, 100)
    }
}
