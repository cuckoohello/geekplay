package com.geekplay.protocol.carlife

import android.os.Process
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeFrameWriterTest {
    @Test
    fun handshakeWaitsForActualWriteInsteadOfQueueAdmission() {
        val command = ScriptedStream().apply { sendGate = CountDownLatch(1) }
        val writer = writer(mapOf(CarLifeChannel.COMMAND to command), FailureRecorder())
        val result = java.util.concurrent.CompletableFuture<Boolean>()
        val caller = Thread {
            result.complete(writer.sendAndAwait(CarLifeFrame(CarLifeChannel.COMMAND,
                CarLifeService.HU_AUTHENTICATION_RESULT_ACK), 1000))
        }
        try {
            caller.start()
            command.awaitWriteStarted()
            assertFalse(result.isDone)
            command.sendGate!!.countDown()
            assertTrue(result.get(1, TimeUnit.SECONDS))
            assertEquals(CarLifeService.HU_AUTHENTICATION_RESULT_ACK,
                CarLifeFrameCodec.decode(command.awaitSent()).serviceType)
        } finally {
            command.sendGate!!.countDown()
            writer.close()
            command.close()
            caller.join(1000)
        }
    }

    @Test
    fun sendLanesPrioritizeDisplayControlAndAudioVoiceSemantics() {
        listOf(
            CarLifeChannel.COMMAND,
            CarLifeChannel.VIDEO,
            CarLifeChannel.TOUCH,
        ).forEach { channel ->
            assertEquals(
                Process.THREAD_PRIORITY_DISPLAY,
                carLifeSendThreadPriority(channel),
            )
        }
        assertEquals(
            Process.THREAD_PRIORITY_AUDIO,
            carLifeSendThreadPriority(CarLifeChannel.VOICE_RECOGNITION),
        )
        listOf(
            CarLifeChannel.MEDIA,
            CarLifeChannel.TTS,
            CarLifeChannel.RESERVED,
        ).forEach { channel ->
            assertEquals(
                Process.THREAD_PRIORITY_DEFAULT,
                carLifeSendThreadPriority(channel),
            )
        }
    }

    @Test
    fun touchFramesReturnBeforeBlockedWriteAndKeepGestureOrder() {
        val touch = ScriptedStream()
        val gate = CountDownLatch(1)
        touch.sendGate = gate
        val failures = FailureRecorder()
        val writer = writer(mapOf(CarLifeChannel.TOUCH to touch), failures)
        val caller = Thread.currentThread()
        val payloads = listOf(hex("0800100a1814"), hex("0802100b1815"), hex("0801100c1816"))

        assertTrue(writer.send(touchFrame(payloads[0])))
        touch.awaitWriteStarted()
        assertTrue(writer.send(touchFrame(payloads[1])))
        assertTrue(writer.send(touchFrame(payloads[2])))
        assertEquals(1L, gate.count)
        assertNull(touch.pollSent(50))
        assertTrue(touch.sendThreads.single() !== caller)

        gate.countDown()
        payloads.forEach { expected ->
            val frame = CarLifeFrameCodec.decode(touch.awaitSent())
            assertEquals(CarLifeService.TOUCH_ACTION, frame.serviceType)
            assertArrayEquals(expected, frame.payload)
        }
        assertEquals(1, touch.sendThreads.distinct().size)
        assertEquals(0, failures.count.get())
        writer.close()
        touch.close()
    }

    @Test
    fun independentWifiStreamsDoNotHeadOfLineBlockEachOther() {
        val touch = ScriptedStream().apply { sendGate = CountDownLatch(1) }
        val command = ScriptedStream()
        val microphone = ScriptedStream()
        val failures = FailureRecorder()
        val writer = writer(
            mapOf(
                CarLifeChannel.TOUCH to touch,
                CarLifeChannel.COMMAND to command,
                CarLifeChannel.VOICE_RECOGNITION to microphone,
            ),
            failures,
        )

        assertTrue(writer.send(touchFrame(hex("0800100a1814"))))
        touch.awaitWriteStarted()
        val pcm = byteArrayOf(1, 2, 3, 4)
        assertTrue(
            writer.send(
                CarLifeFrame(CarLifeChannel.COMMAND, CarLifeService.VIDEO_ENCODER_STOP),
            ),
        )
        assertTrue(writer.send(carLifeMicrophoneFrame(pcm, 123)))
        pcm.fill(9)

        val commandFrame = CarLifeFrameCodec.decode(command.awaitSent())
        assertEquals(CarLifeService.VIDEO_ENCODER_STOP, commandFrame.serviceType)
        val microphoneFrame = CarLifeFrameCodec.decode(microphone.awaitSent())
        assertEquals(CarLifeService.VR_MIC_DATA, microphoneFrame.serviceType)
        assertEquals(123, microphoneFrame.timestamp)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), microphoneFrame.payload)
        assertTrue(command.sendThreads.single() !== touch.sendThreads.single())
        assertTrue(microphone.sendThreads.single() !== touch.sendThreads.single())
        assertNull(touch.pollSent(50))

        touch.sendGate?.countDown()
        assertEquals(
            CarLifeService.TOUCH_ACTION,
            CarLifeFrameCodec.decode(touch.awaitSent()).serviceType,
        )
        assertEquals(0, failures.count.get())
        writer.close()
        listOf(touch, command, microphone).forEach(ScriptedStream::close)
    }

    @Test
    fun logicalChannelsSharingOneStreamKeepGlobalOrder() {
        val shared = ScriptedStream().apply { sendGate = CountDownLatch(1) }
        val failures = FailureRecorder()
        val writer = writer(
            mapOf(
                CarLifeChannel.TOUCH to shared,
                CarLifeChannel.COMMAND to shared,
                CarLifeChannel.VOICE_RECOGNITION to shared,
            ),
            failures,
        )
        val touch = touchFrame(hex("0800100a1814"))
        val command = CarLifeFrame(
            CarLifeChannel.COMMAND,
            CarLifeService.VIDEO_ENCODER_STOP,
        )
        val microphone = carLifeMicrophoneFrame(byteArrayOf(1, 2, 3, 4), 123)

        assertTrue(writer.send(touch))
        shared.awaitWriteStarted()
        assertTrue(writer.send(command))
        assertTrue(writer.send(microphone))
        assertNull(shared.pollSent(50))

        shared.sendGate?.countDown()
        assertEquals(
            listOf(touch.serviceType, command.serviceType, microphone.serviceType),
            List(3) { CarLifeFrameCodec.decode(shared.awaitSent()).serviceType },
        )
        assertEquals(1, shared.sendThreads.distinct().size)
        assertEquals(0, failures.count.get())
        writer.close()
        shared.close()
    }

    @Test
    fun closeCancelsQueuedTouchWithoutWaitingForBlockedWrite() {
        val touch = ScriptedStream().apply { sendGate = CountDownLatch(1) }
        val failures = FailureRecorder()
        val writer = writer(mapOf(CarLifeChannel.TOUCH to touch), failures)
        assertTrue(writer.send(touchFrame(hex("0800100a1814"))))
        touch.awaitWriteStarted()
        assertTrue(writer.send(touchFrame(hex("0801100a1814"))))

        writer.close()
        touch.close()

        touch.awaitWriteFinished()
        assertEquals(1, touch.sendThreads.size)
        assertNull(touch.pollSent(100))
        assertFalse(writer.send(touchFrame(hex("0802100a1814"))))
        assertEquals(0, failures.count.get())
    }

    @Test
    fun writeFailureNotifiesOnceAndCancelsPendingFrames() {
        val expected = IOException("Touch transport failed")
        val touch = ScriptedStream().apply {
            sendGate = CountDownLatch(1)
            sendFailure = expected
        }
        val failures = FailureRecorder(onFailure = touch::close)
        val writer = writer(mapOf(CarLifeChannel.TOUCH to touch), failures)
        assertTrue(writer.send(touchFrame(hex("0800100a1814"))))
        touch.awaitWriteStarted()
        assertTrue(writer.send(touchFrame(hex("0801100a1814"))))

        touch.sendGate?.countDown()

        assertTrue(failures.await())
        touch.awaitWriteFinished()
        assertTrue(failures.error.get() === expected)
        assertEquals(1, failures.count.get())
        assertTrue(failures.thread.get() !== Thread.currentThread())
        assertEquals(1, touch.sendThreads.size)
        assertNull(touch.pollSent(100))
        assertFalse(writer.send(touchFrame(hex("0800100a1814"))))
    }

    @Test
    fun fullSendQueueRejectsFrameAndReportsFailureOffCallerThread() {
        val touch = ScriptedStream().apply { sendGate = CountDownLatch(1) }
        val failures = FailureRecorder(onFailure = touch::close)
        val writer = writer(
            streams = mapOf(CarLifeChannel.TOUCH to touch),
            failures = failures,
            maxPendingSends = 2,
        )
        assertTrue(writer.send(touchFrame(hex("0800100a1814"))))
        touch.awaitWriteStarted()
        assertTrue(writer.send(touchFrame(hex("0802100a1814"))))
        assertTrue(writer.send(touchFrame(hex("0802100a1814"))))

        assertFalse(writer.send(touchFrame(hex("0801100a1814"))))

        assertTrue(failures.await())
        touch.awaitWriteFinished()
        assertTrue(failures.error.get() is IOException)
        assertEquals("CarLife send queue is full", failures.error.get()?.message)
        assertEquals(1, failures.count.get())
        assertTrue(failures.thread.get() !== Thread.currentThread())
        assertEquals(1, touch.sendThreads.size)
        assertFalse(writer.send(touchFrame(hex("0800100a1814"))))
    }

    @Test
    fun rejectsUnavailableAndUnknownChannelsWithoutStoppingWriter() {
        val touch = ScriptedStream()
        val connected = AtomicBoolean(false)
        val failures = FailureRecorder()
        val writer = CarLifeFrameWriter(
            resolve = resolve@{ frame ->
                if (!connected.get()) return@resolve null
                val stream = if (frame.channel == CarLifeChannel.TOUCH) touch else return@resolve null
                CarLifePendingWrite(stream, CarLifeFrameCodec.encode(frame))
            },
            onFailure = failures::record,
        )

        assertFalse(writer.send(touchFrame(hex("0800100a1814"))))
        connected.set(true)
        assertFalse(writer.send(CarLifeFrame(channel = 99, serviceType = 1)))
        assertTrue(writer.send(touchFrame(hex("0802100a1814"))))
        assertEquals(CarLifeService.TOUCH_ACTION, CarLifeFrameCodec.decode(touch.awaitSent()).serviceType)
        assertEquals(0, failures.count.get())

        writer.close()
        touch.close()
        assertFalse(writer.send(touchFrame(hex("0801100a1814"))))
    }

    @Test
    fun optionalChannelWriteFailureDoesNotStopOtherLanes() {
        val touch = ScriptedStream().apply { sendFailure = IOException("touch channel gone") }
        val video = ScriptedStream()
        val failures = FailureRecorder()
        val optionalFailures = AtomicInteger()
        val writer = CarLifeFrameWriter(
            resolve = { frame ->
                val stream = if (frame.channel == CarLifeChannel.TOUCH) touch else video
                CarLifePendingWrite(
                    stream = stream,
                    packet = CarLifeFrameCodec.encode(frame),
                    terminalOnFailure = frame.channel != CarLifeChannel.TOUCH,
                    onNonCriticalFailure = if (frame.channel == CarLifeChannel.TOUCH) {
                        { optionalFailures.incrementAndGet() }
                    } else {
                        null
                    },
                )
            },
            onFailure = failures::record,
        )

        assertTrue(writer.send(touchFrame(hex("0800100a1814"))))
        touch.awaitWriteFinished()
        assertEquals(0, failures.count.get())
        assertEquals(1, optionalFailures.get())

        assertTrue(
            writer.send(
                CarLifeFrame(
                    channel = CarLifeChannel.VIDEO,
                    serviceType = CarLifeService.VIDEO_DATA,
                    payload = byteArrayOf(1),
                ),
            ),
        )
        assertTrue(video.awaitSent().isNotEmpty())
        assertEquals(0, failures.count.get())

        writer.close()
        touch.close()
        video.close()
    }

    private fun writer(
        streams: Map<Int, ScriptedStream>,
        failures: FailureRecorder,
        maxPendingSends: Int = CarLifeFrameWriter.MAX_PENDING_SENDS,
    ): CarLifeFrameWriter = CarLifeFrameWriter(
        resolve = resolve@{ frame ->
            val stream = streams[frame.channel] ?: return@resolve null
            CarLifePendingWrite(stream, CarLifeFrameCodec.encode(frame))
        },
        onFailure = failures::record,
        maxPendingSends = maxPendingSends,
    )

    private fun touchFrame(payload: ByteArray): CarLifeFrame =
        CarLifeFrame(
            channel = CarLifeChannel.TOUCH,
            serviceType = CarLifeService.TOUCH_ACTION,
            payload = payload,
        )

    private class FailureRecorder(
        private val onFailure: () -> Unit = {},
    ) {
        val count = AtomicInteger()
        val error = AtomicReference<Throwable?>()
        val thread = AtomicReference<Thread?>()
        private val signal = CountDownLatch(1)

        fun record(error: Throwable) {
            this.error.set(error)
            thread.set(Thread.currentThread())
            count.incrementAndGet()
            onFailure()
            signal.countDown()
        }

        fun await(): Boolean = signal.await(5, TimeUnit.SECONDS)
    }

    private class ScriptedStream : BlockingDuplexByteStream {
        private val outgoing = LinkedBlockingQueue<ByteArray>()
        private val closed = AtomicBoolean(false)
        private val writeStarted = LinkedBlockingQueue<Unit>()
        private val writeFinished = LinkedBlockingQueue<Unit>()
        val sendThreads = CopyOnWriteArrayList<Thread>()
        @Volatile var sendGate: CountDownLatch? = null
        @Volatile var sendFailure: IOException? = null

        override fun send(data: ByteArray) {
            sendThreads += Thread.currentThread()
            writeStarted.add(Unit)
            try {
                sendGate?.let { gate ->
                    var released = false
                    while (!released) {
                        try {
                            check(gate.await(5, TimeUnit.SECONDS)) { "Write was not released" }
                            released = true
                        } catch (_: InterruptedException) {
                            // A blocking platform write may ignore interruption until close.
                        }
                    }
                }
                if (closed.get()) throw IOException("Stream closed")
                sendFailure?.let { throw it }
                outgoing.put(data)
            } finally {
                writeFinished.add(Unit)
            }
        }

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? = null

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            sendGate?.countDown()
        }

        fun awaitWriteStarted() {
            assertEquals(Unit, writeStarted.poll(5, TimeUnit.SECONDS))
        }

        fun awaitWriteFinished() {
            assertEquals(Unit, writeFinished.poll(5, TimeUnit.SECONDS))
        }

        fun awaitSent(): ByteArray =
            outgoing.poll(5, TimeUnit.SECONDS)
                ?: error("Timed out waiting for a frame")

        fun pollSent(timeoutMillis: Long): ByteArray? =
            outgoing.poll(timeoutMillis, TimeUnit.MILLISECONDS)
    }

    private companion object {
        fun hex(value: String): ByteArray =
            value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
