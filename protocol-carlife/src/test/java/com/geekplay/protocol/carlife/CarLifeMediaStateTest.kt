package com.geekplay.protocol.carlife

import com.geekplay.media.ProjectionPlaybackStatus
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class CarLifeMediaStateTest {
    @Test
    fun phonePlaybackReportsDriveSteeringControlsWithoutOptimisticToggles() {
        var now = 10_000L
        val state = CarLifeMediaState { now }
        val keys = mutableListOf<Int>()
        val mapper = CarLifeVehicleInputMapper({ state.playing }) { keys += it; true }
        val toggle = com.geekplay.vehicle.input.VehicleInput.MediaPlayPause
        assertFalse(mapper.submit(toggle))
        state.accept(status(0))
        assertTrue(mapper.submit(toggle))
        assertTrue(mapper.submit(toggle))
        state.accept(status(1))
        now += 5_000
        assertTrue(mapper.submit(toggle))
        state.accept(status(0))
        assertEquals(5_000L, state.nowPlaying.elapsedMillis)
        assertEquals(ProjectionPlaybackStatus.PAUSED, state.nowPlaying.status)
        assertTrue(mapper.submit(toggle))
        assertEquals(listOf(CarLifeHardKeyCode.MEDIA_START, CarLifeHardKeyCode.MEDIA_START,
            CarLifeHardKeyCode.MEDIA_STOP, CarLifeHardKeyCode.MEDIA_START), keys)
    }

    @Test
    fun mediaInfoAndProgressDecodeIndependentWireFixtureAndResetOnTrackChange() {
        val state = CarLifeMediaState { 20_000 }
        assertTrue(state.accept(info("id-1", "First track")))
        val first = state.nowPlaying
        assertEquals("Artist", first.artist)
        assertEquals("Album", first.album)
        assertEquals(180_000L, first.durationMillis)
        assertArrayEquals(byteArrayOf(1, 2, 3), first.artwork)
        state.accept(command(CarLifeService.MEDIA_PROGRESS, varintField(1, 45_000)))
        assertEquals(45_000L, state.nowPlaying.elapsedMillis)
        state.accept(info("id-1", "First track"))
        assertEquals(45_000L, state.nowPlaying.elapsedMillis)
        state.accept(info("id-2", "Next track"))
        assertEquals(0L, state.nowPlaying.elapsedMillis)
        assertEquals("Next track", state.nowPlaying.title)
    }

    @Test
    fun navigationAndMalformedMediaCannotChangeMusicState() {
        val state = CarLifeMediaState()
        assertFalse(state.accept(command(CarLifeService.MODULE_STATUS, varintField(1, 1) + bytesField(2, varintField(1, 2) + varintField(2, 1)))))
        assertNull(state.playing)
        try {
            state.accept(command(CarLifeService.MEDIA_INFO, bytesField(1, "Only source".toByteArray())))
            fail("Incomplete media info must be rejected")
        } catch (_: CarLifeProtocolException) { assertNull(state.playing) }
    }

    private fun info(id: String, title: String): CarLifeFrame = command(CarLifeService.MEDIA_INFO,
        bytesField(1, "Player".toByteArray()) + bytesField(2, title.toByteArray()) +
            bytesField(3, "Artist".toByteArray()) + bytesField(4, "Album".toByteArray()) +
            bytesField(5, byteArrayOf(1, 2, 3)) + varintField(6, 180_000) +
            varintField(7, 8) + bytesField(8, id.toByteArray()) + varintField(9, 0))

    private fun status(value: Int) = command(CarLifeService.MODULE_STATUS,
        varintField(1, 1) + bytesField(2, varintField(1, 3) + varintField(2, value)))

    private fun command(type: Int, payload: ByteArray) = CarLifeFrame(CarLifeChannel.COMMAND, type, payload)
    private fun varintField(field: Int, value: Int) = varint(field shl 3) + varint(value)
    private fun bytesField(field: Int, value: ByteArray) = varint((field shl 3) or 2) + varint(value.size) + value
    private fun varint(value: Int): ByteArray = ByteArrayOutputStream().apply {
        var rest = value
        while (rest >= 128) { write((rest and 127) or 128); rest = rest ushr 7 }
        write(rest)
    }.toByteArray()
}
