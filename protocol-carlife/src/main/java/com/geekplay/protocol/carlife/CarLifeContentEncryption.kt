package com.geekplay.protocol.carlife

import android.util.Base64
import java.io.Closeable
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

internal object CarLifePhoneProof {
    fun challenge(): String = hex(ByteArray(16).also(SecureRandom()::nextBytes))

    fun expected(info: CarLifeDeviceInfo, challenge: String): String {
        val digest = MessageDigest.getInstance("MD5")
        for (part in listOf("CARLIFE", info.brand.orEmpty(), info.model.orEmpty(), info.sdk.orEmpty(), challenge)) {
            digest.update(part.toByteArray(Charsets.UTF_8))
        }
        return hex(digest.digest())
    }

    fun matches(info: CarLifeDeviceInfo, challenge: String, proof: String): Boolean =
        proof.length == 32 && proof.all { it.digitToIntOrNull(16) != null } &&
            MessageDigest.isEqual(
                expected(info, challenge).toByteArray(Charsets.US_ASCII),
                proof.lowercase(Locale.ROOT).toByteArray(Charsets.US_ASCII),
            )

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}

/** Session-owned CarLife content cipher. Framing stays outside encryption. */
internal class CarLifeContentEncryption : Closeable {
    private var rsaKeys: KeyPair? = null
    private var encryptor: Cipher? = null
    private var decryptor: Cipher? = null
    private var closed = false
    private var active = false

    val enabled: Boolean get() = synchronized(this) { active }
    val keyInstalled: Boolean get() = synchronized(this) { encryptor != null }

    @Synchronized
    fun publicKey(): String = cryptographicOperation("Could not create CarLife RSA key") {
        checkOpen()
        check(!keyInstalled) { "CarLife content key is already installed" }
        val keys = rsaKeys ?: KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048)
        }.generateKeyPair().also { rsaKeys = it }
        Base64.encodeToString(keys.public.encoded, Base64.NO_WRAP)
    }

    @Synchronized
    fun installWrappedKey(wrapped: String) = cryptographicOperation("Could not install CarLife content key") {
        checkOpen()
        check(!keyInstalled) { "CarLife content key is already installed" }
        val keys = checkNotNull(rsaKeys) { "CarLife RSA key was not requested" }
        require(wrapped.length <= 1024) { "CarLife wrapped key is too large" }
        val ciphertext = Base64.decode(wrapped, Base64.DEFAULT)
        require(ciphertext.size == 256) { "Invalid CarLife RSA ciphertext length" }
        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        rsa.init(Cipher.DECRYPT_MODE, keys.private)
        val keyBytes = rsa.doFinal(ciphertext)
        try {
            require(keyBytes.size in listOf(16, 24, 32)) { "Invalid CarLife AES key length" }
            val key = SecretKeySpec(keyBytes, "AES")
            val send = Cipher.getInstance("AES/ECB/PKCS5Padding").apply { init(Cipher.ENCRYPT_MODE, key) }
            val receive = Cipher.getInstance("AES/ECB/PKCS5Padding").apply { init(Cipher.DECRYPT_MODE, key) }
            encryptor = send
            decryptor = receive
        } finally {
            keyBytes.fill(0)
            rsaKeys = null
        }
    }

    @Synchronized
    fun activate() = cryptographicOperation("Could not activate CarLife content encryption") {
        checkOpen()
        check(keyInstalled) { "CarLife content key is not installed" }
        check(!active) { "CarLife content encryption is already active" }
        active = true
    }

    /** Some peers seal the empty key-confirmation body before normal traffic is enabled. */
    @Synchronized
    fun decodeKeyConfirmation(frame: CarLifeFrame): CarLifeFrame =
        cryptographicOperation("Invalid CarLife encrypted key confirmation") {
            checkOpen()
            check(keyInstalled && !active) { "CarLife key confirmation is out of order" }
            require(frame.payload.size == 16) { "Invalid CarLife key-confirmation length" }
            val plaintext = checkNotNull(decryptor).doFinal(frame.payload)
            require(plaintext.isEmpty()) { "Nonempty CarLife key confirmation" }
            frame.copy(payload = plaintext)
        }

    @Synchronized
    fun encode(frame: CarLifeFrame): CarLifeFrame {
        checkOpen()
        if (!active || frame.payload.isEmpty()) return frame
        val cipher = encryptor ?: return frame
        return cryptographicOperation("CarLife content encryption failed") {
            frame.copy(payload = cipher.doFinal(frame.payload))
        }
    }

    @Synchronized
    fun decode(frame: CarLifeFrame): CarLifeFrame {
        checkOpen()
        if (!active) return frame
        val cipher = decryptor ?: return frame
        // Empty keepalives have no encrypted body, including the phone's encryption-ready signal.
        if (frame.payload.isEmpty()) return frame
        return cryptographicOperation("CarLife content decryption failed") {
            require(frame.payload.size % 16 == 0) { "Invalid CarLife AES ciphertext length" }
            frame.copy(payload = cipher.doFinal(frame.payload))
        }
    }

    @Synchronized
    override fun close() {
        closed = true
        active = false
        rsaKeys = null
        encryptor = null
        decryptor = null
    }

    private fun checkOpen() {
        if (closed) throw CarLifeConnectionException(
            CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED,
            "CarLife content cipher is closed",
        )
    }

    private inline fun <Value> cryptographicOperation(message: String, operation: () -> Value): Value =
        try {
            operation()
        } catch (error: CarLifeConnectionException) {
            throw error
        } catch (error: Exception) {
            throw CarLifeConnectionException(CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED, message, error)
        }
}
