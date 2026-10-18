package com.geekplay.airplay

import com.geekplay.media.AudioCodecKind
import com.geekplay.media.AudioFormat
import com.geekplay.media.AudioPayload
import com.geekplay.media.AudioPayloadPool
import com.geekplay.media.MediaSink
import com.geekplay.media.MicrophoneConfig
import com.geekplay.media.MicrophoneCounters
import com.geekplay.media.VideoCodec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class AudioPayloadTest {
    @Test
    fun poolReusesStorageOnlyAfterExclusiveLeaseIsReleased() {
        val pool = AudioPayloadPool(capacity = 1, payloadCapacity = 32)
        val first = pool.acquire()
        val storage = first.storage
        storage[0] = 7
        first.complete(1)

        assertEquals(0, pool.available)
        assertThrows(IllegalStateException::class.java) { pool.acquire() }

        first.close()
        val second = pool.acquire()

        assertSame(first, second)
        assertSame(storage, second.storage)
        assertEquals(0, second.length)
        second.close()
        assertEquals(1, pool.available)
    }

    @Test
    fun leaseRejectsUseAndSecondReleaseAfterReturn() {
        val pool = AudioPayloadPool(capacity = 1, payloadCapacity = 8)
        val payload = pool.acquire()
        payload.complete(4)
        payload.close()

        assertThrows(IllegalStateException::class.java) { payload.bytes }
        assertThrows(IllegalStateException::class.java) { payload.close() }
    }
}
