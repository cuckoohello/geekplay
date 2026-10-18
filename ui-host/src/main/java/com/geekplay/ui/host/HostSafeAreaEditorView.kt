package com.geekplay.ui.host

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize

class HostSafeAreaEditorView(
    context: Context,
    accentColor: Int,
    private val onAreaCommitted: (DisplayArea) -> Unit = {},
) : View(context) {
    private enum class Edge {
        LEFT,
        TOP,
        RIGHT,
        BOTTOM,
    }

    private val density = resources.displayMetrics.density
    private val touchRadius = 40f * density
    private val dimPaint = Paint().apply { color = Color.argb(118, 0, 0, 0) }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        strokeWidth = 3f * density
        style = Paint.Style.STROKE
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 255, 255, 255)
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 15f * density * resources.configuration.fontScale
        typeface = android.graphics.Typeface.MONOSPACE
    }

    private var area: DisplayArea? = null
    private var sourceArea: DisplayArea? = null
    private var sourceSize: DisplaySize? = null
    private var activeEdge: Edge? = null
    private var areaChangedDuringGesture = false

    init {
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.host_settings_safe_area_editor)
    }

    fun setArea(value: DisplayArea, sourceSize: DisplaySize) {
        this.sourceSize = sourceSize
        sourceArea = value
        if (width > 0 && height > 0) {
            area = value.scaleFrom(
                source = sourceSize,
                target = DisplaySize(width, height),
            )
            invalidate()
        }
    }

    fun currentAreaForSource(): DisplayArea? {
        sourceArea?.let { return it }
        val current = area ?: return null
        val source = sourceSize ?: return null
        if (width <= 0 || height <= 0) return null
        return current.scaleFrom(DisplaySize(width, height), source)
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width <= 0 || height <= 0) return
        val targetSize = DisplaySize(width, height)
        val source = sourceArea ?: HostSafeAreaEditorPolicy.defaultArea(targetSize)
        val originalSize = sourceSize
        area = if (originalSize != null) {
            source.scaleFrom(originalSize, targetSize)
        } else {
            source.clampTo(targetSize)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val safe = area ?: return
        val width = width.toFloat()
        val height = height.toFloat()
        val left = safe.left.toFloat()
        val top = safe.top.toFloat()
        val right = safe.right.toFloat()
        val bottom = safe.bottom.toFloat()

        canvas.drawRect(0f, 0f, width, top, dimPaint)
        canvas.drawRect(0f, bottom, width, height, dimPaint)
        canvas.drawRect(0f, top, left, bottom, dimPaint)
        canvas.drawRect(right, top, width, bottom, dimPaint)

        canvas.drawRect(left, top, right, bottom, borderPaint)
        canvas.drawLine(left, 0f, left, height, linePaint)
        canvas.drawLine(right, 0f, right, height, linePaint)
        canvas.drawLine(0f, top, width, top, linePaint)
        canvas.drawLine(0f, bottom, width, bottom, linePaint)

        drawLabel(canvas, "x=${safe.left}", left + 8f * density, top + 20f * density)
        drawLabel(canvas, "x=${safe.right}", right + 8f * density, bottom - 8f * density)
        drawLabel(canvas, "y=${safe.top}", left + 8f * density, top - 8f * density)
        drawLabel(canvas, "y=${safe.bottom}", right - 88f * density, bottom + 20f * density)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val safe = area ?: return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeEdge = nearestEdge(event.x, event.y, safe)
                areaChangedDuringGesture = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val edge = activeEdge ?: return true
                val moved = moveEdge(safe, edge, event.x, event.y)
                areaChangedDuringGesture = areaChangedDuringGesture || moved != safe
                area = moved
                val source = sourceSize
                if (source != null && width > 0 && height > 0) {
                    sourceArea = moved.scaleFrom(DisplaySize(width, height), source)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                activeEdge = null
                if (areaChangedDuringGesture) {
                    currentAreaForSource()?.let(onAreaCommitted)
                }
                areaChangedDuringGesture = false
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                activeEdge = null
                areaChangedDuringGesture = false
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun nearestEdge(x: Float, y: Float, safe: DisplayArea): Edge? =
        listOf(
            Edge.LEFT to kotlin.math.abs(x - safe.left),
            Edge.RIGHT to kotlin.math.abs(x - safe.right),
            Edge.TOP to kotlin.math.abs(y - safe.top),
            Edge.BOTTOM to kotlin.math.abs(y - safe.bottom),
        ).filter { it.second <= touchRadius }
            .minByOrNull { it.second }
            ?.first

    private fun moveEdge(
        safe: DisplayArea,
        edge: Edge,
        x: Float,
        y: Float,
    ): DisplayArea {
        val pointX = x.toInt().coerceIn(0, width)
        val pointY = y.toInt().coerceIn(0, height)
        return when (edge) {
            Edge.LEFT -> safe.copy(left = pointX.coerceIn(0, safe.right - 1))
            Edge.TOP -> safe.copy(top = pointY.coerceIn(0, safe.bottom - 1))
            Edge.RIGHT -> safe.copy(right = pointX.coerceIn(safe.left + 1, width))
            Edge.BOTTOM -> safe.copy(bottom = pointY.coerceIn(safe.top + 1, height))
        }
    }

    private fun drawLabel(canvas: Canvas, value: String, x: Float, y: Float) {
        val horizontalMin = 4f * density
        val horizontalMax = (width - textPaint.measureText(value) - 4f * density)
            .coerceAtLeast(horizontalMin)
        val verticalMin = textPaint.textSize + 4f * density
        val verticalMax = (height - 4f * density).coerceAtLeast(verticalMin)
        canvas.drawText(
            value,
            x.coerceIn(horizontalMin, horizontalMax),
            y.coerceIn(verticalMin, verticalMax),
            textPaint,
        )
    }
}

object HostSafeAreaEditorPolicy {
    fun defaultArea(displaySize: DisplaySize): DisplayArea {
        val left = roundFraction(displaySize.widthPixels, 1, 4)
            .coerceIn(0, displaySize.widthPixels - 1)
        val top = roundFraction(displaySize.heightPixels, 1, 4)
            .coerceIn(0, displaySize.heightPixels - 1)
        val right = roundFraction(displaySize.widthPixels, 3, 4)
            .coerceIn(left + 1, displaySize.widthPixels)
        val bottom = roundFraction(displaySize.heightPixels, 3, 4)
            .coerceIn(top + 1, displaySize.heightPixels)
        return DisplayArea(left, top, right, bottom)
    }

    private fun roundFraction(value: Int, numerator: Int, denominator: Int): Int =
        ((value.toLong() * numerator + denominator / 2L) / denominator).toInt()
}
