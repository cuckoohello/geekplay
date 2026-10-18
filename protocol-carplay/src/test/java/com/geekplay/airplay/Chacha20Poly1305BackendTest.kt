package com.geekplay.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Chacha20Poly1305BackendTest {
    @Test
    fun platformAndBouncyCastleOpenersProduceTheSamePlaintext() {
        val key = ByteArray(32) { it.toByte() }
        val nonce = AirPlayCrypto.nonce64(17)
        val aad = ByteArray(128) { (it * 3).toByte() }
        val plaintext = ByteArray(4_096) { (it * 7).toByte() }
        val sealed = AirPlayCrypto.chachaSeal(key, nonce, plaintext, aad)

        val bouncyCastle = Chacha20Poly1305Opener(key, preferPlatform = false)
        val platform = Chacha20Poly1305Opener(key, preferPlatform = true)

        assertArrayEquals(
            plaintext,
            bouncyCastle.openCounter(17, sealed, 0, sealed.size, aad, 0, aad.size),
        )
        assertArrayEquals(
            plaintext,
            platform.openCounter(17, sealed, 0, sealed.size, aad, 0, aad.size),
        )
        assertTrue(platform.backend.startsWith("platform/"))
    }
}
