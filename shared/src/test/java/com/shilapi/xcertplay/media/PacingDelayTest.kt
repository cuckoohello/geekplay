package com.shilapi.xcertplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PacingDelayTest {
    private val ms = 1_000_000L

    @Test fun holdsStartingDelayUntilEnoughFramesAreMeasured() {
        val delay = PacingDelay(90 * ms)
        repeat(14) { delay.onFrame(150 * ms) }
        assertEquals(90 * ms, delay.nanos)
    }

    @Test fun settlesAtTheNinetiethPercentilePlusMargin() {
        val delay = PacingDelay(90 * ms)
        repeat(1_000) { index ->
            delay.onFrame((40 + (index * 7) % 60) * ms)
        }
        assertEquals(113 * ms, delay.nanos)
    }

    @Test fun risesQuicklyAndFallsSlowly() {
        val delay = PacingDelay(90 * ms)
        var previous = delay.nanos
        repeat(120) {
            delay.onFrame(150 * ms)
            assertTrue(delay.nanos - previous in 0..ms)
            previous = delay.nanos
        }
        assertEquals(170 * ms, delay.nanos)

        repeat(300) {
            delay.onFrame(60 * ms)
            assertTrue(previous - delay.nanos in 0..ms / 2)
            previous = delay.nanos
        }
        assertEquals(80 * ms, delay.nanos)
    }

    @Test fun aFewSlowFramesDoNotRaiseTheDelay() {
        val delay = PacingDelay(80 * ms)
        repeat(1_000) { index ->
            delay.onFrame(if (index % 20 == 0) 400 * ms else 60 * ms)
        }
        assertEquals(80 * ms, delay.nanos)
    }

    @Test fun delayStaysWithinBounds() {
        val high = PacingDelay(90 * ms)
        repeat(1_000) { high.onFrame(5_000 * ms) }
        assertEquals(200 * ms, high.nanos)

        val low = PacingDelay(90 * ms)
        repeat(1_000) { low.onFrame(0L) }
        assertEquals(30 * ms, low.nanos)
        assertEquals(200 * ms, PacingDelay(500 * ms).nanos)
    }
}
