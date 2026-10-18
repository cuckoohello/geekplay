package com.geekplay.airplay

import android.os.Build
import org.bouncycastle.crypto.Digest
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** BouncyCastle-backed primitives for the CarPlay pairing and control channel. */
object AirPlayCrypto {
    private const val MAC_BITS = 128
    private const val NONCE_SIZE = 12
    private const val LABEL_SIZE = 8
    private val random = SecureRandom()

    data class X25519KeyPair(val privateKey: ByteArray, val publicKey: ByteArray)
    data class Ed25519KeyPair(val privateKey: ByteArray, val publicKey: ByteArray)

    fun x25519Generate(): X25519KeyPair {
        val privateKey = X25519PrivateKeyParameters(random)
        return X25519KeyPair(privateKey.encoded, privateKey.generatePublicKey().encoded)
    }

    fun x25519Shared(privateKeyRaw: ByteArray, peerPublicKeyRaw: ByteArray): ByteArray {
        val privateKey = X25519PrivateKeyParameters(privateKeyRaw, 0)
        val peerPublicKey = X25519PublicKeyParameters(peerPublicKeyRaw, 0)
        val shared = ByteArray(X25519PrivateKeyParameters.SECRET_SIZE)
        privateKey.generateSecret(peerPublicKey, shared, 0)
        return shared
    }

    fun ed25519Generate(): Ed25519KeyPair {
        val privateKey = Ed25519PrivateKeyParameters(random)
        return Ed25519KeyPair(privateKey.encoded, privateKey.generatePublicKey().encoded)
    }

    fun ed25519Sign(privateKeyRaw: ByteArray, data: ByteArray): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(privateKeyRaw, 0))
        signer.update(data, 0, data.size)
        return signer.generateSignature()
    }

    fun ed25519Verify(publicKeyRaw: ByteArray, data: ByteArray, signature: ByteArray): Boolean = try {
        val signer = Ed25519Signer()
        signer.init(false, Ed25519PublicKeyParameters(publicKeyRaw, 0))
        signer.update(data, 0, data.size)
        signer.verifySignature(signature)
    } catch (_: Exception) {
        false
    }

    fun hkdfSha512(
        inputKeyMaterial: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        length: Int = 32,
    ): ByteArray {
        val generator = HKDFBytesGenerator(SHA512Digest())
        generator.init(HKDFParameters(inputKeyMaterial, salt, info))
        val output = ByteArray(length)
        generator.generateBytes(output, 0, length)
        return output
    }

    fun sha512(vararg parts: ByteArray): ByteArray = digest(SHA512Digest(), parts)

    fun chachaSeal(
        key: ByteArray,
        nonce: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray = ByteArray(0),
    ): ByteArray {
        val cipher = ChaCha20Poly1305()
        cipher.init(true, AEADParameters(KeyParameter(key), MAC_BITS, nonce, aad))
        val output = ByteArray(cipher.getOutputSize(plaintext.size))
        val length = cipher.processBytes(plaintext, 0, plaintext.size, output, 0)
        cipher.doFinal(output, length)
        return output
    }

    fun chachaOpen(
        key: ByteArray,
        nonce: ByteArray,
        ciphertextAndTag: ByteArray,
        aad: ByteArray = ByteArray(0),
    ): ByteArray = chachaOpen(
        key = key,
        nonce = nonce,
        ciphertextAndTag = ciphertextAndTag,
        ciphertextOffset = 0,
        ciphertextLength = ciphertextAndTag.size,
        aad = aad,
    )

    internal fun chachaOpen(
        key: ByteArray,
        nonce: ByteArray,
        ciphertextAndTag: ByteArray,
        ciphertextOffset: Int,
        ciphertextLength: Int,
        aad: ByteArray = ByteArray(0),
    ): ByteArray = Chacha20Poly1305Opener(key).open(
        nonce = nonce,
        input = ciphertextAndTag,
        inputOffset = ciphertextOffset,
        inputLength = ciphertextLength,
        aad = aad,
        aadOffset = 0,
        aadLength = aad.size,
    )

    /** 12-byte nonce: four zero bytes followed by an eight-byte little-endian counter. */
    fun nonce64(counter: Long): ByteArray {
        val nonce = ByteArray(NONCE_SIZE)
        var value = counter
        for (index in 4 until NONCE_SIZE) {
            nonce[index] = value.toByte()
            value = value ushr 8
        }
        return nonce
    }

    /** 12-byte nonce from an eight-byte ASCII label placed after four zero bytes. */
    fun nonceLabel(label: String): ByteArray {
        val nonce = ByteArray(NONCE_SIZE)
        val ascii = label.asciiBytes()
        ascii.copyInto(nonce, 4, 0, minOf(ascii.size, LABEL_SIZE))
        return nonce
    }

    private fun digest(digest: Digest, parts: Array<out ByteArray>): ByteArray {
        for (part in parts) digest.update(part, 0, part.size)
        val output = ByteArray(digest.digestSize)
        digest.doFinal(output, 0)
        return output
    }
}

