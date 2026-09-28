package com.shilapi.xcertplay.media

import org.junit.Assert.*
import org.junit.Test

class AndroidMediaSinkStateTest {
    @Test fun recreatingTheScreenRestoresItsActiveVideoState() {
        val sink = AndroidMediaSink()
        sink.onScreenStreamActive(110, true)
        sink.onScreenStreamActive(111, true)
        sink.onScreenStreamActive(111, false)
        val events = mutableListOf<Pair<Int, Boolean>>()
        sink.setScreenStreamActiveChangedListener { type, active -> events.add(type to active) }
        assertEquals(listOf(110 to true), events)
        sink.close()
        assertEquals(listOf(110 to true, 110 to false), events)
        val afterClose = mutableListOf<Pair<Int, Boolean>>()
        sink.setScreenStreamActiveChangedListener { type, active -> afterClose.add(type to active) }
        assertTrue(afterClose.isEmpty())
    }

    @Test fun recreatingTheActivityRestoresAndStopsActiveAudioState() {
        val originalEvents = mutableListOf<Pair<Int, Boolean>>()
        val state = AudioStreamActivityState { type, active ->
            originalEvents.add(type to active)
        }
        state.setActive(101, true)
        state.setActive(101, true)
        assertEquals(listOf(101 to true), originalEvents)

        val adoptedEvents = mutableListOf<Pair<Int, Boolean>>()
        state.setListener { type, active -> adoptedEvents.add(type to active) }
        assertEquals(listOf(101 to true), adoptedEvents)

        state.setActive(101, false)
        assertEquals(listOf(101 to true, 101 to false), adoptedEvents)
        state.close()

        val afterClose = mutableListOf<Pair<Int, Boolean>>()
        state.setListener { type, active -> afterClose.add(type to active) }
        assertTrue(afterClose.isEmpty())
    }
}
