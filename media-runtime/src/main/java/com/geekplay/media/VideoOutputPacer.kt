package com.geekplay.media

/**
 * Releases at most one decoded video frame per display refresh window.
 *
 * The caller must serialize [onOutput], [releaseDue] and [releaseHeld] with its decoder lock.
 * [refreshPeriodNs] is a display fact, not a protocol setting.
 */
internal class VideoOutputPacer<T>(
    private val refreshPeriodNs: Long,
    private val clock: () -> Long = System::nanoTime,
    private val release: (token: T, index: Int, render: Boolean) -> Unit,
) {
    private data class Held<T>(val token: T, val index: Int, val dueNs: Long)

    private var lastShownNs: Long? = null
    private var held: Held<T>? = null

    fun onOutput(token: T, index: Int, render: Boolean) {
        if (!render) {
            release(token, index, false)
            return
        }
        val now = clock()
        releaseHeld(render = true, now = now)
        val last = lastShownNs
        if (last != null && refreshPeriodNs > 0 && now - last < refreshPeriodNs) {
            held = Held(token, index, last + refreshPeriodNs)
            return
        }
        release(token, index, true)
        lastShownNs = now
    }

    fun releaseDue(now: Long = clock()) {
        val current = held ?: return
        if (now >= current.dueNs) releaseHeld(render = true, now = now)
    }

    fun releaseHeld(render: Boolean = false, now: Long = clock()) {
        val current = held ?: return
        held = null
        release(current.token, current.index, render)
        if (render) lastShownNs = now
    }

    fun nextDeadlineNs(): Long? = held?.dueNs
}
