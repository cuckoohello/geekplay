package com.geekplay.ui.host

import android.content.Context
import android.text.Layout
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Qualitative connection stages; these are not a timed percentage estimate. */
data class HostConnectionStage(val label: CharSequence, val state: State) {
    enum class State { DONE, ACTIVE, PENDING, FAILED }
}

fun hostConnectionStageBlock(
    context: Context,
    palette: HostSettingsPalette,
    stages: List<HostConnectionStage>,
    labelSizeSp: Float,
    /**
     * Row that owns the compact single-row fallback when the ladder does not fit.
     * Defaults to the first ACTIVE/FAILED row; repairs pass their milestone explicitly because
     * "preparing" and "completed" have no active row but still must collapse on narrow screens.
     */
    compactAnchor: Int? = null,
): View = object : LinearLayout(context) {
    init {
        gravity = Gravity.CENTER
        stages.forEach { stage ->
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                val color = when (stage.state) {
                    HostConnectionStage.State.DONE, HostConnectionStage.State.ACTIVE -> palette.accent
                    HostConnectionStage.State.FAILED -> palette.danger
                    HostConnectionStage.State.PENDING -> palette.secondaryText
                }
                addView(TextView(context).apply {
                    text = when (stage.state) {
                        HostConnectionStage.State.DONE -> "✓"
                        HostConnectionStage.State.ACTIVE -> "●"
                        HostConnectionStage.State.FAILED -> "!"
                        HostConnectionStage.State.PENDING -> "○"
                    }
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    textSize = labelSizeSp
                    setTextColor(color)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(context.dp(24), context.dp(32)))
                addView(TextView(context).apply {
                    text = stage.label
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    textSize = labelSizeSp
                    setTextColor(color)
                }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val selected = compactAnchor ?: stages.indexOfFirst {
            it.state == HostConnectionStage.State.ACTIVE || it.state == HostConnectionStage.State.FAILED
        }
        val available = MeasureSpec.getSize(widthMeasureSpec) - paddingStart - paddingEnd
        val widest = stages.indices.maxOfOrNull { index ->
            val row = getChildAt(index) as LinearLayout
            val label = row.getChildAt(1) as TextView
            context.dp(32) + kotlin.math.ceil(Layout.getDesiredWidth(stages[index].label, label.paint)).toInt()
        } ?: 0
        val compact = selected >= 0 && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED &&
            widest * stages.size > available
        for (index in stages.indices) {
            val row = getChildAt(index) as LinearLayout
            row.visibility = if (!compact || index == selected) VISIBLE else GONE
            val label = row.getChildAt(1) as TextView
            val target = if (compact && index == selected) "${index + 1}/${stages.size} · ${stages[index].label}" else stages[index].label
            if (label.text != target) label.text = target
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/**
 * Ladder for a controller repair. Six fixed milestones mirror the firmware script; the backend
 * reports which one is active, so the labels stay host-owned and vendor-neutral.
 */
fun hostRepairStages(
    context: Context,
    repair: HostRepairProgressUiState,
): List<HostConnectionStage> {
    val labels = listOf(
        context.getString(R.string.host_repair_step_verify),
        context.getString(R.string.host_repair_step_backup),
        context.getString(R.string.host_repair_step_stop),
        context.getString(R.string.host_repair_step_write),
        context.getString(R.string.host_repair_step_check),
        context.getString(R.string.host_repair_step_start),
    )
    return labels.mapIndexed { index, label ->
        HostConnectionStage(label, when {
            repair.state == HostRepairStageState.FAILED && index == repair.stepIndex ->
                HostConnectionStage.State.FAILED
            index < repair.stepIndex -> HostConnectionStage.State.DONE
            index == repair.stepIndex -> HostConnectionStage.State.ACTIVE
            else -> HostConnectionStage.State.PENDING
        })
    }
}

fun hostConnectionStages(context: Context, step: HostConnectionStep, failed: Boolean): List<HostConnectionStage> {
    val labels = listOf(
        context.getString(R.string.host_ui_step_device),
        context.getString(R.string.host_ui_step_network),
        context.getString(R.string.host_ui_step_authentication),
        context.getString(R.string.host_ui_step_starting),
    )
    return labels.mapIndexed { index, label ->
        HostConnectionStage(label, when {
            failed && index == step.ordinal -> HostConnectionStage.State.FAILED
            index < step.ordinal -> HostConnectionStage.State.DONE
            index == step.ordinal -> HostConnectionStage.State.ACTIVE
            else -> HostConnectionStage.State.PENDING
        })
    }
}
