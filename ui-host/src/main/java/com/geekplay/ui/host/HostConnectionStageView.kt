package com.geekplay.ui.host

import android.content.Context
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
): View = LinearLayout(context).apply {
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
