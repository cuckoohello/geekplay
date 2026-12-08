package com.geekplay.media

import java.nio.ByteBuffer

/**
 * Averages interleaved stereo PCM16 into mono.
 *
 * Some head units expose only the left Codec channel, so a stereo AudioTrack silently drops every
 * right-channel sample. Averaging keeps speech and media that pan right audible on those units.
 */
internal object Pcm16MonoDownmix {
    const val STEREO_FRAME_BYTES = 4
    const val MONO_FRAME_BYTES = 2

    fun outputBytes(stereoBytes: Int): Int = (stereoBytes / STEREO_FRAME_BYTES) * MONO_FRAME_BYTES

    /** Writes [targetBytes] of mono PCM16 into [target] and returns the covered frame count. */
    fun convert(source: ByteBuffer, target: ByteArray, targetBytes: Int): Int {
        val frames = targetBytes / MONO_FRAME_BYTES
        val base = source.position()
        for (frame in 0 until frames) {
            val offset = base + frame * STEREO_FRAME_BYTES
            val mixed = (sampleAt(source, offset) + sampleAt(source, offset + 2)) / 2
            target[frame * MONO_FRAME_BYTES] = mixed.toByte()
            target[frame * MONO_FRAME_BYTES + 1] = (mixed shr 8).toByte()
        }
        return frames
    }

    private fun sampleAt(buffer: ByteBuffer, offset: Int): Int =
        (buffer.get(offset).toInt() and 0xff) or (buffer.get(offset + 1).toInt() shl 8)
}
