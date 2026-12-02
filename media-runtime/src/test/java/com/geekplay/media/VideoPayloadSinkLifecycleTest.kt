package com.geekplay.media

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class VideoPayloadSinkLifecycleTest {
    @Test
    fun sinkCloseReturnsAFrameHeldWithoutASurfaceAndRejectsLaterFrames() {
        val sink = AndroidMediaSink(RuntimeEnvironment.getApplication(), null, 640, 480,
            streamRoles = MetadataMediaStreamRoles)
        val released = CountDownLatch(1)
        val held = VideoPayload(byteArrayOf(0, 0, 0, 1, 0x65), 5) { released.countDown() }
        sink.onVideoFrame(110, held)
        val decodersField = AndroidMediaSink::class.java.getDeclaredField("videoDecoders").apply { isAccessible = true }
        val decoder = (decodersField.get(sink) as Map<*, *>)[110]!!
        val heldField = decoder.javaClass.getDeclaredField("heldFrame").apply { isAccessible = true }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (heldField.get(decoder) == null && System.nanoTime() < deadline) Thread.sleep(1)
        assertTrue(heldField.get(decoder) != null)
        sink.close()
        assertTrue(released.await(3, TimeUnit.SECONDS))
        val late = CountDownLatch(1)
        sink.onVideoFrame(110, VideoPayload(ByteArray(5), 5) { late.countDown() })
        assertTrue(late.await(1, TimeUnit.SECONDS))
    }
}
