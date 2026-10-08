package com.shilapi.xcertplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FramePacerTest {
    private val ms = 1_000_000L
    private val frame = 16_666_667L
    private val clockOffset = 5_000_000_000L

    @Test fun evenSenderTimesStayEvenDespiteUnevenArrival() {
        val pacer = FramePacer()
        val jitter = longArrayOf(0, 25, 3, 40, 0, 12, 0, 30, 5, 0)
        val targets = (0 until 300).map { index ->
            val sender = index * frame
            pacer.localTime(
                sender,
                sender + clockOffset + 10 * ms + jitter[index % jitter.size] * ms,
            )
        }

        targets.drop(60).zipWithNext().forEach { (first, second) ->
            assertEquals(frame, second - first)
        }
        assertEquals(299 * frame + clockOffset + 10 * ms, targets.last())
    }

    @Test fun oneFastSampleDoesNotJumpTheClockMapping() {
        val pacer = FramePacer(window = 60, refreshEvery = 1)
        var previous = 0L
        repeat(400) { index ->
            val sender = index * frame
            val transit = if (index == 10) 0L else 20 * ms
            val target = pacer.localTime(sender, sender + clockOffset + transit)
            if (index > 0) {
                assertTrue(target - previous in frame - ms..frame + ms)
            }
            previous = target
        }
    }

    @Test fun clockJumpFallsBackToImmediateThenReanchors() {
        val pacer = FramePacer()
        repeat(100) { index ->
            pacer.localTime(index * frame, index * frame + clockOffset)
        }

        val targets = (100 until 500).map { index ->
            pacer.localTime(
                index * frame,
                index * frame + clockOffset + 2_000 * ms,
            )
        }

        assertEquals(0L, targets.first())
        assertEquals(499 * frame + clockOffset + 2_000 * ms, targets.last())
    }

    @Test fun implausiblyLateFrameIsShownImmediately() {
        val pacer = FramePacer()
        repeat(100) { index ->
            pacer.localTime(index * frame, index * frame + clockOffset)
        }

        assertEquals(
            0L,
            pacer.localTime(
                100 * frame,
                100 * frame + clockOffset + 1_500 * ms,
            ),
        )
    }

    @Test fun slowFirstFrameDoesNotSetTheBaseDelay() {
        val pacer = FramePacer()
        val targets = (0 until 60).map { index ->
            val sender = index * frame
            val transit = if (index == 0) 50 * ms else 10 * ms
            pacer.localTime(sender, sender + clockOffset + transit)
        }

        assertEquals(30 * frame + clockOffset + 10 * ms, targets[30])
    }

    @Test fun forwardClockStepNeverHoldsFramesTooLong() {
        val pacer = FramePacer()
        repeat(100) { index ->
            pacer.localTime(index * frame, index * frame + clockOffset + 10 * ms)
        }

        for (index in 100 until 400) {
            val sender = index * frame + 700 * ms
            val arrival = index * frame + clockOffset + 10 * ms
            val localTime = pacer.localTime(sender, arrival)
            assertTrue(localTime == 0L || localTime - arrival <= 100 * ms)
            if (index >= 130) assertEquals(arrival, localTime)
        }
    }
}
