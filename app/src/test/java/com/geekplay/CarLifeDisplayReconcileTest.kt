package com.geekplay

import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeDisplayReconcileTest {
    @Test
    fun orientationChangeRequiresCarLifeRenegotiation() {
        assertTrue(
            shouldReconnectCarLifeForDisplayChange(
                active = DisplaySize(1_920, 1_080),
                measured = DisplaySize(1_080, 1_920),
            ),
        )
        assertTrue(
            shouldReconnectCarLifeForDisplayChange(
                active = DisplaySize(1_080, 1_920),
                measured = DisplaySize(1_920, 1_080),
            ),
        )
    }

    @Test
    fun sameOrientationResizeDoesNotRestartAnActiveSession() {
        assertFalse(
            shouldReconnectCarLifeForDisplayChange(
                active = DisplaySize(1_920, 1_080),
                measured = DisplaySize(1_280, 720),
            ),
        )
        assertFalse(
            shouldReconnectCarLifeForDisplayChange(
                active = DisplaySize(1_080, 1_920),
                measured = DisplaySize(720, 1_280),
            ),
        )
        assertFalse(
            shouldReconnectCarLifeForDisplayChange(
                active = null,
                measured = DisplaySize(1_080, 1_920),
            ),
        )
    }
}
