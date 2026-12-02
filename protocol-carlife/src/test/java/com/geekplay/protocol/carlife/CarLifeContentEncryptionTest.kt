package com.geekplay.protocol.carlife

import java.security.KeyFactory
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeContentEncryptionTest {
    @Test
    fun proofMatchesAnIndependentMd5VectorAndRejectsWrongOrMalformedProofs() {
        val phone = CarLifeTestPhone()
        val challenge = "000102030405060708090a0b0c0d0e0f"
        val expected = "2dfe9e72f969173d3f3626fa46480c69"
        assertEquals(expected, CarLifePhoneProof.expected(phone.info, challenge))
        assertTrue(CarLifePhoneProof.matches(phone.info, challenge, expected.uppercase()))
        assertFalse(CarLifePhoneProof.matches(phone.info, challenge, "0".repeat(32)))
        assertFalse(CarLifePhoneProof.matches(phone.info, challenge, "bad"))
        assertFalse(CarLifePhoneProof.matches(phone.info.copy(model = "different"), challenge, expected))
    }

    @Test
    fun rsaKeyIsStableUntilInstalledAndAesMatchesOpenSslVectors() {
        val content = CarLifeContentEncryption()
        try {
            val publicKey = content.publicKey()
            assertEquals(publicKey, content.publicKey())
            val rsa = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(
                android.util.Base64.decode(publicKey, android.util.Base64.DEFAULT))) as RSAPublicKey
            assertEquals(2048, rsa.modulus.bitLength())
            val phone = CarLifeTestPhone()
            content.installWrappedKey(phone.wrapKey(publicKey))
            assertFalse(content.enabled)
            assertTrue(content.keyInstalled)
            val beforeActivation = frame(byteArrayOf(1, 2, 3))
            assertSame(beforeActivation, content.encode(beforeActivation))
            assertSame(beforeActivation, content.decode(beforeActivation))
            content.activate()
            assertTrue(content.enabled)
            // Independent OpenSSL AES-128-ECB/PKCS#7 vectors with key 00..0f.
            assertArrayEquals(hex("621934de29018d49ba9bb3f3299764b8"),
                content.encode(frame("CarLife".toByteArray())).payload)
            assertEquals(0, content.encode(frame(ByteArray(0))).payload.size)
            assertArrayEquals("CarLife".toByteArray(), content.decode(frame(
                hex("621934de29018d49ba9bb3f3299764b8"))).payload)
        } finally { content.close() }
    }

    @Test
    fun encryptedBodiesRoundTripAcrossUsbAndEveryWirelessChannelHeader() {
        for (keySize in listOf(16, 24, 32)) {
            val phone = CarLifeTestPhone(ByteArray(keySize) { it.toByte() })
            val content = CarLifeContentEncryption()
            try {
                val plaintext = frame(byteArrayOf(1, 2, 3))
                assertSame(plaintext, content.encode(plaintext))
                assertSame(plaintext, content.decode(plaintext))
                content.installWrappedKey(phone.wrapKey(content.publicKey()))
                content.activate()
                for (channel in 1..7) {
                    val original = CarLifeFrame(channel, 0x00030006, byteArrayOf(1, 2, 3, 4, 5),
                        timestamp = if (CarLifeChannel.usesShortHeader(channel)) 0 else 123)
                    val sealed = content.encode(original)
                    assertEquals(16, sealed.payload.size)
                    val usb = CarLifeFrameCodec.decode(CarLifeFrameCodec.encode(sealed))
                    val wifi = CarLifeFrameCodec.decodeBody(channel, CarLifeFrameCodec.encodeBody(sealed))
                    for (wire in listOf(usb, wifi)) {
                        val opened = content.decode(wire)
                        assertEquals(original.channel, opened.channel)
                        assertEquals(original.serviceType, opened.serviceType)
                        assertEquals(original.timestamp, opened.timestamp)
                        assertArrayEquals(original.payload, opened.payload)
                        assertArrayEquals(original.payload, phone.decrypt(wire).payload)
                    }
                }
            } finally { content.close() }
        }
    }

    @Test
    fun sealedKeyConfirmationIsLimitedToAnEmptyBodyAndDoesNotActivateTraffic() {
        val content = CarLifeContentEncryption()
        val phone = CarLifeTestPhone()
        try {
            content.installWrappedKey(phone.wrapKey(content.publicKey()))
            val ready = CarLifeTestPhone.command(CarLifeService.MOBILE_CONTENT_ENCRYPTION_READY)
            assertEquals(0, content.decodeKeyConfirmation(phone.encrypt(ready)).payload.size)
            assertFalse(content.enabled)
            assertCryptoFailure { content.decodeKeyConfirmation(phone.encrypt(ready.copy(payload = byteArrayOf(8, 0)))) }
            assertCryptoFailure { content.decodeKeyConfirmation(ready.copy(payload = ByteArray(15))) }
        } finally { content.close() }
    }

    @Test
    fun malformedKeysOrCiphertextFailWithoutReturningPlaintext() {
        val phone = CarLifeTestPhone()
        for (keySize in listOf(0, 8, 17)) {
            val content = CarLifeContentEncryption()
            val publicKey = content.publicKey()
            assertCryptoFailure { content.installWrappedKey(phone.wrapKey(publicKey, ByteArray(keySize))) }
            assertFalse(content.enabled)
            content.close()
        }
        val content = CarLifeContentEncryption()
        try {
            assertCryptoFailure { content.installWrappedKey("not-a-key") }
            content.installWrappedKey(phone.wrapKey(content.publicKey()))
            content.activate()
            assertCryptoFailure { content.decode(frame(ByteArray(15))) }
            // Create an AES block with definitely invalid PKCS#7 padding, not probabilistic bit flips.
            val noPadding = Cipher.getInstance("AES/ECB/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(phone.key, "AES"))
            }
            assertCryptoFailure { content.decode(frame(noPadding.doFinal(ByteArray(16)))) }
        } finally { content.close() }
        assertCryptoFailure { content.encode(frame(ByteArray(0))) }
        assertCryptoFailure { content.decode(frame(ByteArray(0))) }
        assertCryptoFailure { content.publicKey() }
    }

    private fun assertCryptoFailure(operation: () -> Unit) {
        val error = assertThrows(CarLifeConnectionException::class.java, operation)
        assertEquals(CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED, error.failureKind)
    }
    private fun frame(payload: ByteArray) = CarLifeFrame(CarLifeChannel.COMMAND, 0x00018007, payload)
    private fun hex(value: String) = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
