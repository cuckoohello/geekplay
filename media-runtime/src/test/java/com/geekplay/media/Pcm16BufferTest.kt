package com.geekplay.media

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class Pcm16BufferTest {
    @Test
    fun endianSwapChangesOnlyTheSelectedWindow() {
        val bytes = byteArrayOf(9, 8, 1, 2, 3, 4, 7)
        val window = ByteBuffer.wrap(bytes).apply {
            position(2)
            limit(6)
        }

        Pcm16Buffer.swapEndian(window)

        assertArrayEquals(byteArrayOf(9, 8, 2, 1, 4, 3, 7), bytes)
        assertEquals(2, window.position())
        assertEquals(6, window.limit())
    }

    @Test
    fun fadeCopiesReadOnlyInputAndPreservesItsWindow() {
        val sourceBytes = byteArrayOf(7, 7, 0x10, 0, 0x20, 0, 7)
        val source = ByteBuffer.wrap(sourceBytes).apply {
            position(2)
            limit(6)
        }.asReadOnlyBuffer()

        val faded = Pcm16Buffer.fadeIn(source, sampleCount = 2)
        val actual = ByteArray(faded.remaining())
        faded.get(actual)

        assertFalse(faded.isReadOnly)
        assertArrayEquals(byteArrayOf(0x08, 0, 0x20, 0), actual)
        assertEquals(2, source.position())
        assertArrayEquals(byteArrayOf(7, 7, 0x10, 0, 0x20, 0, 7), sourceBytes)
    }

    @Test
    fun fadeUsesTheWritableBufferWithoutAllocating() {
        val data = ByteBuffer.wrap(byteArrayOf(0x10, 0, 0x20, 0))

        val faded = Pcm16Buffer.fadeIn(data, sampleCount = 2)

        assertSame(data, faded)
        assertArrayEquals(byteArrayOf(0x08, 0, 0x20, 0), data.array())
    }

    @Test
    fun scaleAppliesALinearRampAcrossTheWindow() {
        val data = ByteBuffer.wrap(
            byteArrayOf(
                0, 0,
                (1_000 and 0xff).toByte(), (1_000 shr 8).toByte(),
                (2_000 and 0xff).toByte(), (2_000 shr 8).toByte(),
                (3_000 and 0xff).toByte(), (3_000 shr 8).toByte(),
            ),
        )

        Pcm16Buffer.scale(data, startGain = 0.5f, endGain = 1f, frameBytes = 2)

        val samples = (0 until 4).map { index ->
            val at = index * 2
            (data.get(at).toInt() and 0xff) or (data.get(at + 1).toInt() shl 8)
        }
        assertEquals(listOf(0, 625, 1_500, 2_625), samples)
    }

    @Test
    fun scaleCopiesReadOnlyInputAndPreservesItsWindow() {
        val sourceBytes = byteArrayOf(7, 7, 0x10, 0, 0x20, 0, 7)
        val source = ByteBuffer.wrap(sourceBytes).apply {
            position(2)
            limit(6)
        }.asReadOnlyBuffer()

        val scaled = Pcm16Buffer.scale(source, startGain = 0.5f, endGain = 0.5f, frameBytes = 2)
        val actual = ByteArray(scaled.remaining())
        scaled.get(actual)

        assertFalse(scaled.isReadOnly)
        assertArrayEquals(byteArrayOf(0x08, 0, 0x10, 0), actual)
        assertEquals(2, source.position())
        assertArrayEquals(byteArrayOf(7, 7, 0x10, 0, 0x20, 0, 7), sourceBytes)
    }
}
