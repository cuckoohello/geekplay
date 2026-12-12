package com.geekplay

import android.os.Handler
import android.os.SystemClock
import com.geekplay.media.host.HostPointerAction
import com.geekplay.media.host.HostPointerContact
import com.geekplay.media.host.HostPointerFrame
import com.geekplay.protocol.carplay.CarPlayVideoTrial

/** Main-thread driver; the mounted CarPlay session owns each replacement runtime. */
internal class CarPlaySmoothnessTest(
    private val handler: Handler,
    private val startTrial: (SmoothnessMode, CarPlayVideoTrial) -> Boolean,
    private val showHome: (CarPlayVideoTrial) -> Boolean,
    private val sendTouch: (HostPointerFrame) -> Boolean,
    private val completed: (SmoothnessMode?, SmoothnessMode?, Completion) -> Unit,
    private val changed: () -> Unit,
) {
    enum class Completion { MEASURED, SOURCE_LIMITED, INCONCLUSIVE, CONNECTION_FAILED, CANCELED }
    enum class Stage { RECONNECTING, MEASURING }

    private var search: CarPlaySmoothnessSearch? = null
    private var trial: CarPlayVideoTrial? = null
    private var deadline = 0L
    private var settleUntil = 0L
    private var swipeStep = 0
    private var pointerDown = false
    private val tick = Runnable { poll() }
    val current get() = search?.candidate
    var stage = Stage.RECONNECTING
        private set
    val running get() = search != null

    fun start(maxFps: Int, startScaleStep: Int) {
        check(!running)
        search = CarPlaySmoothnessSearch(maxFps, startScaleStep)
        beginTrial()
    }

    fun cancel() {
        if (running) finish(Completion.CANCELED)
    }

    fun disconnect() {
        if (running) finish(Completion.CONNECTION_FAILED)
    }

    private fun beginTrial() {
        val mode = checkNotNull(current)
        clearTrial()
        val next = CarPlayVideoTrial()
        trial = next
        stage = Stage.RECONNECTING
        deadline = SystemClock.uptimeMillis() + RECONNECT_MS
        settleUntil = 0L
        swipeStep = 0
        changed()
        if (startTrial(mode, next)) handler.post(tick) else finish(Completion.CONNECTION_FAILED)
    }

    private fun poll() {
        val active = trial ?: return
        val mode = current ?: return
        val now = SystemClock.uptimeMillis()
        when {
            active.connectionFailed -> finish(Completion.CONNECTION_FAILED)
            active.video.decoderFailure?.codec == mode.codec -> advance(SmoothnessOutcome.DECODER_FAILED)
            active.video.firstOutput && active.video.codec?.let { it != mode.codec } == true ->
                advance(SmoothnessOutcome.CODEC_NOT_SELECTED)
            stage == Stage.RECONNECTING && now >= deadline -> finish(Completion.CONNECTION_FAILED)
            stage == Stage.RECONNECTING -> {
                if (settleUntil == 0L && active.video.firstOutput && showHome(active)) settleUntil = now + HOME_SETTLE_MS
                if (settleUntil != 0L && now >= settleUntil) {
                    active.video.begin(System.nanoTime())
                    stage = Stage.MEASURING
                    deadline = now + SAMPLE_MS
                    changed()
                }
                handler.postDelayed(tick, 100L)
            }
            now >= deadline -> advance(classifySmoothness(mode, active.video.codec, active.video.snapshot(System.nanoTime())))
            swipe() -> handler.postDelayed(tick, SWIPE_STEP_MS)
            else -> finish(Completion.INCONCLUSIVE)
        }
    }

    private fun swipe(): Boolean {
        // Home targets the CarPlay app grid; use drags only, never tap an app or list item.
        val step = swipeStep % (DRAG_STEPS + 2)
        val direction = if ((swipeStep / (DRAG_STEPS + 2)) % 2 == 0) 1 else -1
        val start = if (direction == 1) 280f else 720f
        val x = start + direction * (440f * step.coerceAtMost(DRAG_STEPS) / DRAG_STEPS)
        val action = when (step) {
            0 -> HostPointerAction.DOWN
            DRAG_STEPS + 1 -> HostPointerAction.UP
            else -> HostPointerAction.MOVE
        }
        val sent = sendTouch(HostPointerFrame(action, 1000, 1000, listOf(
            HostPointerContact(0, x, 560f, action != HostPointerAction.UP),
        )))
        if (sent) pointerDown = action != HostPointerAction.UP
        swipeStep++
        return sent
    }

    private fun advance(outcome: SmoothnessOutcome) {
        val plan = checkNotNull(search)
        val last = plan.candidate
        plan.report(outcome)
        if (plan.candidate != null) beginTrial() else finish(
            when {
                outcome == SmoothnessOutcome.STABLE_SOURCE_LIMITED -> Completion.SOURCE_LIMITED
                plan.best == null -> Completion.INCONCLUSIVE
                else -> Completion.MEASURED
            },
            last,
        )
    }

    private fun finish(reason: Completion, last: SmoothnessMode? = current) {
        val best = search?.best
        clearTrial()
        search = null
        completed(best, last, reason)
    }

    private fun clearTrial() {
        handler.removeCallbacks(tick)
        if (pointerDown) sendTouch(HostPointerFrame.cancel())
        pointerDown = false
        trial?.video?.stop()
        trial = null
    }

    private companion object {
        const val RECONNECT_MS = 25_000L
        const val HOME_SETTLE_MS = 750L
        const val SAMPLE_MS = 12_000L
        const val SWIPE_STEP_MS = 16L
        const val DRAG_STEPS = 36
    }
}
