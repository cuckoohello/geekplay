package com.shilapi.xcertplay.androidlink

import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.concurrent.Executor
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AndroidLinkKeyNegotiatorTest {
    private val context
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearPairings() {
        context.getSharedPreferences("android_link_pairings", 0).edit().clear().commit()
    }

    @Test
    fun normalAndQuickPairingDeriveTheSameSessionKeyOnBothSides() {
        val pin = "ABEiM0RV".toByteArray()
        val peerId = "phone-1".toByteArray()
        val phoneAuthentication = keyPair()
        val normal = phoneRequest(pin, peerId, phoneAuthentication, includeAuthenticationKey = true)
        val negotiator = AndroidLinkKeyNegotiator(pin, AndroidLinkPairingStore(context))

        val normalResult = negotiator.negotiate(normal.request)
            as AndroidLinkKeyNegotiator.Result.Accepted

        assertEquals(AndroidLinkKeyNegotiator.RESULT_OK, normalResult.response.result)
        assertArrayEquals(
            normalResult.sessionKey,
            phoneSessionKey(
                normal.agreement,
                normalResult.response.agreementPublicKey,
                normal.request.nonce,
                normalResult.response.nonce,
            ),
        )
        verifyServerResponse(normal.request, normalResult.response, pin)

        val quick = phoneRequest(pin, peerId, phoneAuthentication, includeAuthenticationKey = false)
        val quickResult = negotiator.negotiate(quick.request)
            as AndroidLinkKeyNegotiator.Result.Accepted

        assertEquals(AndroidLinkKeyNegotiator.RESULT_OK, quickResult.response.result)
        assertArrayEquals(
            quickResult.sessionKey,
            phoneSessionKey(
                quick.agreement,
                quickResult.response.agreementPublicKey,
                quick.request.nonce,
                quickResult.response.nonce,
            ),
        )
    }

    @Test
    fun unknownQuickPeerRequestsNormalProcedure() {
        val pin = "ABEiM0RV".toByteArray()
        val request = phoneRequest(
            pin,
            "unknown".toByteArray(),
            keyPair(),
            includeAuthenticationKey = false,
        ).request

        val result = AndroidLinkKeyNegotiator(
            pin,
            AndroidLinkPairingStore(context),
        ).negotiate(request) as AndroidLinkKeyNegotiator.Result.UserConfirmationRequired

        assertEquals(
            AndroidLinkKeyNegotiator.RESULT_NEED_NORMAL_PROCEDURE,
            result.response.result,
        )
    }

    @Test
    fun invalidQuickSignatureDoesNotDeleteExistingPairing() {
        val pin = "ABEiM0RV".toByteArray()
        val peerId = "phone-1".toByteArray()
        val phoneAuthentication = keyPair()
        val negotiator = AndroidLinkKeyNegotiator(pin, AndroidLinkPairingStore(context))
        val normal = phoneRequest(pin, peerId, phoneAuthentication, includeAuthenticationKey = true)
        assertTrue(negotiator.negotiate(normal.request) is AndroidLinkKeyNegotiator.Result.Accepted)

        val quick = phoneRequest(pin, peerId, phoneAuthentication, includeAuthenticationKey = false)
        val invalid = quick.request.copy(agreementPublicKeySignature = byteArrayOf(1))
        assertTrue(negotiator.negotiate(invalid) is AndroidLinkKeyNegotiator.Result.Failed)

        assertTrue(negotiator.negotiate(quick.request) is AndroidLinkKeyNegotiator.Result.Accepted)
    }

    @Test
    fun authServerClosedBeforeQueuedStartDoesNotOpenAListener() {
        val pending = mutableListOf<Runnable>()
        val mux = AoaSocketMultiplexer(NoOpStream, {}, {})
        val server = AndroidLinkAuthServer(
            mux = mux,
            negotiator = AndroidLinkKeyNegotiator(
                "ABEiM0RV".toByteArray(),
                AndroidLinkPairingStore(context),
            ),
            executor = Executor(pending::add),
            onPhoneIdentified = {},
            onUserConfirmationRequired = {},
            onAuthenticated = {},
            onFailure = { throw AssertionError(it) },
        )

        server.start()
        server.close()
        pending.single().run()

        assertNull(ReflectionHelpers.getField(server, "serverSocket"))
    }

    private data class PhoneRequest(
        val request: AndroidLinkAuthRequest,
        val agreement: KeyPair,
    )

    private fun phoneRequest(
        pin: ByteArray,
        peerId: ByteArray,
        authentication: KeyPair,
        includeAuthenticationKey: Boolean,
    ): PhoneRequest {
        val agreement = keyPair()
        val agreementBytes = encodePublicKey(agreement.public as ECPublicKey)
        val nonce = ByteArray(32) { (it + 1).toByte() }
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(authentication.private)
            update(agreementBytes + nonce)
            sign()
        }
        val authenticationBytes =
            if (includeAuthenticationKey) encodePublicKey(authentication.public as ECPublicKey)
            else ByteArray(0)
        val hmac = if (includeAuthenticationKey) {
            Mac.getInstance("HmacSHA256").run {
                init(
                    SecretKeySpec(
                        MessageDigest.getInstance("SHA-256").digest(nonce + pin),
                        "HmacSHA256",
                    ),
                )
                doFinal(authenticationBytes)
            }
        } else {
            ByteArray(0)
        }
        return PhoneRequest(
            request = AndroidLinkAuthRequest(
                version = 1,
                authenticationPublicKey = authenticationBytes,
                authenticationPublicKeyHmac = hmac,
                agreementPublicKey = agreementBytes,
                agreementPublicKeySignature = signature,
                nonce = nonce,
                peerId = peerId,
                model = "test phone",
                userConfirmed = false,
            ),
            agreement = agreement,
        )
    }

    private fun verifyServerResponse(
        request: AndroidLinkAuthRequest,
        response: AndroidLinkAuthResponse,
        pin: ByteArray,
    ) {
        val expectedHmac = Mac.getInstance("HmacSHA256").run {
            init(
                SecretKeySpec(
                    MessageDigest.getInstance("SHA-256").digest(
                        response.nonce + request.nonce + pin,
                    ),
                    "HmacSHA256",
                ),
            )
            doFinal(response.authenticationPublicKey + request.authenticationPublicKey)
        }
        assertArrayEquals(expectedHmac, response.authenticationPublicKeyHmac)
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(decodePublicKey(response.authenticationPublicKey))
        verifier.update(
            response.agreementPublicKey +
                request.agreementPublicKey +
                response.nonce +
                request.nonce,
        )
        assertEquals(true, verifier.verify(response.agreementPublicKeySignature))
    }

    private fun phoneSessionKey(
        phoneAgreement: KeyPair,
        serverAgreementBytes: ByteArray,
        phoneNonce: ByteArray,
        serverNonce: ByteArray,
    ): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(phoneAgreement.private)
        agreement.doPhase(decodePublicKey(serverAgreementBytes), true)
        val salt = MessageDigest.getInstance("SHA-256").digest(phoneNonce + serverNonce)
        val pseudoRandomKey = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(salt, "HmacSHA256"))
            doFinal(agreement.generateSecret())
        }
        return Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(pseudoRandomKey, "HmacSHA256"))
            doFinal("session_key".toByteArray() + byteArrayOf(1))
        }.copyOf(16)
    }

    private fun keyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }

    private fun encodePublicKey(publicKey: ECPublicKey): ByteArray =
        coordinate(publicKey.w.affineX.toByteArray()) +
            coordinate(publicKey.w.affineY.toByteArray())

    private fun coordinate(value: ByteArray): ByteArray = when {
        value.size == 32 -> value
        value.size == 33 && value[0] == 0.toByte() -> value.copyOfRange(1, value.size)
        value.size < 32 -> ByteArray(32 - value.size) + value
        else -> error("Invalid coordinate")
    }

    private fun decodePublicKey(encoded: ByteArray): PublicKey {
        val parameters = AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
        return KeyFactory.getInstance("EC").generatePublic(
            ECPublicKeySpec(
                ECPoint(
                    BigInteger(1, encoded.copyOfRange(0, 32)),
                    BigInteger(1, encoded.copyOfRange(32, 64)),
                ),
                parameters,
            ),
        )
    }

    private object NoOpStream : BlockingDuplexByteStream {
        override fun send(data: ByteArray) = Unit
        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? = null
        override fun close() = Unit
    }
}
