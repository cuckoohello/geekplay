package com.shilapi.xcertplay.media

import com.shilapi.xcertplay.airplay.*
import java.net.Socket
import org.junit.Assert.*
import org.junit.Test

class AndroidMediaSinkStateTest {
    @Test fun onlyPacedMainScreenRequestsSenderTimestamps() {
        val immediate = AndroidMediaSink()
        val paced = AndroidMediaSink(videoPacingDelayMillis = 90)
        try {
            assertFalse(immediate.wantsVideoTimestamps(110))
            assertTrue(paced.wantsVideoTimestamps(110))
            assertFalse(paced.wantsVideoTimestamps(111))
        } finally {
            immediate.close()
            paced.close()
        }
    }

    @Test fun cachedCodecBuffersAreLimitedToTheAndroidFiveTarget() {
        assertFalse(shouldReuseCachedCodecBuffers(20))
        assertTrue(shouldReuseCachedCodecBuffers(21))
        assertTrue(shouldReuseCachedCodecBuffers(22))
        assertFalse(shouldReuseCachedCodecBuffers(23))
    }

    @Test fun cachedCodecBufferLookupSkipsTheModernPerBufferCall() {
        val cached = arrayOf("first", "second")
        var currentLookups = 0

        assertEquals("second", codecBufferAt(cached, 1) {
            currentLookups++
            "fallback"
        })
        assertEquals(0, currentLookups)
        assertEquals("fallback", codecBufferAt<String>(null, 0) {
            currentLookups++
            "fallback"
        })
        assertEquals(1, currentLookups)
    }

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
        val session = session()
        val first = AudioStreamId(session, 101, "default")
        val second = AudioStreamId(session, 101, "alert")
        val newSession = session()
        val third = AudioStreamId(newSession, 101, "default")
        state.setActive(first, true)
        state.setActive(first, true)
        state.setActive(second, true)
        state.setActive(third, true)
        assertEquals(listOf(101 to true), originalEvents)

        val adoptedEvents = mutableListOf<Pair<Int, Boolean>>()
        state.setListener { type, active -> adoptedEvents.add(type to active) }
        assertEquals(listOf(101 to true), adoptedEvents)

        state.setActive(first, false)
        state.setActive(second, false)
        assertEquals(listOf(101 to true), adoptedEvents)
        state.setActive(third, false)
        assertEquals(listOf(101 to true, 101 to false), adoptedEvents)
        state.close()

        val afterClose = mutableListOf<Pair<Int, Boolean>>()
        state.setListener { type, active -> afterClose.add(type to active) }
        assertTrue(afterClose.isEmpty())
        session.close()
        newSession.close()
    }

    private fun session() = AirPlaySession(
        socket = Socket(),
        config = AirPlayConfig(deviceName = "test", deviceId = "02:00:00:00:00:02",
            btMac = "02:00:00:00:00:01", sourceVersion = "1",
            main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480)),
        identity = AirPlayIdentity.generate(), pairings = PairingStore(), mfi = null,
        listener = object : AirPlaySessionListener {}, media = object : AirPlayMediaHandler {},
    )
}
