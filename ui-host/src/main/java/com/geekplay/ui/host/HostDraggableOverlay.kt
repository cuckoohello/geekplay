package com.geekplay.ui.host

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout

/** Shared touch behavior for the two debug panels; positions last only for this view's lifetime. */
class HostDraggableOverlay(context: Context) : FrameLayout(context) {
    var maximumWidthPixels = Int.MAX_VALUE
    var maximumHeightPixels = Int.MAX_VALUE
    var dragHandleHeight = Int.MAX_VALUE

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var canDrag = false
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var startX = 0f
    private var startY = 0f
    private var positionX: Float? = null
    private var positionY: Float? = null
    private var layoutParent: View? = null
    private val parentLayoutListener = OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> keepInsideParent() }

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec).coerceAtMost(maximumWidthPixels)
        val height = MeasureSpec.getSize(heightMeasureSpec).coerceAtMost(maximumHeightPixels)
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.getMode(widthMeasureSpec)),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.getMode(heightMeasureSpec)))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        layoutParent = parent as? View
        layoutParent?.addOnLayoutChangeListener(parentLayoutListener)
    }

    override fun onDetachedFromWindow() {
        layoutParent?.removeOnLayoutChangeListener(parentLayoutListener)
        layoutParent = null
        super.onDetachedFromWindow()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        keepInsideParent()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) beginGesture(event)
        if (event.actionMasked == MotionEvent.ACTION_MOVE && canDrag && movedBeyondSlop(event)) {
            dragging = true
            parent.requestDisallowInterceptTouchEvent(true)
        }
        return dragging
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> beginGesture(event)
            MotionEvent.ACTION_MOVE -> {
                if (canDrag && movedBeyondSlop(event)) dragging = true
                if (dragging) {
                    parent.requestDisallowInterceptTouchEvent(true)
                    positionX = startX + event.rawX - downX
                    positionY = startY + event.rawY - downY
                    keepInsideParent()
                    isPressed = false
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasDragging = dragging
                dragging = false
                canDrag = false
                if (wasDragging) {
                    val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                    try { super.onTouchEvent(cancel) } finally { cancel.recycle() }
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun beginGesture(event: MotionEvent) {
        canDrag = event.y < dragHandleHeight
        dragging = false
        downX = event.rawX
        downY = event.rawY
        startX = x
        startY = y
    }

    private fun movedBeyondSlop(event: MotionEvent): Boolean {
        val dx = event.rawX - downX
        val dy = event.rawY - downY
        return dx * dx + dy * dy > touchSlop * touchSlop
    }

    private fun keepInsideParent() {
        val owner = parent as? View ?: return
        val desiredX = positionX ?: return
        val desiredY = positionY ?: return
        val minX = owner.paddingLeft.toFloat()
        val minY = owner.paddingTop.toFloat()
        val nextX = desiredX.coerceIn(minX, (owner.width - owner.paddingRight - width).toFloat().coerceAtLeast(minX))
        val nextY = desiredY.coerceIn(minY, (owner.height - owner.paddingBottom - height).toFloat().coerceAtLeast(minY))
        positionX = nextX
        positionY = nextY
        translationX = nextX - left
        translationY = nextY - top
    }
}
