package com.geekplay.ui.host

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView

enum class HostHomeStyle(
    val titleSp: Float, val identitySp: Float, val bodySp: Float, val actionSp: Float,
    val edgeDp: Int, val gapDp: Int, val actionWidthDp: Int, val actionHeightDp: Int,
    val footerDp: Int, val compactFooterDp: Int,
) {
    HANDHELD(24f, 18f, 16f, 16f, 16, 12, 176, 48, 44, 28),
    VEHICLE(42f, 32f, 26f, 24f, 28, 20, 272, 60, 60, 40),
}

internal class HostConnectionCard(
    context: Context,
    private val header: View,
    lines: List<TextView>,
    private val footer: View,
    private val minimumActionWidth: () -> Int,
    palette: HostSettingsPalette,
) : ViewGroup(context) {
    private val rows = listOf(header) + lines + footer
    private val natural = IntArray(rows.size)
    private val slots = IntArray(rows.size)
    private val lineGap = context.dp(6)
    private val actionGap = context.dp(10)
    private val compactGap = context.dp(2)

    init {
        background = hostRoundedBackground(context, palette.surface, 16, palette.outline)
        rows.forEach(::addView)
    }

    fun minimumColumnWidth(): Int = paddingLeft + paddingRight + maxOf(minimumActionWidth(), header.hostRequiredWidth())

    fun measureRows(width: Int): IntArray {
        val inner = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        for ((index, row) in rows.withIndex()) {
            if (row.visibility != GONE) row.measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            natural[index] = if (row.visibility == GONE) 0 else row.measuredHeight
        }
        return natural
    }

    private fun gap(index: Int, compact: Boolean) = when {
        index == 0 -> 0
        compact -> compactGap
        index == rows.lastIndex -> actionGap
        else -> lineGap
    }

    fun requiredHeight(heights: IntArray, compact: Boolean = true): Int = paddingTop + paddingBottom +
        heights.indices.sumOf { index -> if (heights[index] > 0) heights[index] + gap(index, compact) else 0 }

    fun sizeTo(width: Int, height: Int, heights: IntArray) {
        heights.copyInto(slots)
        measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val compact = height < requiredHeight(slots, compact = false)
        var cursor = paddingTop + (height - requiredHeight(slots, compact)).coerceAtLeast(0) / 2
        for ((index, row) in rows.withIndex()) {
            if (slots[index] == 0) continue
            cursor += gap(index, compact)
            val rowTop = if (row === footer) height - paddingBottom - slots[index] + (slots[index] - natural[index]) / 2 else cursor
            if (row.visibility != GONE) row.layout(paddingLeft, rowTop, width - paddingRight, rowTop + natural[index])
            cursor += slots[index]
        }
    }
}

internal class HostConnectionPaths(
    context: Context,
    private val wireless: HostConnectionCard,
    private val wired: HostConnectionCard,
    gapDp: Int,
) : ScrollView(context) {
    private val gap = context.dp(gapDp)
    private var viewportHeight = 0
    var preferColumns = false
    private var paired = false
    private val cards = object : ViewGroup(context) {
        init {
            addView(wireless)
            addView(wired)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            if (wireless.visibility == GONE || wired.visibility == GONE) {
                val card = if (wireless.visibility == GONE) wired else wireless
                val rows = card.measureRows(width)
                val height = maxOf(viewportHeight, card.requiredHeight(rows))
                card.sizeTo(width, height, rows)
                paired = false
                setMeasuredDimension(width, height)
                return
            }
            val half = (width - gap).coerceAtLeast(0) / 2
            val otherHalf = (width - gap - half).coerceAtLeast(0)
            val fitsWidths = half >= wireless.minimumColumnWidth() && otherHalf >= wired.minimumColumnWidth()
            val shared = if (fitsWidths) {
                val first = wireless.measureRows(half)
                val second = wired.measureRows(otherHalf)
                IntArray(first.size) { maxOf(first[it], second[it]) }
            } else null
            val pairHeight = shared?.let(wireless::requiredHeight) ?: Int.MAX_VALUE
            paired = preferColumns && pairHeight <= viewportHeight && shared != null
            if (!paired) {
                val first = wireless.measureRows(width)
                val second = wired.measureRows(width)
                val firstHeight = wireless.requiredHeight(first)
                val secondHeight = wired.requiredHeight(second)
                val stackHeight = firstHeight + gap + secondHeight
                paired = shared != null && stackHeight > viewportHeight && pairHeight < stackHeight
                if (!paired) {
                    val height = maxOf(viewportHeight, stackHeight)
                    val extra = height - stackHeight
                    wireless.sizeTo(width, firstHeight + extra / 2, first)
                    wired.sizeTo(width, secondHeight + extra - extra / 2, second)
                    setMeasuredDimension(width, height)
                    return
                }
                wireless.measureRows(half)
                wired.measureRows(otherHalf)
            }
            val height = maxOf(viewportHeight, pairHeight)
            wireless.sizeTo(half, height, requireNotNull(shared))
            wired.sizeTo(otherHalf, height, shared)
            setMeasuredDimension(width, height)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            var offset = 0
            for (card in listOf(wireless, wired)) {
                if (card.visibility == GONE) continue
                val start = if (paired) offset else 0
                val x = if (layoutDirection == LAYOUT_DIRECTION_RTL) width - start - card.measuredWidth else start
                val y = if (paired) 0 else offset
                card.layout(x, y, x + card.measuredWidth, y + card.measuredHeight)
                offset += (if (paired) card.measuredWidth else card.measuredHeight) + gap
            }
        }
    }

    init {
        addView(cards)
        isVerticalScrollBarEnabled = false
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = (MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom).coerceAtLeast(0)
        if (height != viewportHeight) {
            viewportHeight = height
            cards.forceLayout()
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
