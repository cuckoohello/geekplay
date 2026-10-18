package com.geekplay.media.host

import android.view.Surface
import com.geekplay.projection.ProtocolId
import com.geekplay.vehicle.DisplaySize
import java.io.Closeable
import java.util.Collections

enum class HostPointerAction {
    DOWN,
    POINTER_DOWN,
    MOVE,
    POINTER_UP,
    UP,
    CANCEL,
    OTHER,
}

/**
 * One contact in host-view coordinates. Protocol adapters decide whether they support one or
 * several contacts and how those coordinates map onto their wire representation.
 */
data class HostPointerContact(
    val id: Int,
    val x: Float,
    val y: Float,
    val down: Boolean,
)

/**
 * Immutable pointer snapshot owned by the host presentation boundary.
 *
 * Android MotionEvent never crosses this boundary. The content rectangle has already been
 * translated to a local [0, width] × [0, height] coordinate space by the UI host.
 */
class HostPointerFrame(
    val action: HostPointerAction,
    val width: Int,
    val height: Int,
    contacts: List<HostPointerContact>,
) {
    val contacts: List<HostPointerContact> =
        Collections.unmodifiableList(ArrayList(contacts))

    init {
        require(width > 0 && height > 0)
        require(this.contacts.map(HostPointerContact::id).distinct().size == this.contacts.size) {
            "Duplicate host pointer contact ID"
        }
        require(this.contacts.all { it.x.isFinite() && it.y.isFinite() }) {
            "Host pointer coordinates must be finite"
        }
    }

    companion object {
        fun cancel(width: Int = 1, height: Int = 1): HostPointerFrame =
            HostPointerFrame(HostPointerAction.CANCEL, width, height, emptyList())
    }
}

/**
 * Protocol-neutral presentation owned by exactly one mounted protocol adapter.
 *
 * Session creation, authentication and transport stay protocol-owned. This boundary only owns
 * rendering and host input, so a single Activity can mount any registered protocol without
 * learning its concrete presentation type.
 */
interface HostProtocolPresentation : Closeable {
    val protocolId: ProtocolId

    fun replaceSurface(surface: Surface?)
    fun detachSurface(surface: Surface)
    fun sendPointerFrame(frame: HostPointerFrame): Boolean
}

/** Optional capability; protocols without host-controlled appearance do not implement it. */
interface HostNightModePresentation {
    fun setNightMode(night: Boolean)
}

/** Optional capability; protocols without in-place display renegotiation do not implement it. */
interface HostDisplayUpdatePresentation {
    fun updateDisplay(size: DisplaySize): Boolean
}

/**
 * Protocol identities that may mount a presentation in this build.
 *
 * Integration facet validation remains in the one application catalog. This boundary needs only
 * immutable identities and therefore does not duplicate a marker facet in every protocol vertical.
 */
class HostProtocolPresentationCatalog(
    protocolIds: List<ProtocolId>,
) {
    val protocolIds: List<ProtocolId> =
        Collections.unmodifiableList(ArrayList(protocolIds))
    private val registeredIds = this.protocolIds.toSet()

    init {
        require(registeredIds.size == this.protocolIds.size) {
            "Duplicate host protocol presentation registration"
        }
    }

    fun contains(protocolId: ProtocolId): Boolean = protocolId in registeredIds
}

/**
 * Owns the one presentation mounted into a host window.
 *
 * The controller does not own the projection session. It owns only the presentation attachment
 * returned for that window, including its Surface and input forwarding lifetime.
 */
class HostProtocolPresentationMountController(
    private val catalog: HostProtocolPresentationCatalog,
) : Closeable {
    var current: HostProtocolPresentation? = null
        private set
    private var surface: Surface? = null

    fun mount(next: HostProtocolPresentation) {
        require(catalog.contains(next.protocolId)) {
            "Unregistered host protocol presentation: ${next.protocolId.value}"
        }
        if (current === next) return
        val previous = current
        surface?.let { previous?.detachSurface(it) }
        try {
            next.replaceSurface(surface)
        } catch (error: Throwable) {
            surface?.let { attached ->
                runCatching { previous?.replaceSurface(attached) }
                    .exceptionOrNull()
                    ?.let(error::addSuppressed)
            }
            runCatching { next.close() }.exceptionOrNull()?.let(error::addSuppressed)
            throw error
        }
        current = next
        previous?.close()
    }

    fun replaceSurface(next: Surface?) {
        if (surface === next) return
        val previous = surface
        surface = next
        previous?.let { current?.detachSurface(it) }
        current?.replaceSurface(next)
    }

    fun detachSurface(expected: Surface) {
        if (surface !== expected) return
        current?.detachSurface(expected)
        surface = null
    }

    fun clearSurface() {
        val attached = surface ?: return
        current?.detachSurface(attached)
        surface = null
    }

    fun sendPointerFrame(frame: HostPointerFrame): Boolean =
        current?.sendPointerFrame(frame) == true

    fun unmount(expected: HostProtocolPresentation? = current): Boolean {
        val mounted = current ?: return expected == null
        if (expected !== mounted) return false
        current = null
        mounted.close()
        return true
    }

    override fun close() {
        val mounted = current
        current = null
        surface = null
        mounted?.close()
    }
}
