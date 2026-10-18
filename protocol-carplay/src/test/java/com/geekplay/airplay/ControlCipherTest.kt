package com.geekplay.airplay

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ControlCipherTest {
    @Test
    fun incrementalDecryptSurvivesEveryTcpFragmentBoundary() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val sender = ControlCipher(ByteArray(32), key)
        val receiver = ControlCipher(key, ByteArray(32))
        val plaintext = ByteArray(32_000) { (it * 31).toByte() }
        val encrypted = sender.encrypt(plaintext)
        val opened = ByteArrayOutputStream()

        encrypted.indices.forEach { index ->
            opened.write(receiver.decryptChunk(encrypted, index, 1))
        }

        assertArrayEquals(plaintext, opened.toByteArray())
        assertEquals(0, receiver.pendingEncryptedBytes)
    }

    @Test
    fun incrementalDecryptOpensMultipleRecordsAndPreservesNonceContinuity() {
        val key = ByteArray(32) { (it + 7).toByte() }
        val sender = ControlCipher(ByteArray(32), key)
        val receiver = ControlCipher(key, ByteArray(32))
        val first = ByteArray(40_000) { it.toByte() }
        val second = ByteArray(100) { (255 - it).toByte() }
        val wire = sender.encrypt(first) + sender.encrypt(second)

        val opened = receiver.decryptChunk(wire, 0, wire.size)

        assertArrayEquals(first + second, opened)
        assertEquals(0, receiver.pendingEncryptedBytes)
    }

    @Test
    fun incompleteRecordIsRetainedWithoutReturningUnauthenticatedBytes() {
        val key = ByteArray(32) { 3 }
        val sender = ControlCipher(ByteArray(32), key)
        val receiver = ControlCipher(key, ByteArray(32))
        val wire = sender.encrypt(byteArrayOf(1, 2, 3, 4))

        assertEquals(0, receiver.decryptChunk(wire, 0, wire.size - 1).size)
        assertEquals(wire.size - 1, receiver.pendingEncryptedBytes)
        assertArrayEquals(
            byteArrayOf(1, 2, 3, 4),
            receiver.decryptChunk(wire, wire.size - 1, 1),
        )
        assertEquals(0, receiver.pendingEncryptedBytes)
    }

    @Test
    fun incrementalDecryptValidatesSourceWindow() {
        val receiver = ControlCipher(ByteArray(32), ByteArray(32))
        assertThrows(IllegalArgumentException::class.java) {
            receiver.decryptChunk(ByteArray(4), 3, 2)
        }
    }

    @Test
    fun emptyPlaintextStillProducesOneAuthenticatedRecord() {
        val key = ByteArray(32) { 9 }
        val sender = ControlCipher(ByteArray(32), key)
        val receiver = ControlCipher(key, ByteArray(32))

        val wire = sender.encrypt(ByteArray(0))

        assertEquals(18, wire.size)
        assertArrayEquals(ByteArray(0), receiver.decryptChunk(wire, 0, wire.size))
        assertEquals(0, receiver.pendingEncryptedBytes)
    }

    @Test
    fun directSealerSupportsSourceAndDestinationOffsets() {
        val key = ByteArray(32) { 4 }
        val input = byteArrayOf(99, 1, 2, 3, 88)
        val aad = byteArrayOf(77, 3, 0, 66)
        val output = ByteArray(32)
        val sealer = Chacha20Poly1305Sealer(key)

        val count = sealer.sealCounter(
            counter = 5,
            input = input,
            inputOffset = 1,
            inputLength = 3,
            aad = aad,
            aadOffset = 1,
            aadLength = 2,
            output = output,
            outputOffset = 4,
        )
        val opened = Chacha20Poly1305Opener(key).openCounter(
            counter = 5,
            input = output,
            inputOffset = 4,
            inputLength = count,
            aad = aad,
            aadOffset = 1,
            aadLength = 2,
        )

        assertArrayEquals(byteArrayOf(1, 2, 3), opened)
    }
}
