package com.shilapi.xcertplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SteeringWheelCommandDeduplicatorTest {
    @Test
    fun suppressesPlayPauseWithinWindowFromAnyInputSource() {
        var nowMillis = 10_000L
        val deduplicator = SteeringWheelCommandDeduplicator { nowMillis }

        assertTrue(deduplicator.shouldDispatch(SteeringWheelCommand.PLAY_PAUSE, "activity"))
        nowMillis += 250
        assertFalse(deduplicator.shouldDispatch(SteeringWheelCommand.PLAY_PAUSE, "activity"))
        nowMillis += 750
        assertFalse(deduplicator.shouldDispatch(SteeringWheelCommand.PLAY_PAUSE, "e01-popview"))
        nowMillis += 1
        assertTrue(deduplicator.shouldDispatch(SteeringWheelCommand.PLAY_PAUSE, "activity"))
    }

    @Test
    fun preservesCrossSourceDeduplicationForOtherCommands() {
        val deduplicator = SteeringWheelCommandDeduplicator { 10_000L }

        assertTrue(deduplicator.shouldDispatch(SteeringWheelCommand.NEXT_TRACK, "activity"))
        assertTrue(deduplicator.shouldDispatch(SteeringWheelCommand.NEXT_TRACK, "activity"))
        assertFalse(deduplicator.shouldDispatch(SteeringWheelCommand.NEXT_TRACK, "media-session"))
        assertTrue(deduplicator.shouldDispatch(SteeringWheelCommand.PREVIOUS_TRACK, "activity"))
        assertTrue(deduplicator.shouldDispatch(SteeringWheelCommand.SIRI, "activity"))
    }

    @Test
    fun resetAllowsRetryAfterCommandWasNotQueued() {
        val deduplicator = SteeringWheelCommandDeduplicator { 10_000L }

        assertTrue(deduplicator.shouldDispatch(SteeringWheelCommand.PLAY_PAUSE, "activity"))
        deduplicator.reset(SteeringWheelCommand.PLAY_PAUSE)
        assertTrue(deduplicator.shouldDispatch(SteeringWheelCommand.PLAY_PAUSE, "activity"))
    }

    @Test
    fun acceptsEventWhenMonotonicClockMovesBackwards() {
        var nowMillis = 10_000L
        val deduplicator = SteeringWheelCommandDeduplicator { nowMillis }

        assertTrue(deduplicator.shouldDispatch(SteeringWheelCommand.PLAY_PAUSE, "activity"))
        nowMillis = 100L
        assertTrue(deduplicator.shouldDispatch(SteeringWheelCommand.PLAY_PAUSE, "e01-popview"))
    }
}
