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
}
