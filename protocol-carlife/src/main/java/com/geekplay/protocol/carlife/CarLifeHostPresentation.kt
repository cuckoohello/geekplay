package com.geekplay.protocol.carlife

import android.view.Surface
import com.geekplay.media.host.HostPointerFrame
import com.geekplay.media.host.HostProtocolPresentation
import com.geekplay.projection.ProtocolId
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Host-facing CarLife presentation adapter.
 *
 * CarLife's wire format carries at most two contacts and uses content-local pixel coordinates.
 * Slot ownership is maintained by [CarLifeMultiTouchEncoder] so contact-list order does not
 * change the emitted wire slots.
 */
class CarLifeHostPresentation(
    private val delegate: CarLifePresentation,
) : HostProtocolPresentation {
    override val protocolId: ProtocolId = CARLIFE_PROTOCOL_ID
    private val closed = AtomicBoolean(false)
    private val touchEncoder = CarLifeMultiTouchEncoder()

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
        val touches = touchEncoder.encode(frame)
        if (touches.isEmpty()) return false
        var sent = true
        for (touch in touches) {
            sent = delegate.sendTouch(
                action = touch.action,
                viewX = touch.x.toFloat(),
                viewY = touch.y.toFloat(),
                pointerX = touch.pointerX?.toFloat(),
                pointerY = touch.pointerY?.toFloat(),
                viewWidth = frame.width,
                viewHeight = frame.height,
            ) && sent
        }
        return sent
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) delegate.close()
    }
}
