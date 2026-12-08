package com.geekplay.media

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Pcm16MonoDownmixTest {
    @Test
    fun averagesEachStereoFrameIntoOneSample() {
        val source = stereoFrames(1000, -1000, 32767, 32767, -32768, -32768)
        val target = ByteArray(Pcm16MonoDownmix.outputBytes(source.remaining()))

        val frames = Pcm16MonoDownmix.convert(source, target, target.size)

        assertEquals(3, frames)
        assertArrayEquals(shortBytes(0, 32767, -32768), target)
    }

    @Test
    fun rightOnlyContentStaysAudible() {
        val source = stereoFrames(0, 8000)
        val target = ByteArray(Pcm16MonoDownmix.outputBytes(source.remaining()))

        Pcm16MonoDownmix.convert(source, target, target.size)

        assertArrayEquals(shortBytes(4000), target)
    }

    private fun stereoFrames(vararg samples: Int): ByteBuffer {
        val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { buffer.putShort(it.toShort()) }
        buffer.flip()
        return buffer
    }

    private fun shortBytes(vararg samples: Int): ByteArray {
        val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { buffer.putShort(it.toShort()) }
        return buffer.array()
    }
}
