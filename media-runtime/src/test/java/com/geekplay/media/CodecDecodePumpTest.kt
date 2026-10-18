package com.geekplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CodecDecodePumpTest {
    @Test
    fun unavailableInputIsRetriedWithoutLosingOrDuplicatingTheAccessUnit() {
        val port = RecordingPort()
        val pump = CodecDecodePump(port)
        val bytes = byteArrayOf(1, 2, 3)
        pump.submit(bytes, 123_456)

        repeat(3) { pump.tick() }
        assertTrue(pump.hasPending)
        assertTrue(port.accepted.isEmpty())
        assertThrows(IllegalStateException::class.java) { pump.submit(byteArrayOf(9), 0) }

        port.available = true
        pump.tick()
        repeat(3) { pump.tick() }

        assertFalse(pump.hasPending)
        assertEquals(1, port.accepted.size)
        assertSame(bytes, port.accepted.single().first)
        assertEquals(123_456L, port.accepted.single().second)
    }

    @Test
    fun outputIsDrainedBeforeInputAndContinuesAfterTheLastInput() {
        var inputAvailable = false
        var outputReady = false
        var rendered = 0
        val pump = CodecDecodePump(object : CodecDecodePump.Port {
            override fun drain() {
                inputAvailable = true
                if (outputReady) {
                    outputReady = false
                    rendered++
                }
            }

            override fun queue(bytes: ByteArray, presentationTimeUs: Long): Boolean {
                assertTrue(inputAvailable)
                return true
            }
        })

        pump.submit(byteArrayOf(7), 9)
        pump.tick()
        assertFalse(pump.hasPending)
        assertEquals(0, rendered)

        outputReady = true
        pump.tick()
        assertEquals(1, rendered)
    }

    @Test
    fun consecutiveInputsKeepTheirOriginalOrderAndTimestamps() {
        val port = RecordingPort().apply { available = true }
        val pump = CodecDecodePump(port)
        listOf(20L, 40L, 60L).forEach {
            pump.submit(byteArrayOf(it.toByte()), it)
            pump.tick()
        }
        assertEquals(listOf(20L, 40L, 60L), port.accepted.map { it.second })
        assertEquals(listOf(20, 40, 60), port.accepted.map { it.first.single().toInt() })
    }

    @Test
    fun pendingOwnershipIsReleasedOnlyAfterAcceptanceOrClear() {
        val port = RecordingPort()
        var releases = 0
        val pump = CodecDecodePump(port) { releases++ }
        pump.submit(byteArrayOf(1), 10)

        repeat(3) { pump.tick() }
        assertEquals(0, releases)
        assertTrue(pump.hasPending)

        port.available = true
        pump.tick()
        assertEquals(1, releases)
        assertFalse(pump.hasPending)

        pump.submit(byteArrayOf(2), 20)
        pump.clear()
        assertEquals(2, releases)
        assertFalse(pump.hasPending)
        pump.clear()
        assertEquals(2, releases)
    }

    private class RecordingPort : CodecDecodePump.Port {
        var available = false
        val accepted = mutableListOf<Pair<ByteArray, Long>>()
        override fun drain() = Unit
        override fun queue(bytes: ByteArray, presentationTimeUs: Long): Boolean {
            if (!available) return false
            accepted += bytes to presentationTimeUs
            return true
        }
    }
}
