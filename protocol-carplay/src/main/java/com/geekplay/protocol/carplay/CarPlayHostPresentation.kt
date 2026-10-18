package com.geekplay.protocol.carplay

import android.view.Surface
import com.geekplay.airplay.AirPlayContact
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.media.host.HostDisplayUpdatePresentation
import com.geekplay.media.host.HostNightModePresentation
import com.geekplay.media.host.HostPointerFrame
import com.geekplay.media.host.HostProtocolPresentation
import com.geekplay.projection.ProtocolId
import com.geekplay.vehicle.DisplaySize
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Host-facing CarPlay presentation adapter.
 *
 * CarPlay retains its multi-contact normalized HID contract; the generic host boundary never
 * learns about AirPlay contacts or CarPlay display renegotiation internals.
 */
class CarPlayHostPresentation(
    private val delegate: CarPlayPresentation,
) : HostProtocolPresentation, HostNightModePresentation, HostDisplayUpdatePresentation {
    override val protocolId: ProtocolId = CARPLAY_PROTOCOL_ID
    private val closed = AtomicBoolean(false)

    override fun replaceSurface(surface: Surface?) {
        if (!closed.get()) delegate.replaceSurface(surface)
    }

    override fun detachSurface(surface: Surface) {
        if (!closed.get()) delegate.detachSurface(surface)
    }

    override fun sendPointerFrame(frame: HostPointerFrame): Boolean {
        if (closed.get()) return false
        val width = frame.width.toDouble()
        val height = frame.height.toDouble()
        return delegate.sendTouch(
            frame.contacts.take(MAX_CONTACTS).mapIndexed { index, contact ->
                AirPlayContact(
                    id = index,
                    x = (contact.x / width).coerceIn(0.0, 1.0),
                    y = (contact.y / height).coerceIn(0.0, 1.0),
                    down = contact.down,
                )
            },
        )
    }

    override fun setNightMode(night: Boolean) {
        if (!closed.get()) delegate.setNightMode(night)
    }

    override fun updateDisplay(size: DisplaySize): Boolean =
        !closed.get() && delegate.updateDisplay(size)

    fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) {
        if (!closed.get()) delegate.setMediaMetricsMonitor(monitor)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) delegate.close()
    }

    private companion object {
        const val MAX_CONTACTS = 2
    }
}
