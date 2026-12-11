package com.geekplay.protocol.carlife

import android.os.Process
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeFrameTransportTest {
    @Test
    fun inboundQueueAdmitsControlAheadOfVideoBurstWithoutStarvingVideo() {
        val queue = CarLifeInboundFrameQueue(capacity = 8)
        val videoOne = frame(CarLifeChannel.VIDEO, 1)
        val videoTwo = frame(CarLifeChannel.VIDEO, 2)
        val command = frame(CarLifeChannel.COMMAND, 3)
        val media = frame(CarLifeChannel.MEDIA, 4)

        assertTrue(queue.offer(videoOne))
        assertTrue(queue.offer(videoTwo))
        assertTrue(queue.offer(media))
        assertTrue(queue.offer(command))

        // Command/control is admitted first, but the following video opportunity prevents
        // continuous PCM/control traffic from starving display progress.
        assertEquals(command, queue.poll(0))
        assertEquals(videoOne, queue.poll(0))
        assertEquals(media, queue.poll(0))
        assertEquals(videoTwo, queue.poll(0))
        assertEquals(null, queue.poll(0))
    }

    @Test
    fun inboundQueueDropsOldestVideoWhenFullInsteadOfFailing() {
        val queue = CarLifeInboundFrameQueue(capacity = 2)
        val first = frame(CarLifeChannel.VIDEO, 1)
        val second = frame(CarLifeChannel.VIDEO, 2)
        val third = frame(CarLifeChannel.VIDEO, 3)

        assertTrue(queue.offer(first))
        assertTrue(queue.offer(second))
        assertEquals(2, queue.currentSize)
        assertFalse(queue.consumeVideoBacklogDrop())
        assertTrue(queue.offer(third))
        assertEquals(2, queue.currentSize)
        assertTrue(queue.consumeVideoBacklogDrop())
        assertFalse(queue.consumeVideoBacklogDrop())
        assertEquals(second, queue.poll(0))
        assertEquals(third, queue.poll(0))
        assertEquals(0, queue.currentSize)
    }

    @Test
    fun inboundQueueEvictsVideoBeforeControlWhenFull() {
        val queue = CarLifeInboundFrameQueue(capacity = 2)
        val firstVideo = frame(CarLifeChannel.VIDEO, 1)
        val secondVideo = frame(CarLifeChannel.VIDEO, 2)
        val command = frame(CarLifeChannel.COMMAND, 3)

        assertTrue(queue.offer(firstVideo))
        assertTrue(queue.offer(secondVideo))
        assertTrue(queue.offer(command))

        assertEquals(command, queue.poll(0))
        assertEquals(secondVideo, queue.poll(0))
        assertNull(queue.poll(0))
    }

    @Test
    fun inboundQueueDropsStaleVideoAndKeepsLatestFrame() {
        val queue = CarLifeInboundFrameQueue(capacity = 4)
        val stale = frame(CarLifeChannel.VIDEO, 1).copy(
            receivedAtNanos = System.nanoTime() - 2_000_000_000L,
        )
        val fresh = frame(CarLifeChannel.VIDEO, 2)

        assertTrue(queue.offer(stale))
        assertTrue(queue.offer(fresh))
        assertEquals(fresh, queue.poll(0))
        assertTrue(queue.consumeVideoBacklogDrop())
        assertNull(queue.poll(0))
    }

    @Test
    fun transportMetricsReportPerChannelTrafficAndBoundedQueueDepth() {
        val now = AtomicLong(0)
        val metrics = CarLifeTransportMetrics(
            nanoTime = now::get,
            intervalNanos = 100,
        )
        metrics.record(
            CarLifeFrame(
                channel = CarLifeChannel.VIDEO,
                serviceType = CarLifeService.VIDEO_DATA,
                payload = ByteArray(1_024),
            ),
            queueDepth = 3,
        )
        metrics.record(
            CarLifeFrame(
                channel = CarLifeChannel.MEDIA,
                serviceType = CarLifeService.MEDIA_DATA,
                payload = ByteArray(256),
            ),
            queueDepth = 2,
        )
        assertEquals(null, metrics.snapshotIfDue(currentQueueDepth = 1))

        now.set(100)
        val snapshot = requireNotNull(metrics.snapshotIfDue(currentQueueDepth = 1))

        assertEquals(1L, snapshot.frames[CarLifeChannel.VIDEO])
        assertEquals(1_024L, snapshot.payloadBytes[CarLifeChannel.VIDEO])
        assertEquals(1L, snapshot.frames[CarLifeChannel.MEDIA])
        assertEquals(256L, snapshot.payloadBytes[CarLifeChannel.MEDIA])
        assertEquals(1, snapshot.currentQueueDepth)
        assertEquals(3, snapshot.maximumQueueDepth)
        now.set(200)
        val empty = requireNotNull(metrics.snapshotIfDue(currentQueueDepth = 0))
        assertEquals(0L, empty.frames[CarLifeChannel.VIDEO])
        assertEquals(1, empty.maximumQueueDepth)
    }

    @Test
    fun transportMetricsLineIncludesAudioChannelsAndQueueDepth() {
        val frames = LongArray(CarLifeChannel.RESERVED + 1)
        val payloadBytes = LongArray(CarLifeChannel.RESERVED + 1)
        frames[CarLifeChannel.VIDEO] = 30
        frames[CarLifeChannel.MEDIA] = 12
        frames[CarLifeChannel.TTS] = 3
        frames[CarLifeChannel.COMMAND] = 5
        payloadBytes[CarLifeChannel.VIDEO] = 8_192
        payloadBytes[CarLifeChannel.MEDIA] = 4_096
        payloadBytes[CarLifeChannel.TTS] = 1_024

        val line = carLifeTransportMetricsLine(
            CarLifeTransportMetricsSnapshot(
                frames = frames,
                payloadBytes = payloadBytes,
                currentQueueDepth = 2,
                maximumQueueDepth = 7,
            ),
        )

        assertTrue(line.contains("q=2 max=7"))
        assertTrue(line.contains("video=30/8192B"))
        assertTrue(line.contains("media=12/4096B"))
        assertTrue(line.contains("tts=3/1024B"))
    }

    @Test
    fun receiveThreadsPrioritizeOnlyLatencySensitiveMediaChannels() {
        assertEquals(
            Process.THREAD_PRIORITY_DISPLAY,
            carLifeReceiveThreadPriority(CarLifeChannel.VIDEO),
        )
        assertEquals(
            Process.THREAD_PRIORITY_DISPLAY,
            carLifeReceiveThreadPriority(CarLifeChannel.COMMAND),
        )
        listOf(
            CarLifeChannel.MEDIA,
            CarLifeChannel.TTS,
            CarLifeChannel.VOICE_RECOGNITION,
        ).forEach { channel ->
            assertEquals(
                Process.THREAD_PRIORITY_AUDIO,
                carLifeReceiveThreadPriority(channel),
            )
        }
        listOf(
            CarLifeChannel.TOUCH,
            CarLifeChannel.RESERVED,
        ).forEach { channel ->
            assertEquals(
                Process.THREAD_PRIORITY_DEFAULT,
                carLifeReceiveThreadPriority(channel),
            )
        }
    }

    @Test
    fun wifiTransportOpensEveryChannelAndRoutesBodiesByChannel() {
        val streams = CarLifeWifiFrameTransport.CHANNELS.associate {
            it.port to FakeStream()
        }
        val connectedPorts = mutableListOf<Int>()
        val transport = CarLifeWifiFrameTransport.connect(
            host = "192.168.49.2",
            socketFactory = CarLifeWifiSocketFactory { host, port, _ ->
                assertEquals("192.168.49.2", host)
                connectedPorts += port
                requireNotNull(streams[port])
            },
            attempts = 1,
            retryDelayMillis = 0,
        )
        val frame = CarLifeFrame(
            channel = CarLifeChannel.TOUCH,
            serviceType = 0x1001,
            payload = byteArrayOf(1, 2, 3),
        )

        val pending = requireNotNull(transport.pendingWrite(frame))
        pending.stream.send(pending.packet)

        assertEquals(
            CarLifeWifiFrameTransport.CHANNELS.map(CarLifeWifiChannel::port),
            connectedPorts,
        )
        assertArrayEquals(
            CarLifeFrameCodec.encodeBody(frame),
            requireNotNull(streams.getValue(9340).sent.poll(1, TimeUnit.SECONDS)),
        )
        transport.close()
        assertTrue(streams.values.all(FakeStream::closed))
    }

    private fun frame(channel: Int, timestamp: Int) = CarLifeFrame(
        channel = channel,
        serviceType = timestamp,
        payload = byteArrayOf(timestamp.toByte()),
        timestamp = timestamp,
    )

    @Test
    fun wifiTransportMultiplexesInboundFramesFromIndependentChannels() {
        val streams = CarLifeWifiFrameTransport.CHANNELS.associate {
            it.port to FakeStream()
        }
        val transport = CarLifeWifiFrameTransport.connect(
            host = "192.168.49.2",
            socketFactory = CarLifeWifiSocketFactory { _, port, _ ->
                requireNotNull(streams[port])
            },
            attempts = 1,
            retryDelayMillis = 0,
        )
        val video = CarLifeFrame(
            channel = CarLifeChannel.VIDEO,
            serviceType = 0x2001,
            payload = byteArrayOf(0, 0, 0, 1, 0x41),
            timestamp = 42,
        )

        streams.getValue(8240).incoming.offer(CarLifeFrameCodec.encodeBody(video))

        val received = transport.read(1_000)
        assertEquals(video.channel, received.channel)
        assertEquals(video.serviceType, received.serviceType)
        assertEquals(video.timestamp, received.timestamp)
        assertArrayEquals(video.payload, received.payload)
        transport.close()
    }

    @Test
    fun failedChannelConnectionClosesChannelsOpenedEarlier() {
        val opened = mutableListOf<FakeStream>()

        assertThrows(IOException::class.java) {
            CarLifeWifiFrameTransport.connect(
                host = "192.168.49.2",
                socketFactory = CarLifeWifiSocketFactory { _, port, _ ->
                    if (port == 9241) throw IOException("listener unavailable")
                    FakeStream().also(opened::add)
                },
                attempts = 1,
                retryDelayMillis = 0,
            )
        }

        assertTrue(opened.isNotEmpty())
        assertTrue(opened.all(FakeStream::closed))
    }

    @Test
    fun establishedChannelFailureIsReportedWithoutPerFrameEnvelope() {
        val streams = CarLifeWifiFrameTransport.CHANNELS.associate {
            it.port to FakeStream()
        }
        val transport = CarLifeWifiFrameTransport.connect(
            host = "192.168.49.2",
            socketFactory = CarLifeWifiSocketFactory { _, port, _ ->
                requireNotNull(streams[port])
            },
            attempts = 1,
            retryDelayMillis = 0,
        )

        streams.getValue(8240).close()

        assertThrows(IOException::class.java) {
            transport.read(1_000)
        }
        transport.close()
    }

    @Test
    fun optionalChannelFailureDoesNotTerminateProjection() {
        val streams = CarLifeWifiFrameTransport.CHANNELS.associate {
            it.port to FakeStream()
        }
        val transport = CarLifeWifiFrameTransport.connect(
            host = "192.168.49.2",
            socketFactory = CarLifeWifiSocketFactory { _, port, _ ->
                requireNotNull(streams[port])
            },
            attempts = 1,
            retryDelayMillis = 0,
            readTimeoutMillis = 50,
        )

        streams.getValue(9241).close()
        assertTrue(
            awaitTrue(2_000) {
                transport.pendingWrite(
                    CarLifeFrame(
                        channel = CarLifeChannel.TTS,
                        serviceType = CarLifeService.TTS_DATA,
                        payload = byteArrayOf(1),
                    ),
                ) == null
            },
        )

        val video = CarLifeFrame(
            channel = CarLifeChannel.VIDEO,
            serviceType = CarLifeService.VIDEO_DATA,
            payload = byteArrayOf(0, 0, 0, 1, 0x41),
            timestamp = 7,
        )
        streams.getValue(8240).incoming.offer(CarLifeFrameCodec.encodeBody(video))

        assertEquals(video.channel, transport.read(1_000).channel)
        transport.close()
    }

    @Test
    fun connectStopsRetryingAtTheGlobalDeadline() {
        var attempts = 0
        val startedAt = System.nanoTime()

        assertThrows(IOException::class.java) {
            CarLifeWifiFrameTransport.connect(
                host = "192.168.49.2",
                socketFactory = CarLifeWifiSocketFactory { _, _, _ ->
                    attempts++
                    throw IOException("listener unavailable")
                },
                attempts = 100,
                retryDelayMillis = 10,
                deadlineMillis = 250,
            )
        }

        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
        assertTrue(attempts > 1)
        assertTrue("elapsed=$elapsedMillis", elapsedMillis < 2_000)
    }

    private fun awaitTrue(timeoutMillis: Long, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    private class FakeStream : BlockingDuplexByteStream {
        val incoming = LinkedBlockingQueue<ByteArray>()
        val sent = LinkedBlockingQueue<ByteArray>()
        private val isClosed = AtomicBoolean(false)
        private var remainder = ByteArray(0)

        val closed: Boolean
            get() = isClosed.get()

        override fun send(data: ByteArray) {
            if (closed) throw IOException("closed")
            sent.offer(data.copyOf())
        }

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            val output = ByteArray(maxBytes)
            val count = recvInto(output, 0, maxBytes, timeoutMillis) ?: return null
            return output.copyOf(count)
        }

        @Synchronized
        override fun recvInto(
            target: ByteArray,
            offset: Int,
            maxBytes: Int,
            timeoutMillis: Long,
        ): Int? {
            if (closed) return 0
            if (remainder.isEmpty()) {
                remainder = incoming.poll(timeoutMillis, TimeUnit.MILLISECONDS) ?: return null
            }
            val count = minOf(maxBytes, remainder.size)
            remainder.copyInto(target, offset, 0, count)
            remainder = remainder.copyOfRange(count, remainder.size)
            return count
        }

        override fun close() {
            isClosed.set(true)
        }
    }
}
