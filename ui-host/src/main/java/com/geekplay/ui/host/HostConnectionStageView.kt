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
): View = object : LinearLayout(context) {
    init {
        gravity = Gravity.CENTER
        stages.forEachIndexed { index, stage ->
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
                }, LinearLayout.LayoutParams(-2, -2))
                addView(TextView(context).apply {
                    text = stage.label
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    textSize = labelSizeSp
                    setTextColor(color)
                }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = if (index == 0) 0 else context.dp(16) })
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val selected = stages.indexOfFirst {
            it.state == HostConnectionStage.State.ACTIVE || it.state == HostConnectionStage.State.FAILED
        }
        val available = MeasureSpec.getSize(widthMeasureSpec) - paddingStart - paddingEnd
        val required = stages.indices.sumOf { index ->
            val row = getChildAt(index) as LinearLayout
            val label = row.getChildAt(1) as TextView
            val icon = row.getChildAt(0) as TextView
            icon.hostRequiredWidth() + context.dp(if (index == 0) 8 else 24) + kotlin.math.ceil(Layout.getDesiredWidth(stages[index].label, label.paint)).toInt()
        }
        val compact = MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED &&
            required > available
        for (index in stages.indices) {
            val row = getChildAt(index) as LinearLayout
            (row.layoutParams as LayoutParams).apply {
                marginStart = if (!compact && index > 0) context.dp(16) else 0
                resolveLayoutDirection(layoutDirection)
            }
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
