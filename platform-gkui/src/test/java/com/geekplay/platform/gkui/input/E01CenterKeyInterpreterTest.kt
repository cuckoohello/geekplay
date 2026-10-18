package com.geekplay.platform.gkui.input

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
                eventTimeMillis = 1_000,
                workMode = E01CenterKeyInterpreter.NORMAL_WORK_MODE,
            ),
        )
        assertEquals(
            E01CenterKeyDecision.PLAY_PAUSE,
            interpreter.onKeyEvent(
                E01CenterKeyInterpreter.CENTER_KEY_CODE,
                E01CenterKeyInterpreter.ACTION_UP,
                eventTimeMillis = 1_800,
                workMode = E01CenterKeyInterpreter.NORMAL_WORK_MODE,
            ),
        )
    }

    @Test
    fun workModeAndLongPressPreserveOemBehavior() {
        interpreter.onKeyEvent(
            E01CenterKeyInterpreter.CENTER_KEY_CODE,
            E01CenterKeyInterpreter.ACTION_DOWN,
            eventTimeMillis = 1_000,
            workMode = E01CenterKeyInterpreter.NORMAL_WORK_MODE,
        )
        assertEquals(
            E01CenterKeyDecision.BLOCKED_BY_WORK_MODE,
            interpreter.onKeyEvent(
                E01CenterKeyInterpreter.CENTER_KEY_CODE,
                E01CenterKeyInterpreter.ACTION_UP,
                eventTimeMillis = 1_100,
                workMode = 2,
            ),
        )

        interpreter.onKeyEvent(
            E01CenterKeyInterpreter.CENTER_KEY_CODE,
            E01CenterKeyInterpreter.ACTION_DOWN,
            eventTimeMillis = 2_000,
            workMode = E01CenterKeyInterpreter.NORMAL_WORK_MODE,
        )
        assertEquals(
            E01CenterKeyDecision.TOO_LONG,
            interpreter.onKeyEvent(
                E01CenterKeyInterpreter.CENTER_KEY_CODE,
                E01CenterKeyInterpreter.ACTION_UP,
                eventTimeMillis = 2_801,
                workMode = E01CenterKeyInterpreter.NORMAL_WORK_MODE,
            ),
        )
    }

    @Test
    fun longReleaseAndResetCannotLeakAStalePress() {
        interpreter.onKeyEvent(
            E01CenterKeyInterpreter.CENTER_KEY_CODE,
            E01CenterKeyInterpreter.ACTION_DOWN,
            eventTimeMillis = 1_000,
            workMode = E01CenterKeyInterpreter.NORMAL_WORK_MODE,
        )
        assertEquals(
            E01CenterKeyDecision.TOO_LONG,
            interpreter.onKeyEvent(
                E01CenterKeyInterpreter.CENTER_KEY_CODE,
                E01CenterKeyInterpreter.ACTION_LONG_RELEASE,
                eventTimeMillis = 2_000,
                workMode = E01CenterKeyInterpreter.NORMAL_WORK_MODE,
            ),
        )
        assertEquals(
            E01CenterKeyDecision.IGNORED,
            interpreter.onKeyEvent(
                E01CenterKeyInterpreter.CENTER_KEY_CODE,
                E01CenterKeyInterpreter.ACTION_UP,
                eventTimeMillis = 2_100,
                workMode = E01CenterKeyInterpreter.NORMAL_WORK_MODE,
            ),
        )
    }

    @Test
    fun privateBinderRequiresAnExactSystemService() {
        assertFalse(E01CenterKeyInputSource.isTrustedSystemService(null))
        assertFalse(
            E01CenterKeyInputSource.isTrustedSystemService(
                ApplicationInfo().apply { flags = 0 },
            ),
        )
        assertTrue(
            E01CenterKeyInputSource.isTrustedSystemService(
                ApplicationInfo().apply { flags = ApplicationInfo.FLAG_SYSTEM },
            ),
        )
        assertTrue(
            E01CenterKeyInputSource.isTrustedSystemService(
                ApplicationInfo().apply { flags = ApplicationInfo.FLAG_UPDATED_SYSTEM_APP },
            ),
        )
    }
}
