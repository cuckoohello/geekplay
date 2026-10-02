package com.shilapi.xcertplay.iap2.session

import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2FileTransferSessionTest {
    @Test(timeout = 5_000)
    fun controlAndFileTransferPayloadsRemainOnSeparateSessions() {
        val accessoryStream = MemoryStream()
        val phoneStream = MemoryStream()
        accessoryStream.peer = phoneStream
        phoneStream.peer = accessoryStream

        Iap2Session.openWireless(accessoryStream).use { accessory ->
            Iap2Session.openTunnel(phoneStream).use { phone ->
                assertTrue(phone.awaitReady(2_000))
                assertTrue(accessory.awaitReady(2_000))

                phone.sendFileTransfer(byteArrayOf(7, 0x04, 1, 2))
                phone.send(Iap2Frame(0x5001, byteArrayOf(3, 4)))

                assertArrayEquals(
                    byteArrayOf(7, 0x04, 1, 2),
                    accessory.recvFileTransfer(2_000),
                )
                val control = requireNotNull(accessory.recv(2_000))
                assertEquals(0x5001, control.messageId)
                assertArrayEquals(byteArrayOf(3, 4), control.payload)
            }
        }
    }

    private class MemoryStream : BlockingDuplexByteStream {
        lateinit var peer: MemoryStream
        private val incoming = LinkedBlockingQueue<ByteArray>()
        @Volatile private var closed = false

        override fun send(data: ByteArray) {
            peer.incoming.offer(data.copyOf())
        }

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? =
            if (closed) byteArrayOf() else incoming.poll(timeoutMillis, TimeUnit.MILLISECONDS)

        override fun close() {
            closed = true
            incoming.offer(byteArrayOf())
        }
    }
}
