package com.geekplay

import android.os.Handler
import android.os.SystemClock
import com.geekplay.protocol.carlife.CarLifeVideoTrial

/** Main-thread driver; the CarLife session owns each replacement runtime. */
internal class CarLifeSmoothnessTest(
    private val handler: Handler,
    private val startTrial: (CarLifeSmoothnessMode, CarLifeVideoTrial) -> Boolean,
    private val completed: (
        CarLifeSmoothnessMode?,
        CarLifeSmoothnessMode?,
        Completion,
    ) -> Unit,
    private val changed: () -> Unit = {},
) {
    enum class Completion { MEASURED, SOURCE_LIMITED, INCONCLUSIVE, CONNECTION_FAILED, CANCELED }

    private var search: CarLifeSmoothnessSearch? = null
    private var trial: CarLifeVideoTrial? = null
    private var deadline = 0L
    private var settleUntil = 0L
    private var measuring = false
    private val tick = Runnable { poll() }

    val current get() = search?.candidate
    val running get() = search != null

    fun start(maxFps: Int, startScaleStep: Int) {
        check(!running)
        search = CarLifeSmoothnessSearch(maxFps, startScaleStep)
        beginTrial()
    }

    fun cancel() {
        if (running) finish(Completion.CANCELED)
    }

    private fun beginTrial() {
        val mode = checkNotNull(current)
        clearTrial()
        val next = CarLifeVideoTrial()
        trial = next
        deadline = SystemClock.uptimeMillis() + RECONNECT_MS
        settleUntil = 0L
        measuring = false
        changed()
        if (startTrial(mode, next)) handler.post(tick) else finish(Completion.CONNECTION_FAILED)
    }

    private fun poll() {
        val active = trial ?: return
        val mode = current ?: return
        val now = SystemClock.uptimeMillis()
        when {
            active.connectionFailed -> finish(Completion.CONNECTION_FAILED)
            active.video.decoderFailure != null ->
                advance(SmoothnessOutcome.DECODER_FAILED)
            !measuring && now >= deadline -> finish(Completion.CONNECTION_FAILED)
            !measuring && active.video.firstOutput -> {
                if (settleUntil == 0L) settleUntil = now + SETTLE_MS
                if (now >= settleUntil) {
                    active.video.begin(System.nanoTime())
                    measuring = true
                    deadline = now + SAMPLE_MS
                    changed()
                }
                handler.postDelayed(tick, 100L)
            }
            measuring && now >= deadline -> advance(
                classifyCarLifeSmoothness(mode, active.video.snapshot(System.nanoTime())),
            )
            else -> handler.postDelayed(tick, 100L)
        }
    }

    private fun advance(outcome: SmoothnessOutcome) {
        val plan = checkNotNull(search)
        val last = plan.candidate
        plan.report(outcome)
        if (plan.candidate != null) {
            beginTrial()
        } else {
            if (outcome == SmoothnessOutcome.STABLE_SOURCE_LIMITED) {
                finish(Completion.SOURCE_LIMITED, last)
                return
            }
            finish(
                if (plan.best == null) Completion.INCONCLUSIVE else Completion.MEASURED,
                last,
            )
        }
    }

    private fun finish(
        reason: Completion,
        last: CarLifeSmoothnessMode? = current,
    ) {
        val best = search?.best
        clearTrial()
        search = null
        completed(best, last, reason)
    }

    private fun clearTrial() {
        handler.removeCallbacks(tick)
        trial?.video?.stop()
        trial = null
    }

    private companion object {
        const val RECONNECT_MS = 60_000L
        const val SETTLE_MS = 750L
        const val SAMPLE_MS = 12_000L
    }
}
