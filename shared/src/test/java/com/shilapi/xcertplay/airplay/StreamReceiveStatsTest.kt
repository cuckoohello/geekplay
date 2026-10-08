package com.shilapi.xcertplay.airplay

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class StreamReceiveStatsTest {
    @Test(timeout = 5_000) fun receiveDiagnosticsPreserveDecryptedAudioAndFlushOnClose() {
        val key = ByteArray(32) { 1 }
        val header = ByteArray(12).also { it[7] = 42 }
        val payload = byteArrayOf(7, 8, 9)
        val wire = header + AirPlayCrypto.chachaSeal(
            key, ByteArray(12), payload, header.copyOfRange(4, 12),
        ) + ByteArray(8)
        val audio = CompletableFuture<Pair<ByteArray, Int>>()
        val ended = CompletableFuture<String>()
        val stream = AudioStream(key, 100, capturePackets = false) {
            if (it.contains("ended=true")) ended.complete(it)
        }
        try {
            val ports = stream.listen(object : AudioStream.Listener {
                override fun onPayload(payload: ByteArray, sample: Int) {
                    audio.complete(payload to sample)
                }
            })
            DatagramSocket().use { socket ->
                socket.send(DatagramPacket(wire, wire.size, InetAddress.getByName("::1"), ports.first))
            }
            val received = audio.get(2, TimeUnit.SECONDS)
            assertArrayEquals(payload, received.first)
            assertEquals(42, received.second)
        } finally { stream.close() }
        assertTrue(ended.get(2, TimeUnit.SECONDS).contains("packets=1"))
    }

    @Test(timeout = 5_000)
    fun optionalCaptureStillReceivesOriginalWireAndDecryptedRtp() {
        val key = ByteArray(32) { 2 }
        val header = ByteArray(12).also { it[7] = 21 }
        val payload = byteArrayOf(3, 4, 5)
        val wire = header + AirPlayCrypto.chachaSeal(
            key,
            ByteArray(12),
            payload,
            header.copyOfRange(4, 12),
        ) + ByteArray(8)
        val captured = CompletableFuture<Pair<ByteArray, ByteArray>>()
        val stream = AudioStream(key, 101, capturePackets = true)
        try {
            val ports = stream.listen(object : AudioStream.Listener {
                override fun onPacket(
                    wire: ByteArray,
                    rtp: ByteArray?,
                    sample: Int?,
                    error: Throwable?,
                ) {
                    if (error == null && rtp != null) captured.complete(wire to rtp)
                }
            })
            DatagramSocket().use { socket ->
                socket.send(DatagramPacket(wire, wire.size, InetAddress.getByName("::1"), ports.first))
            }
            val packet = captured.get(2, TimeUnit.SECONDS)
            assertArrayEquals(wire, packet.first)
            assertArrayEquals(header + payload, packet.second)
        } finally {
            stream.close()
        }
    }

    @Test fun countsWrapGapsAndLatePacketsWithoutMovingExpectedSequenceBackwards() {
        var now = 0L
        val reports = mutableListOf<String>()
        val stats = StreamReceiveStats("test", reports::add) { now }
        fun packet(sequence: Int, timestamp: Int) {
            stats.reading()
            now += 10_000_000L
            stats.received(120, sequence, timestamp)
            now += 50_000L
            stats.processed()
        }
        packet(65534, -20)
        packet(65535, -10)
        packet(0, 0)
        packet(0, 0)
        packet(65535, -10)
        packet(3, 30)
        assertTrue(reports.isEmpty())
        stats.flush(true)
        val line = reports.single()
        for (field in listOf(
            "packets=6", "bytes=720", "seqForwardGaps=2", "lateOrDuplicate=2",
            "seqGapEvents=1", "seqGapMax=2", "expected=1 received=3 missing=2",
            "previousRtpTs=0", "receivedRtpTs=30", "readMaxMs=10",
            "interArrivalMaxMs=10", "processMaxUs=50", "ended=true",
        )) assertTrue("$field missing from $line", line.contains(field))
    }

    @Test fun resetsWindowCountersButRetainsContinuityAndUnsignedTimestamp() {
        var now = 0L
        val reports = mutableListOf<String>()
        val stats = StreamReceiveStats("test", reports::add) { now }
        stats.received(10, 10, -1)
        now = 5_000_000_000L
        stats.processed()
        assertEquals(1, reports.size)
        stats.reading()
        stats.received(20, 12, 40)
        stats.flush(true)
        val line = reports.last()
        assertTrue(line.contains("packets=1 bytes=20"))
        assertTrue(line.contains("seqForwardGaps=1"))
        assertTrue(line.contains("previousRtpTs=4294967295"))
        assertTrue(line.contains("interArrivalMaxMs=5000"))
        stats.flush(true)
        assertTrue(reports.last().contains("packets=0 bytes=0"))
        assertTrue(reports.last().contains("seqGapLast=[none]"))
    }

    @Test fun packetsWithoutSequenceAndThrowingReportDoNotBreakReceiving() {
        val stats = StreamReceiveStats("screen", { throw IllegalStateException("Logger closed") })
        repeat(2) {
            stats.reading()
            stats.received(20)
            stats.processed()
            stats.flush(true)
        }
    }
}
