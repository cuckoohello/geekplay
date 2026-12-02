package com.geekplay.airplay

import com.geekplay.media.VideoPayload
import com.geekplay.media.VideoCodec
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class ScreenStreamPayloadTest {
    @Test
    fun headerOnlyConfigurationKeepsNalSizingAndEncryptionCounter() {
        val frames = LinkedBlockingQueue<VideoPayload>()
        val codecs = CopyOnWriteArrayList<VideoCodec>()
        val configs = CopyOnWriteArrayList<ByteArray>()
        val failure = AtomicReference<Throwable?>()
        val ended = CountDownLatch(1)
        val stream = ScreenStream(KEY)
        val port = stream.listen(object : ScreenStream.Listener {
            override fun onCodec(codec: VideoCodec) { codecs += codec }
            override fun onConfig(codecData: ByteArray) { configs += codecData }
            override fun onFrame(payload: VideoPayload) { frames.add(payload) }
            override fun onClosed(cause: Throwable?) { failure.set(cause); ended.countDown() }
        })
        // This AVC record selects two-byte NAL lengths instead of the default four bytes.
        val config = byteArrayOf(1, 0x64, 0, 0x28, 0xfd.toByte(), 0xe1.toByte(), 0, 2, 0x67, 1, 1, 0, 2, 0x68, 2)
        val plaintext = byteArrayOf(0, 1, 0x65, 0, 2, 0x41, 1)
        val expected = byteArrayOf(0, 0, 0, 1, 0x65, 0, 0, 0, 1, 0x41, 1)
        val emptyConfig = message(1, ByteArray(0))
        try {
            Socket(InetAddress.getByName("::1"), port).use { socket ->
                val first = encryptedFrame(0, plaintext)
                val second = encryptedFrame(1, plaintext)
                val wire = emptyConfig + message(1, config) + first + emptyConfig + second
                for (offset in wire.indices step 13) {
                    socket.getOutputStream().write(wire, offset, minOf(13, wire.size - offset))
                }
                repeat(2) {
                    val frame = frames.poll(2, TimeUnit.SECONDS)
                    assertNotNull("Frame missing; stream failure=${failure.get()}", frame)
                    frame!!.use { assertArrayEquals(expected, it.bytes.copyOf(it.length)) }
                }
                assertEquals(listOf(VideoCodec.H264), codecs)
                assertEquals(1, configs.size)
                assertArrayEquals(config, configs.single())
                assertEquals(1L, ended.count)
            }
        } finally {
            while (true) (frames.poll() ?: break).close()
            stream.close()
        }
    }

    @Test
    fun nonemptyTruncatedConfigurationStillClosesTheStream() {
        val failure = AtomicReference<Throwable?>()
        val ended = CountDownLatch(1)
        val stream = ScreenStream(KEY)
        val port = stream.listen(object : ScreenStream.Listener {
            override fun onClosed(cause: Throwable?) { failure.set(cause); ended.countDown() }
        })
        try {
            Socket(InetAddress.getByName("::1"), port).use { socket ->
                socket.getOutputStream().write(message(1, byteArrayOf(1)))
                assertTrue(ended.await(2, TimeUnit.SECONDS))
                assertTrue(failure.get() is IllegalArgumentException)
                assertEquals("Truncated video configuration", failure.get()?.message)
            }
        } finally { stream.close() }
    }

    @Test
    fun encryptedFramesKeepExclusiveStorageUntilTheConsumerReturnsIt() {
        val frames = LinkedBlockingQueue<VideoPayload>()
        val retained = mutableListOf<VideoPayload>()
        val stream = ScreenStream(KEY)
        val port = stream.listen(object : ScreenStream.Listener {
            override fun onFrame(payload: VideoPayload) { frames.add(payload) }
        })
        try {
            Socket(InetAddress.getByName("::1"), port).use { socket ->
                socket.getOutputStream().write(frame(0, 0x65))
                val first = frames.poll(2, TimeUnit.SECONDS)!!.also(retained::add)
                val storage = first.bytes
                socket.getOutputStream().write(frame(1, 0x41))
                val second = frames.poll(2, TimeUnit.SECONDS)!!.also(retained::add)
                assertNotSame(storage, second.bytes)
                assertArrayEquals(byteArrayOf(0, 0, 0, 1, 9, 0, 0, 0, 1, 0x65, 1), first.bytes.copyOf(first.length))
                first.close()
                second.close()
                socket.getOutputStream().write(frame(2, 0x65))
                val third = frames.poll(2, TimeUnit.SECONDS)!!.also(retained::add)
                assertSame(storage, third.bytes)
                assertArrayEquals(byteArrayOf(0, 0, 0, 1, 9, 0, 0, 0, 1, 0x65, 1), third.bytes.copyOf(third.length))
            }
        } finally {
            retained.forEach(VideoPayload::close)
            while (true) (frames.poll() ?: break).close()
            stream.close()
        }
    }

    @Test
    fun authenticationFailureNeverPublishesTheLeasedPlaintext() {
        val ended = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val frames = LinkedBlockingQueue<VideoPayload>()
        val stream = ScreenStream(KEY)
        val port = stream.listen(object : ScreenStream.Listener {
            override fun onFrame(payload: VideoPayload) { frames.add(payload) }
            override fun onClosed(cause: Throwable?) { failure.set(cause); ended.countDown() }
        })
        try {
            Socket(InetAddress.getByName("::1"), port).use { socket ->
                val sealed = frame(0, 0x65)
                sealed[sealed.lastIndex] = (sealed.last().toInt() xor 1).toByte()
                socket.getOutputStream().write(sealed)
                assertTrue(ended.await(2, TimeUnit.SECONDS))
                assertNotNull(failure.get())
                assertTrue(frames.isEmpty())
            }
        } finally { stream.close() }
    }

    private fun frame(counter: Int, type: Int): ByteArray {
        val plaintext = byteArrayOf(0, 0, 0, 1, 9, 0, 0, 0, 2, type.toByte(), 1)
        return encryptedFrame(counter, plaintext)
    }

    private fun encryptedFrame(counter: Int, plaintext: ByteArray): ByteArray {
        val header = header(0, plaintext.size + 16)
        val nonce = ByteArray(12).apply { this[4] = counter.toByte() }
        return header + AirPlayCrypto.chachaSeal(KEY, nonce, plaintext, header)
    }

    private fun message(opcode: Int, body: ByteArray): ByteArray = header(opcode, body.size) + body

    private fun header(opcode: Int, bodySize: Int): ByteArray = ByteArray(128).apply {
        for (offset in 0..3) this[offset] = (bodySize ushr (offset * 8)).toByte()
        this[4] = opcode.toByte()
    }

    private companion object { val KEY = ByteArray(32) { it.toByte() } }
}
