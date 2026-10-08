package com.shilapi.xcertplay.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class Chacha20Poly1305OpenerTest {
    @Test
    fun opensCiphertextAndAadSlicesWithoutCopyingThemFirst() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val nonce = AirPlayCrypto.nonce64(3)
        val aad = byteArrayOf(4, 5, 6, 7)
        val plaintext = ByteArray(257) { it.toByte() }
        val sealed = AirPlayCrypto.chachaSeal(key, nonce, plaintext, aad)
        val input = byteArrayOf(99) + sealed + byteArrayOf(98)
        val aadInput = byteArrayOf(97) + aad + byteArrayOf(96)

        val opened = Chacha20Poly1305Opener(key).open(
            nonce,
            input,
            inputOffset = 1,
            inputLength = sealed.size,
            aad = aadInput,
            aadOffset = 1,
            aadLength = aad.size,
        )

        assertArrayEquals(plaintext, opened)
    }

    @Test
    fun counterNonceMatchesWireFormatAndRecoversAfterAuthenticationFailure() {
        val key = ByteArray(32) { (it * 3).toByte() }
        val aad = byteArrayOf(1, 2, 3)
        val plaintext = byteArrayOf(9, 8, 7, 6)
        val sealed = AirPlayCrypto.chachaSeal(key, AirPlayCrypto.nonce64(11), plaintext, aad)
        val opener = Chacha20Poly1305Opener(key)
        val tampered = sealed.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }

        assertThrows(Exception::class.java) {
            opener.openCounter(11, tampered, 0, tampered.size, aad, 0, aad.size)
        }
        assertArrayEquals(
            plaintext,
            opener.openCounter(11, sealed, 0, sealed.size, aad, 0, aad.size),
        )
    }
}
