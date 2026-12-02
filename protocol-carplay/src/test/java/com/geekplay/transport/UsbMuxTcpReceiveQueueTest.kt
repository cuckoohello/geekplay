package com.geekplay.transport

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbMuxTcpReceiveQueueTest {
    @Test
    fun partialReadsReturnQueueCapacityAndPreserveByteOrder() {
        val owner = Owner()
        val socket = owner.connected()
        socket.onPacket(ACK, 101, byteArrayOf(1, 2, 3, 4, 5, 6))
        assertArrayEquals(byteArrayOf(1, 2, 3), socket.recv(3, 1))
        socket.onPacket(ACK, 107, byteArrayOf(7, 8, 9, 10, 11))
        assertArrayEquals(byteArrayOf(4, 5, 6), socket.recv(8, 1))
        assertArrayEquals(byteArrayOf(7, 8, 9, 10, 11), socket.recv(8, 1))
        socket.onPacket(ACK, 112, ByteArray(8) { 12 })
        assertEquals(8, socket.recv(8, 1)?.size)
        assertTrue(owner.flags.none { it and RST != 0 })
        socket.close()
    }

    @Test
    fun overflowFailsTheStreamAndResetsInsteadOfAcknowledgingLostBytes() {
        val owner = Owner()
        val socket = owner.connected()
        socket.onPacket(ACK, 101, ByteArray(8))
        owner.flags.clear()
        socket.onPacket(ACK, 109, byteArrayOf(1))
        val failure = assertThrows(IphoneUsbException.Protocol::class.java) { socket.recv(8, 1) }
        assertTrue(failure.message.orEmpty().contains("exceeded 8 bytes"))
        assertEquals(listOf(RST or ACK), owner.flags)
        assertEquals(1, owner.removals)
        assertThrows(IphoneUsbException.Protocol::class.java) { socket.send(byteArrayOf(2)) }
        socket.close()
        assertEquals(1, owner.removals)
    }

    @Test
    fun overflowWakesAWaitingReaderEvenWhenTheResetCannotBeSent() {
        val owner = Owner()
        val socket = owner.connected()
        owner.refuseReset = true
        val worker = Executors.newSingleThreadExecutor()
        try {
            val result = worker.submit<Boolean> {
                try { socket.recv(8, 10_000); false } catch (_: IphoneUsbException.Protocol) { true }
            }
            socket.onPacket(ACK, 101, ByteArray(9))
            assertTrue(result.get(2, TimeUnit.SECONDS))
            assertEquals(1, owner.removals)
        } finally {
            worker.shutdownNow()
            socket.close()
        }
    }

    @Test
    fun remoteFinDrainsDataButLocalCloseAndAbortDiscardIt() {
        val owner = Owner()
        val remote = owner.connected()
        remote.onPacket(ACK or FIN, 101, byteArrayOf(1, 2))
        assertArrayEquals(byteArrayOf(1, 2), remote.recv(8, 1))
        assertArrayEquals(ByteArray(0), remote.recv(8, 1))
        for (abort in listOf(false, true)) {
            val local = owner.connected()
            local.onPacket(ACK, 101, byteArrayOf(3, 4))
            if (abort) local.abort() else local.close()
            assertArrayEquals(ByteArray(0), local.recv(8, 1))
            val ended = owner.connected()
            ended.onPacket(ACK or FIN, 101, byteArrayOf(5, 6))
            if (abort) ended.abort() else ended.close()
            assertArrayEquals(ByteArray(0), ended.recv(8, 1))
        }
    }

    private class Owner {
        val flags = mutableListOf<Int>()
        var removals = 0
        var refuseReset = false
        fun connected(): Iap2UsbMuxTcpConnection = Iap2UsbMuxTcpConnection(
            sendTcp = { _, _, _, _, flag, _ ->
                flags += flag
                if (refuseReset && flag and RST != 0) throw IphoneUsbException.DeviceUnavailable("reset refused")
            },
            removeFromHost = { removals++ },
            sourcePort = 1,
            destinationPort = 62078,
            maximumReceivedBytes = 8,
        ).also {
            it.beginConnect()
            it.onPacket(SYN or ACK, 100, ByteArray(0))
            assertTrue(it.awaitConnected(1))
            flags.clear()
        }
    }

    private companion object {
        const val FIN = 1
        const val SYN = 2
        const val RST = 4
        const val ACK = 16
    }
}
