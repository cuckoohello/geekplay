package com.shilapi.xcertplay

internal enum class CarPlayVideoSurfaceMode {
    TEXTURE,
    SURFACE,
}

internal fun carPlayVideoSurfaceMode(smoothVideo: Boolean): CarPlayVideoSurfaceMode =
    if (smoothVideo) CarPlayVideoSurfaceMode.SURFACE else CarPlayVideoSurfaceMode.TEXTURE

internal fun smoothVideoDelayMillis(fps: Int): Int =
    40 + 3_000 / fps.coerceIn(30, 60)

/** Tracks whether the current video Surface is application-owned or framework-owned. */
internal class CarPlayVideoSurfaceOwner<T : Any>(
    private val detach: (T) -> Unit,
    private val release: (T) -> Unit,
) {
    var current: T? = null
        private set
    private var releaseOnDetach = false

    fun replace(surface: T, ownedByApplication: Boolean) {
        if (current === surface) return
        clear()
        current = surface
        releaseOnDetach = ownedByApplication
    }

    fun clear(surface: T) {
        if (current === surface) clear()
    }

    fun clear() {
        val previous = current ?: return
        val releasePrevious = releaseOnDetach
        current = null
        releaseOnDetach = false
        try {
            detach(previous)
        } finally {
            if (releasePrevious) release(previous)
        }
    }
}