/** Reuses BouncyCastle's engine and key schedule on a single receive thread. */
internal class Chacha20Poly1305Opener(
    key: ByteArray,
    preferPlatform: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P,
) {
    private val cipher = ChaCha20Poly1305()
    private val keyParameter = KeyParameter(key)
    private val platformKey = SecretKeySpec(key.copyOf(), "ChaCha20")
    private val platformCipher =
        if (preferPlatform) {
            runCatching { Cipher.getInstance("ChaCha20-Poly1305") }.getOrNull()
        } else {
            null
        }
    private val counterNonce = ByteArray(NONCE_SIZE)
    val backend: String =
        platformCipher?.provider?.name?.let { "platform/$it" } ?: "bouncycastle"

    fun openCounter(
        counter: Long,
        input: ByteArray,
        inputOffset: Int,
        inputLength: Int,
        aad: ByteArray,
        aadOffset: Int,
        aadLength: Int,
    ): ByteArray {
        val output = ByteArray((inputLength - TAG_SIZE).coerceAtLeast(0))
        val length = openCounterInto(
            counter = counter,
            input = input,
            inputOffset = inputOffset,
            inputLength = inputLength,
            aad = aad,
            aadOffset = aadOffset,
            aadLength = aadLength,
            output = output,
            outputOffset = 0,
        )
        return if (length == output.size) output else output.copyOf(length)
    }

    fun openCounterInto(
        counter: Long,
        input: ByteArray,
        inputOffset: Int,
        inputLength: Int,
        aad: ByteArray,
        aadOffset: Int,
        aadLength: Int,
        output: ByteArray,
        outputOffset: Int,
    ): Int {
        var value = counter
        for (index in 4 until counterNonce.size) {
            counterNonce[index] = value.toByte()
            value = value ushr 8
        }
        return openInto(
            nonce = counterNonce,
            input = input,
            inputOffset = inputOffset,
            inputLength = inputLength,
            aad = aad,
            aadOffset = aadOffset,
            aadLength = aadLength,
            output = output,
            outputOffset = outputOffset,
        )
    }

    fun open(
        nonce: ByteArray,
        input: ByteArray,
        inputOffset: Int,
        inputLength: Int,
        aad: ByteArray,
        aadOffset: Int,
        aadLength: Int,
    ): ByteArray {
        val output = ByteArray(ciphertextSize(inputLength))
        val outputLength = openInto(
            nonce = nonce,
            input = input,
            inputOffset = inputOffset,
            inputLength = inputLength,
            aad = aad,
            aadOffset = aadOffset,
            aadLength = aadLength,
            output = output,
            outputOffset = 0,
        )
        return if (outputLength == output.size) output else output.copyOf(outputLength)
    }

    private fun openInto(
        nonce: ByteArray,
        input: ByteArray,
        inputOffset: Int,
        inputLength: Int,
        aad: ByteArray,
        aadOffset: Int,
        aadLength: Int,
        output: ByteArray,
        outputOffset: Int,
    ): Int {
        requireRange(input, inputOffset, inputLength, "input")
        requireRange(aad, aadOffset, aadLength, "aad")
        platformCipher?.let { platform ->
            platform.init(Cipher.DECRYPT_MODE, platformKey, IvParameterSpec(nonce))
            if (aadLength > 0) platform.updateAAD(aad, aadOffset, aadLength)
            val outputLength = platform.getOutputSize(inputLength)
            require(outputOffset >= 0 && outputOffset <= output.size - outputLength) {
                "Invalid output range offset=$outputOffset length=$outputLength size=${output.size}"
            }
            return platform.doFinal(input, inputOffset, inputLength, output, outputOffset)
        }
        cipher.init(false, ParametersWithIV(keyParameter, nonce))
        if (aadLength > 0) cipher.processAADBytes(aad, aadOffset, aadLength)
        val outputLength = cipher.getOutputSize(inputLength)
        require(outputOffset >= 0 && outputOffset <= output.size - outputLength) {
            "Invalid output range offset=$outputOffset length=$outputLength size=${output.size}"
        }
        val processed =
            cipher.processBytes(input, inputOffset, inputLength, output, outputOffset)
        return processed + cipher.doFinal(output, outputOffset + processed)
    }

    private fun ciphertextSize(inputLength: Int): Int =
        (inputLength - TAG_SIZE).coerceAtLeast(0)

    private fun requireRange(bytes: ByteArray, offset: Int, length: Int, name: String) {
        require(offset >= 0 && length >= 0 && offset <= bytes.size - length) {
            "Invalid $name range offset=$offset length=$length size=${bytes.size}"
        }
    }

    private companion object {
        const val NONCE_SIZE = 12
        const val TAG_SIZE = 16
    }
}

/** Reuses BouncyCastle's engine and key schedule on one serialized send path. */
internal class Chacha20Poly1305Sealer(key: ByteArray) {
    private val cipher = ChaCha20Poly1305()
    private val keyParameter = KeyParameter(key)
    private val counterNonce = ByteArray(NONCE_SIZE)

    fun sealCounter(
        counter: Long,
        input: ByteArray,
        inputOffset: Int,
        inputLength: Int,
        aad: ByteArray,
        aadOffset: Int,
        aadLength: Int,
        output: ByteArray,
        outputOffset: Int,
    ): Int {
        requireRange(input, inputOffset, inputLength, "input")
        requireRange(aad, aadOffset, aadLength, "aad")
        var value = counter
        for (index in 4 until counterNonce.size) {
            counterNonce[index] = value.toByte()
            value = value ushr 8
        }
        cipher.init(true, ParametersWithIV(keyParameter, counterNonce))
        if (aadLength > 0) cipher.processAADBytes(aad, aadOffset, aadLength)
        val outputLength = cipher.getOutputSize(inputLength)
        require(outputOffset >= 0 && outputOffset <= output.size - outputLength) {
            "Invalid output range offset=$outputOffset length=$outputLength size=${output.size}"
        }
        val processed =
            cipher.processBytes(input, inputOffset, inputLength, output, outputOffset)
        return processed + cipher.doFinal(output, outputOffset + processed)
    }

    private fun requireRange(bytes: ByteArray, offset: Int, length: Int, name: String) {
        require(offset >= 0 && length >= 0 && offset <= bytes.size - length) {
            "Invalid $name range offset=$offset length=$length size=${bytes.size}"
        }
    }

    private companion object {
        const val NONCE_SIZE = 12
    }
}
