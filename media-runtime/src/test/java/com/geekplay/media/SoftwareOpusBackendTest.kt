package com.geekplay.media

import org.concentus.OpusApplication
import org.concentus.OpusEncoder
import org.junit.Assert.assertEquals
import org.junit.Test

class SoftwareOpusBackendTest {
    @Test
    fun assertionErrorDropsOneFrameAndKeepsTheBackendAlive() {
        val errors = mutableListOf<String>()
        val backend = SoftwareOpusBackend(
            sampleRate = 48_000,
            bitrate = 48_000,
            onError = { message, _ -> errors += message },
            create = { ThrowingEncoder() },
        )
        val frame = ByteArray(960 * 2)

        assertEquals(emptyList<ByteArray>(), backend.encode(frame))
        assertEquals(emptyList<ByteArray>(), backend.encode(frame))
        assertEquals(listOf("software Opus encode failed", "software Opus encode failed"), errors)
        backend.close()
    }

    private class ThrowingEncoder : OpusEncoder(
        48_000,
        1,
        OpusApplication.OPUS_APPLICATION_VOIP,
    ) {
        override fun encode(
            input: ShortArray,
            inputOffset: Int,
            inputLength: Int,
            output: ByteArray,
            outputOffset: Int,
            maxOutputBytes: Int,
        ): Int = throw AssertionError("boom")
    }
}
