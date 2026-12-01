package com.geekplay.platform.android.input

import android.view.KeyEvent
import com.geekplay.vehicle.input.VehicleButtonPhase
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidVehicleInputAdapterTest {
    @Test
    fun defaultMediaKeysEmitOneCommandAndConsumeTheirRemainingSequence() {
        val received = mutableListOf<VehicleInput>()
        val adapter = AndroidVehicleInputAdapter(
            sink = { input ->
                received += input
                true
            },
        )

        assertTrue(adapter.onKeyEvent(KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.ACTION_DOWN, 0))
        assertTrue(adapter.onKeyEvent(KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.ACTION_DOWN, 1))
        assertTrue(adapter.onKeyEvent(KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.ACTION_UP, 0))
        assertTrue(adapter.onKeyEvent(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_DOWN, 0))
        assertTrue(adapter.onKeyEvent(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_UP, 0))
        assertTrue(adapter.onKeyEvent(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.ACTION_DOWN, 0))
        assertTrue(adapter.onKeyEvent(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.ACTION_UP, 0))

        assertEquals(
            listOf(
                VehicleInput.MediaPrevious,
                VehicleInput.MediaNext,
                VehicleInput.MediaPlayPause,
            ),
            received,
        )
    }

    @Test
    fun voiceKeysPreservePressAndReleasePhases() {
        val received = mutableListOf<VehicleInput>()
        val adapter = AndroidVehicleInputAdapter(
            sink = { input ->
                received += input
                true
            },
        )

        assertTrue(adapter.onKeyEvent(KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.ACTION_DOWN, 0))
        assertTrue(adapter.onKeyEvent(KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.ACTION_UP, 0))
        assertTrue(adapter.onKeyEvent(KeyEvent.KEYCODE_ASSIST, KeyEvent.ACTION_DOWN, 0))
        assertTrue(adapter.onKeyEvent(KeyEvent.KEYCODE_ASSIST, KeyEvent.ACTION_UP, 0))

        assertEquals(
            listOf(
                VehicleInput.VoiceButton(VehicleButtonPhase.PRESSED),
                VehicleInput.VoiceButton(VehicleButtonPhase.RELEASED),
                VehicleInput.VoiceButton(VehicleButtonPhase.PRESSED),
                VehicleInput.VoiceButton(VehicleButtonPhase.RELEASED),
            ),
            received,
        )
    }

    @Test
    fun unavailableSessionLeavesTheWholeKeySequenceToAndroid() {
        val adapter = AndroidVehicleInputAdapter(sink = { false })

        assertFalse(adapter.onKeyEvent(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_DOWN, 0))
        assertFalse(adapter.onKeyEvent(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_DOWN, 1))
        assertFalse(adapter.onKeyEvent(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_UP, 0))
    }

    @Test
    fun unmappedAndInvalidActionsAreNeverConsumed() {
        val adapter = AndroidVehicleInputAdapter(sink = { true })

        assertFalse(adapter.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0))
        assertFalse(adapter.onKeyEvent(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_MULTIPLE, 0))
    }

    @Test
    fun customBindingsReplaceTheDefaultMappingWithoutProtocolKnowledge() {
        val received = mutableListOf<VehicleInput>()
        val adapter = AndroidVehicleInputAdapter(
            sink = {
                received += it
                true
            },
            initialBindings = AndroidVehicleKeyBindings(
                mapOf(KeyEvent.KEYCODE_HEADSETHOOK to VehicleInputCommand.MEDIA_NEXT),
            ),
        )

        assertFalse(adapter.onKeyEvent(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_DOWN, 0))
        assertTrue(adapter.onKeyEvent(KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.ACTION_DOWN, 0))
        assertEquals(listOf(VehicleInput.MediaNext), received)
    }

    @Test
    fun learningInterceptsAnExistingMappedKeyBeforeItsOldCommand() {
        val received = mutableListOf<VehicleInput>()
        val learned = mutableListOf<Int>()
        val adapter = AndroidVehicleInputAdapter(
            sink = { received += it; true },
            onLearningKeyDown = { keyCode -> learned += keyCode; true },
        )

        assertTrue(adapter.onKeyEvent(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_DOWN, 0))

        assertEquals(listOf(KeyEvent.KEYCODE_MEDIA_NEXT), learned)
        assertTrue(received.isEmpty())
    }
}
