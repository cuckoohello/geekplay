package com.geekplay.protocol.carlife

import android.view.MotionEvent
import android.view.Surface
import com.geekplay.media.host.HostPointerAction
import com.geekplay.media.host.HostPointerFrame
import com.geekplay.media.host.HostProtocolPresentation
import com.geekplay.projection.ProtocolId
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Host-facing CarLife presentation adapter.
 *
 * CarLife's wire format is single-contact and uses content-local pixel coordinates. Additional
 * contacts remain a host gesture concern and are never collapsed into an arbitrary wire target.
 */
class CarLifeHostPresentation(
    private val delegate: CarLifePresentation,
) : HostProtocolPresentation {
    override val protocolId: ProtocolId = CARLIFE_PROTOCOL_ID
    private val closed = AtomicBoolean(false)

    fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) {
        if (!closed.get()) delegate.setMediaMetricsMonitor(monitor)
    }

    override fun replaceSurface(surface: Surface?) {
        if (!closed.get()) delegate.replaceSurface(surface)
    }

    override fun detachSurface(surface: Surface) {
        if (!closed.get()) delegate.detachSurface(surface)
    }

    override fun sendPointerFrame(frame: HostPointerFrame): Boolean {
        if (closed.get()) return false
        val action = frame.action.toMotionAction() ?: return false
        val contact = frame.contacts.firstOrNull() ?: return action == MotionEvent.ACTION_CANCEL &&
            delegate.sendTouch(
                action = action,
                viewX = 0f,
                viewY = 0f,
                viewWidth = frame.width,
                viewHeight = frame.height,
            )
        return delegate.sendTouch(
            action = action,
            viewX = contact.x.coerceIn(0f, frame.width.toFloat()),
            viewY = contact.y.coerceIn(0f, frame.height.toFloat()),
            viewWidth = frame.width,
            viewHeight = frame.height,
        )
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) delegate.close()
    }

    private fun HostPointerAction.toMotionAction(): Int? =
        when (this) {
            HostPointerAction.DOWN -> MotionEvent.ACTION_DOWN
            HostPointerAction.MOVE -> MotionEvent.ACTION_MOVE
            HostPointerAction.UP -> MotionEvent.ACTION_UP
            HostPointerAction.CANCEL -> MotionEvent.ACTION_CANCEL
            HostPointerAction.POINTER_DOWN,
            HostPointerAction.POINTER_UP,
            HostPointerAction.OTHER,
            -> null
        }
}
