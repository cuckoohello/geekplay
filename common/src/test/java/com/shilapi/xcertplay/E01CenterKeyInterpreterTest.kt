package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Test

class E01CenterKeyInterpreterTest {
    private val interpreter = E01CenterKeyInterpreter()

    @Test
    fun shortCenterPressInNormalWorkModeRequestsPlayPause() {
        assertEquals(
            E01CenterKeyDecision.IGNORED,
            interpreter.onKeyEvent(
                E01CenterKeyInterpreter.CENTER_KEY_CODE,
                E01CenterKeyInterpreter.ACTION_DOWN,
                eventTimeMs = 1_000,
                workMode = 0,
            ),
        )

        assertEquals(
            E01CenterKeyDecision.PLAY_PAUSE,
            interpreter.onKeyEvent(
                E01CenterKeyInterpreter.CENTER_KEY_CODE,
                E01CenterKeyInterpreter.ACTION_UP,
                eventTimeMs = 1_300,
                workMode = 0,
            ),
        )
    }

    @Test
    fun centerPressIsLeftToHudOutsideNormalWorkMode() {
        interpreter.onKeyEvent(
            E01CenterKeyInterpreter.CENTER_KEY_CODE,
            E01CenterKeyInterpreter.ACTION_DOWN,
            eventTimeMs = 1_000,
            workMode = 0,
        )

        assertEquals(
            E01CenterKeyDecision.BLOCKED_BY_WORK_MODE,
            interpreter.onKeyEvent(
                E01CenterKeyInterpreter.CENTER_KEY_CODE,
                E01CenterKeyInterpreter.ACTION_UP,
                eventTimeMs = 1_200,
                workMode = 2,
            ),
        )
    }

    @Test
    fun longCenterPressDoesNotRequestPlayPause() {
        interpreter.onKeyEvent(
            E01CenterKeyInterpreter.CENTER_KEY_CODE,
            E01CenterKeyInterpreter.ACTION_DOWN,
            eventTimeMs = 1_000,
            workMode = 0,
        )

        assertEquals(
            E01CenterKeyDecision.TOO_LONG,
            interpreter.onKeyEvent(
                E01CenterKeyInterpreter.CENTER_KEY_CODE,
                E01CenterKeyInterpreter.ACTION_UP,
                eventTimeMs = 1_801,
                workMode = 0,
            ),
        )
    }

    @Test
    fun longReleaseClearsPendingPress() {
        interpreter.onKeyEvent(
            E01CenterKeyInterpreter.CENTER_KEY_CODE,
            E01CenterKeyInterpreter.ACTION_DOWN,
            eventTimeMs = 1_000,
            workMode = 0,
        )
        assertEquals(
            E01CenterKeyDecision.TOO_LONG,
            interpreter.onKeyEvent(
                E01CenterKeyInterpreter.CENTER_KEY_CODE,
                E01CenterKeyInterpreter.ACTION_LONG_RELEASE,
                eventTimeMs = 2_000,
                workMode = 0,
            ),
        )
        assertEquals(
            E01CenterKeyDecision.IGNORED,
            interpreter.onKeyEvent(
                E01CenterKeyInterpreter.CENTER_KEY_CODE,
                E01CenterKeyInterpreter.ACTION_UP,
                eventTimeMs = 2_100,
                workMode = 0,
            ),
        )
    }

    @Test
    fun unrelatedKeyDoesNotAffectCenterPress() {
        interpreter.onKeyEvent(
            E01CenterKeyInterpreter.CENTER_KEY_CODE,
            E01CenterKeyInterpreter.ACTION_DOWN,
            eventTimeMs = 1_000,
            workMode = 0,
        )
        assertEquals(
            E01CenterKeyDecision.IGNORED,
            interpreter.onKeyEvent(
                keyCode = 163,
                action = E01CenterKeyInterpreter.ACTION_UP,
                eventTimeMs = 1_100,
                workMode = 0,
            ),
        )
        assertEquals(
            E01CenterKeyDecision.PLAY_PAUSE,
            interpreter.onKeyEvent(
                E01CenterKeyInterpreter.CENTER_KEY_CODE,
                E01CenterKeyInterpreter.ACTION_UP,
                eventTimeMs = 1_200,
                workMode = 0,
            ),
        )
    }
}
