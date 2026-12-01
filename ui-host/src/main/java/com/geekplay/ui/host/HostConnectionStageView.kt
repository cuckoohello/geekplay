package com.geekplay.ui.host

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Progress ring for a connection attempt.
 *
 * The ring is drawn, not composed from an image, so it keeps a crisp edge at every density and can
 * carry the step number (or the attention glyph) in its core. Colour is supplied by the caller so
 * the ring stays on the product palette.
 */
class HostConnectionStageRingView(
    context: Context,
    private val ringColor: Int,
    private val trackColor: Int,
    private val coreColor: Int,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val coreTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create(
            "sans-serif-medium",
            android.graphics.Typeface.NORMAL,
        )
    }
    private val bounds = RectF()

    var progress: Float = 0.25f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var coreText: String? = null
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height).toFloat()
        if (size <= 0f) return
        val stroke = size * 0.085f
        paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.ROUND
        bounds.set(
            stroke / 2f + (width - size) / 2f,
            stroke / 2f + (height - size) / 2f,
            stroke / 2f + (width + size) / 2f,
            stroke / 2f + (height + size) / 2f,
        )
        paint.color = trackColor
        canvas.drawArc(bounds, 0f, 360f, false, paint)
        paint.color = ringColor
        canvas.drawArc(bounds, -90f, 360f * progress, false, paint)

        corePaint.color = coreColor
        val coreRadius = size * 0.33f
        canvas.drawCircle(width / 2f, height / 2f, coreRadius, corePaint)
        val text = coreText
        if (!text.isNullOrEmpty()) {
            coreTextPaint.color = ringColor
            coreTextPaint.textSize = size * 0.26f
            val baseline = height / 2f - (coreTextPaint.descent() + coreTextPaint.ascent()) / 2f
            canvas.drawText(text, width / 2f, baseline, coreTextPaint)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = resolveSize(suggestedMinimumWidth.coerceAtLeast(48), widthMeasureSpec)
        setMeasuredDimension(size, size)
    }
}

/**
 * One of the four connection stages.
 *
 * Stages are a fixed, protocol-neutral vocabulary: the phone is chosen, the transport is
 * established, the session is authenticated, and presentation starts. A protocol reports progress
 * into these stages rather than inventing its own progress UI.
 */
data class HostConnectionStage(
    val label: CharSequence,
    val state: State,
) {
    enum class State { DONE, ACTIVE, PENDING, FAILED }
}

/**
 * Ring, four stages and their connector line.
 *
 * The whole block is one view so a settings-free connecting screen can place it above the stage
 * copy without a second layout pass.
 */
fun hostConnectionStageBlock(
    context: Context,
    palette: HostSettingsPalette,
    stages: List<HostConnectionStage>,
    progress: Float,
    coreText: String?,
    attention: Boolean,
    ringSizeDp: Int,
    labelSizeSp: Float,
): View = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    gravity = Gravity.CENTER_HORIZONTAL
    val ring = HostConnectionStageRingView(
        context = context,
        ringColor = if (attention) palette.danger else palette.accent,
        trackColor = palette.inactiveTrack,
        coreColor = palette.surfaceElevated,
    ).apply {
        this.progress = progress
        this.coreText = coreText
    }
    addView(
        ring,
        LinearLayout.LayoutParams(context.dp(ringSizeDp), context.dp(ringSizeDp)),
    )
    addView(
        buildStageRow(context, palette, stages, labelSizeSp),
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = context.dp(20) },
    )
}

private fun buildStageRow(
    context: Context,
    palette: HostSettingsPalette,
    stages: List<HostConnectionStage>,
    labelSizeSp: Float,
): View = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.TOP
    stages.forEachIndexed { index, stage ->
        if (index > 0) {
            addView(
                View(context).apply {
                    setBackgroundColor(
                        if (stages[index - 1].state == HostConnectionStage.State.DONE) {
                            palette.accent
                        } else {
                            palette.inactiveTrack
                        },
                    )
                },
                LinearLayout.LayoutParams(context.dp(44), context.dp(2)).apply {
                    topMargin = context.dp(18)
                    marginStart = context.dp(6)
                    marginEnd = context.dp(6)
                },
            )
        }
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(
                    TextView(context).apply {
                        text = when (stage.state) {
                            HostConnectionStage.State.DONE -> "✓"
                            HostConnectionStage.State.FAILED -> "!"
                            else -> (index + 1).toString()
                        }
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        textSize = labelSizeSp
                        setTextColor(
                            when (stage.state) {
                                HostConnectionStage.State.ACTIVE -> palette.buttonText
                                HostConnectionStage.State.FAILED -> palette.danger
                                HostConnectionStage.State.DONE -> palette.accentSurfaceText
                                HostConnectionStage.State.PENDING -> palette.secondaryText
                            },
                        )
                        background = hostRoundedBackground(
                            context = context,
                            color = when (stage.state) {
                                HostConnectionStage.State.ACTIVE -> palette.accent
                                HostConnectionStage.State.DONE -> palette.accentSurface
                                HostConnectionStage.State.FAILED -> palette.surfaceElevated
                                HostConnectionStage.State.PENDING -> palette.surfaceElevated
                            },
                            radiusDp = 16,
                            strokeColor = when (stage.state) {
                                HostConnectionStage.State.ACTIVE -> palette.accent
                                HostConnectionStage.State.DONE -> palette.accent
                                HostConnectionStage.State.FAILED -> palette.danger
                                HostConnectionStage.State.PENDING -> palette.inactiveTrack
                            },
                        )
                    },
                    LinearLayout.LayoutParams(context.dp(32), context.dp(32)),
                )
                addView(
                    TextView(context).apply {
                        text = stage.label
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        maxLines = 1
                        textSize = labelSizeSp
                        setTextColor(
                            when (stage.state) {
                                HostConnectionStage.State.ACTIVE -> palette.accent
                                HostConnectionStage.State.DONE -> palette.primaryText
                                HostConnectionStage.State.FAILED -> palette.danger
                                HostConnectionStage.State.PENDING -> palette.secondaryText
                            },
                        )
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = context.dp(8) },
                )
            },
        )
    }
}

/**
 * Maps the host's connection phase and stage copy onto the four fixed stages.
 *
 * The mapping is intentionally coarse: the host does not own protocol internals, so it only needs
 * to know which of the four user-visible stages a session is currently in.
 */
fun hostConnectionStages(
    context: Context,
    step: HostConnectionStep,
    failed: Boolean,
): List<HostConnectionStage> {
    val labels = listOf(
        context.getString(R.string.host_ui_step_device),
        context.getString(R.string.host_ui_step_network),
        context.getString(R.string.host_ui_step_authentication),
        context.getString(R.string.host_ui_step_starting),
    )
    val activeIndex = step.ordinal
    return labels.mapIndexed { index, label ->
        HostConnectionStage(
            label = label,
            state = when {
                failed && index == activeIndex -> HostConnectionStage.State.FAILED
                index < activeIndex -> HostConnectionStage.State.DONE
                index == activeIndex -> HostConnectionStage.State.ACTIVE
                else -> HostConnectionStage.State.PENDING
            },
        )
    }
}

/** Fraction of the ring that is filled for the reported step. */
fun hostConnectionStepFraction(step: HostConnectionStep): Float =
    (step.ordinal + 1f) / HostConnectionStep.entries.size
