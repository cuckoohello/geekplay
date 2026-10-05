package com.shilapi.xcertplay.androidlink

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal data class AndroidLinkAuthRequest(
    val version: Int,
    val authenticationPublicKey: ByteArray,
    val authenticationPublicKeyHmac: ByteArray,
    val agreementPublicKey: ByteArray,
    val agreementPublicKeySignature: ByteArray,
    val nonce: ByteArray,
    val peerId: ByteArray,
    val model: String,
    val userConfirmed: Boolean,
) {
    companion object {
        fun decode(bytes: ByteArray): AndroidLinkAuthRequest {
            val fields = ProtoWire.parse(bytes)
            return AndroidLinkAuthRequest(
                version = fields.varint(1).toInt(),
                authenticationPublicKey = fields.bytes(2),
                authenticationPublicKeyHmac = fields.bytes(3),
                agreementPublicKey = fields.bytes(4),
                agreementPublicKeySignature = fields.bytes(5),
                nonce = fields.bytes(6),
                peerId = fields.bytes(7),
                model = fields.string(8),
                userConfirmed = fields.varint(9) != 0L,
            )
        }
    }
}

internal data class AndroidLinkAuthResponse(
    val version: Int = 1,
    val authenticationPublicKey: ByteArray = ByteArray(0),
    val authenticationPublicKeyHmac: ByteArray = ByteArray(0),
    val agreementPublicKey: ByteArray = ByteArray(0),
    val agreementPublicKeySignature: ByteArray = ByteArray(0),
    val nonce: ByteArray = ByteArray(0),
    val result: Int,
) {
    fun encode(): ByteArray = ProtoWire.encode {
        int32(1, version)
        bytes(2, authenticationPublicKey)
        bytes(3, authenticationPublicKeyHmac)
        bytes(4, agreementPublicKey)
        bytes(5, agreementPublicKeySignature)
        bytes(6, nonce)
        int32(7, result)
    }
}

internal data class AndroidLinkAuthSuccess(
    val peerAddress: String,
    val sessionKey: ByteArray,
)

internal class AndroidLinkPairingStore(context: Context) {
    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    data class Pairing(
        val peerAuthenticationPublicKey: ByteArray,
        val localAuthenticationPrivateKey: PrivateKey,
        val localAuthenticationPublicKey: ECPublicKey,
    )

    fun load(peerId: ByteArray): Pairing? {
        val suffix = peerKey(peerId)
        val peer = preferences.getString("$suffix.peer", null)?.decodeBase64() ?: return null
        val privateKey = preferences.getString("$suffix.private", null)?.decodeBase64() ?: return null
        val publicKey = preferences.getString("$suffix.public", null)?.decodeBase64() ?: return null
        return runCatching {
            val factory = KeyFactory.getInstance("EC")
            Pairing(
                peerAuthenticationPublicKey = peer,
                localAuthenticationPrivateKey =
                    factory.generatePrivate(PKCS8EncodedKeySpec(privateKey)),
                localAuthenticationPublicKey =
                    factory.generatePublic(java.security.spec.X509EncodedKeySpec(publicKey)) as ECPublicKey,
            )
        }.getOrNull()
    }

    fun save(peerId: ByteArray, peerAuthenticationPublicKey: ByteArray, localKeyPair: KeyPair) {
        val suffix = peerKey(peerId)
        preferences.edit()
            .putString("$suffix.peer", peerAuthenticationPublicKey.encodeBase64())
            .putString("$suffix.private", localKeyPair.private.encoded.encodeBase64())
            .putString("$suffix.public", localKeyPair.public.encoded.encodeBase64())
            .putString(KEY_LAST_PEER, suffix)
            .apply()
    }

    fun markLast(peerId: ByteArray) {
        preferences.edit().putString(KEY_LAST_PEER, peerKey(peerId)).apply()
    }

    fun isLast(peerId: ByteArray): Boolean =
        preferences.getString(KEY_LAST_PEER, null) == peerKey(peerId)

    fun remove(peerId: ByteArray) {
        val suffix = peerKey(peerId)
        preferences.edit()
            .remove("$suffix.peer")
            .remove("$suffix.private")
            .remove("$suffix.public")
            .apply()
    }

    private fun peerKey(peerId: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(peerId)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun ByteArray.encodeBase64(): String =
        Base64.encodeToString(this, Base64.NO_WRAP)

    private fun String.decodeBase64(): ByteArray =
        Base64.decode(this, Base64.DEFAULT)

    companion object {
        private const val PREFERENCES = "android_link_pairings"
        private const val KEY_LAST_PEER = "last_peer"
    }
}

internal class AndroidLinkKeyNegotiator(
    private val pin: ByteArray,
    private val pairings: AndroidLinkPairingStore,
    private val random: SecureRandom = SecureRandom(),
) {
    sealed class Result {
        data class Accepted(
            val response: AndroidLinkAuthResponse,
            val sessionKey: ByteArray,
        ) : Result()

        data class UserConfirmationRequired(val response: AndroidLinkAuthResponse) : Result()
        data class Failed(val response: AndroidLinkAuthResponse, val reason: String) : Result()
    }

    init {
        require(pin.size >= 6) { "ICCOA authentication PIN is too short" }
    }

    fun negotiate(request: AndroidLinkAuthRequest): Result {
        if (
            request.version != PROTOCOL_VERSION ||
            request.peerId.isEmpty() ||
            request.agreementPublicKey.size != ENCODED_PUBLIC_KEY_SIZE ||
            request.nonce.isEmpty()
        ) {
            return failed("Invalid authentication request")
        }
        return runCatching {
            if (request.authenticationPublicKey.isNotEmpty()) {
                negotiateNormal(request)
            } else {
                negotiateQuick(request)
            }
        }.getOrElse {
            failed(it.message ?: "Authentication cryptography failed")
        }
    }

    private fun negotiateNormal(request: AndroidLinkAuthRequest): Result {
        if (
            request.authenticationPublicKey.size != ENCODED_PUBLIC_KEY_SIZE ||
            request.authenticationPublicKeyHmac.isEmpty()
        ) {
            return failed("Incomplete normal authentication request")
        }
        val expectedHmac = hmac(
            data = request.authenticationPublicKey,
            saltPrefix = request.nonce,
        )
        if (!MessageDigest.isEqual(expectedHmac, request.authenticationPublicKeyHmac)) {
            return failed("Phone authentication key HMAC did not verify")
        }
        val peerAuthenticationKey = decodePublicKey(request.authenticationPublicKey)
        if (!verifyAgreementSignature(request, peerAuthenticationKey)) {
            return failed("Phone agreement key signature did not verify")
        }

        val localAgreement = generateEcKeyPair()
        val localNonce = ByteArray(NONCE_SIZE).also(random::nextBytes)
        val sessionKey = deriveSessionKey(
            localAgreement.private,
            decodePublicKey(request.agreementPublicKey),
            request.nonce + localNonce,
        )
        val localAuthentication = generateEcKeyPair()
        pairings.save(
            request.peerId,
            request.authenticationPublicKey,
            localAuthentication,
        )
        val localAuthenticationBytes =
            encodePublicKey(localAuthentication.public as ECPublicKey)
        val localAgreementBytes = encodePublicKey(localAgreement.public as ECPublicKey)
        val response = AndroidLinkAuthResponse(
            authenticationPublicKey = localAuthenticationBytes,
            authenticationPublicKeyHmac = hmac(
                data = localAuthenticationBytes + request.authenticationPublicKey,
                saltPrefix = localNonce + request.nonce,
            ),
            agreementPublicKey = localAgreementBytes,
            agreementPublicKeySignature = sign(
                localAuthentication.private,
                localAgreementBytes + request.agreementPublicKey + localNonce + request.nonce,
            ),
            nonce = localNonce,
            result = RESULT_OK,
        )
        return Result.Accepted(response, sessionKey)
    }

    private fun negotiateQuick(request: AndroidLinkAuthRequest): Result {
        val pairing = pairings.load(request.peerId)
            ?: return Result.UserConfirmationRequired(
                AndroidLinkAuthResponse(result = RESULT_NEED_NORMAL_PROCEDURE),
            )
        if (!pairings.isLast(request.peerId) && !request.userConfirmed) {
            return Result.UserConfirmationRequired(
                AndroidLinkAuthResponse(result = RESULT_NEED_USER_CONFIRMATION),
            )
        }
        val peerAuthenticationKey = decodePublicKey(pairing.peerAuthenticationPublicKey)
        if (!verifyAgreementSignature(request, peerAuthenticationKey)) {
            return failed("Quick authentication signature did not verify")
        }

        val localAgreement = generateEcKeyPair()
        val localNonce = ByteArray(NONCE_SIZE).also(random::nextBytes)
        val sessionKey = deriveSessionKey(
            localAgreement.private,
            decodePublicKey(request.agreementPublicKey),
            request.nonce + localNonce,
        )
        val localAgreementBytes = encodePublicKey(localAgreement.public as ECPublicKey)
        pairings.markLast(request.peerId)
        return Result.Accepted(
            response = AndroidLinkAuthResponse(
                agreementPublicKey = localAgreementBytes,
                agreementPublicKeySignature = sign(
                    pairing.localAuthenticationPrivateKey,
                    localAgreementBytes + request.agreementPublicKey + localNonce + request.nonce,
                ),
                nonce = localNonce,
                result = RESULT_OK,
            ),
            sessionKey = sessionKey,
        )
    }

    private fun verifyAgreementSignature(
        request: AndroidLinkAuthRequest,
        authenticationKey: PublicKey,
    ): Boolean {
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(authenticationKey)
        verifier.update(request.agreementPublicKey + request.nonce)
        return verifier.verify(request.agreementPublicKeySignature)
    }

    private fun hmac(data: ByteArray, saltPrefix: ByteArray): ByteArray {
        val key = MessageDigest.getInstance("SHA-256").digest(saltPrefix + pin)
        return Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }
    }

    private fun deriveSessionKey(
        privateKey: PrivateKey,
        peerAgreementKey: PublicKey,
        noncePair: ByteArray,
    ): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(privateKey)
        agreement.doPhase(peerAgreementKey, true)
        return hkdfSha256(
            inputKeyMaterial = agreement.generateSecret(),
            salt = MessageDigest.getInstance("SHA-256").digest(noncePair),
            info = SESSION_KEY_ALIAS.toByteArray(Charsets.UTF_8),
            outputSize = SESSION_KEY_SIZE,
        )
    }

    private fun sign(privateKey: PrivateKey, data: ByteArray): ByteArray =
        Signature.getInstance("SHA256withECDSA").run {
            initSign(privateKey)
            update(data)
            sign()
        }

    private fun generateEcKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec(CURVE_NAME))
            generateKeyPair()
        }

    private fun decodePublicKey(encoded: ByteArray): ECPublicKey {
        require(encoded.size == ENCODED_PUBLIC_KEY_SIZE) {
            "ICCOA P-256 public key must be $ENCODED_PUBLIC_KEY_SIZE bytes"
        }
        val parameters = AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec(CURVE_NAME))
            getParameterSpec(ECParameterSpec::class.java)
        }
        val coordinateSize = ENCODED_PUBLIC_KEY_SIZE / 2
        val point = ECPoint(
            java.math.BigInteger(1, encoded.copyOfRange(0, coordinateSize)),
            java.math.BigInteger(1, encoded.copyOfRange(coordinateSize, encoded.size)),
        )
        return KeyFactory.getInstance("EC")
            .generatePublic(ECPublicKeySpec(point, parameters)) as ECPublicKey
    }

    private fun encodePublicKey(publicKey: ECPublicKey): ByteArray {
        val coordinateSize = publicKey.params.order.bitLength().let { (it + 7) / 8 }
        return encodeCoordinate(publicKey.w.affineX.toByteArray(), coordinateSize) +
            encodeCoordinate(publicKey.w.affineY.toByteArray(), coordinateSize)
    }

    private fun encodeCoordinate(value: ByteArray, size: Int): ByteArray = when {
        value.size == size -> value
        value.size == size + 1 && value[0] == 0.toByte() -> value.copyOfRange(1, value.size)
        value.size < size -> ByteArray(size - value.size) + value
        else -> throw IOException("P-256 coordinate has invalid length ${value.size}")
    }

    private fun hkdfSha256(
        inputKeyMaterial: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        outputSize: Int,
    ): ByteArray {
        val extract = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(salt, "HmacSHA256"))
            doFinal(inputKeyMaterial)
        }
        val output = ByteArrayOutput(outputSize)
        var previous = ByteArray(0)
        var counter = 1
        while (!output.isFull()) {
            previous = Mac.getInstance("HmacSHA256").run {
                init(SecretKeySpec(extract, "HmacSHA256"))
                doFinal(previous + info + byteArrayOf(counter.toByte()))
            }
            output.append(previous)
            counter += 1
        }
        return output.toByteArray()
    }

    private fun failed(reason: String): Result.Failed =
        Result.Failed(AndroidLinkAuthResponse(result = RESULT_INTERNAL_ERROR), reason)

    private class ByteArrayOutput(private val size: Int) {
        private val bytes = ByteArray(size)
        private var offset = 0

        fun isFull(): Boolean = offset == size

        fun append(source: ByteArray) {
            val count = minOf(source.size, size - offset)
            System.arraycopy(source, 0, bytes, offset, count)
            offset += count
        }

        fun toByteArray(): ByteArray = bytes.copyOf()
    }

    companion object {
        const val RESULT_OK = 0
        const val RESULT_NEED_NORMAL_PROCEDURE = 1
        const val RESULT_NEED_USER_CONFIRMATION = 2
        const val RESULT_INTERNAL_ERROR = 3
        private const val PROTOCOL_VERSION = 1
        private const val NONCE_SIZE = 32
        private const val ENCODED_PUBLIC_KEY_SIZE = 64
        private const val SESSION_KEY_SIZE = 16
        private const val SESSION_KEY_ALIAS = "session_key"
        private const val CURVE_NAME = "secp256r1"
    }
}

internal class AndroidLinkAuthServer(
    private val mux: AoaSocketMultiplexer,
    private val negotiator: AndroidLinkKeyNegotiator,
    private val executor: Executor,
    private val onPhoneIdentified: () -> Unit,
    private val onUserConfirmationRequired: () -> Unit,
    private val onAuthenticated: (AndroidLinkAuthSuccess) -> Unit,
    private val onFailure: (Throwable) -> Unit,
) : Closeable {
    private val running = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val lifecycleLock = Any()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var clientSocket: Socket? = null

    fun start() {
        synchronized(lifecycleLock) {
            if (closed.get() || !running.compareAndSet(false, true)) return
            try {
                executor.execute(::runServer)
            } catch (error: Throwable) {
                running.set(false)
                closed.set(true)
                throw error
            }
        }
    }

    override fun close() {
        val sockets = synchronized(lifecycleLock) {
            if (!closed.compareAndSet(false, true)) return
            running.set(false)
            (clientSocket to serverSocket).also {
                clientSocket = null
                serverSocket = null
            }
        }
        runCatching { sockets.first?.close() }
        runCatching { sockets.second?.close() }
    }

    private fun runServer() {
        var server: ServerSocket? = null
        try {
            if (!running.get()) return
            val listeningSocket = ServerSocket()
            server = listeningSocket
            val published = synchronized(lifecycleLock) {
                if (!running.get() || closed.get()) {
                    false
                } else {
                    serverSocket = listeningSocket
                    true
                }
            }
            if (!published) return
            listeningSocket.reuseAddress = true
            listeningSocket.bind(
                InetSocketAddress(
                    InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
                    AoaSocketMultiplexer.AUTH_PORT,
                ),
            )
            if (!running.get()) return
            mux.requestPeerServer(AoaSocketMultiplexer.AUTH_PORT, usesUCarMessages = true)
            while (running.get()) {
                val socket = listeningSocket.accept()
                val acceptedSocket = synchronized(lifecycleLock) {
                    if (!running.get() || closed.get()) {
                        false
                    } else {
                        clientSocket = socket
                        true
                    }
                }
                if (!acceptedSocket) {
                    socket.close()
                    return
                }
                socket.tcpNoDelay = true
                val accepted = socket.use(::authenticate)
                synchronized(lifecycleLock) {
                    if (clientSocket === socket) clientSocket = null
                }
                if (accepted) return
            }
        } catch (error: Throwable) {
            if (running.get()) onFailure(error)
        } finally {
            val client = synchronized(lifecycleLock) {
                clientSocket.also { clientSocket = null }
            }
            runCatching { client?.close() }
            runCatching { server?.close() }
            synchronized(lifecycleLock) {
                if (serverSocket === server) serverSocket = null
            }
            running.set(false)
            closed.set(true)
        }
    }

    private fun authenticate(socket: Socket): Boolean {
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        val requestMessage = UCarProtocolCodec.read(
            input,
            maximumMessageSize = MAXIMUM_AUTH_MESSAGE_SIZE,
        )
        if (
            requestMessage.category != UCarCategory.AUTH ||
            requestMessage.method != AUTH_REQUEST_METHOD ||
            requestMessage.messageType != UCarMessageType.REQUEST ||
            requestMessage.dataFormat != UCarDataFormat.PROTOBUF
        ) {
            throw IOException("Unexpected message on ICCOA authentication channel")
        }
        val request = AndroidLinkAuthRequest.decode(requestMessage.body)
        onPhoneIdentified()
        return when (val result = negotiator.negotiate(request)) {
            is AndroidLinkKeyNegotiator.Result.Accepted -> try {
                sendResponse(output, requestMessage.sequenceId, result.response)
                val confirm = UCarProtocolCodec.read(
                    input,
                    maximumMessageSize = MAXIMUM_AUTH_MESSAGE_SIZE,
                )
                if (
                    confirm.category != UCarCategory.AUTH ||
                    confirm.method != AUTH_CONFIRM_METHOD ||
                    confirm.dataFormat != UCarDataFormat.PROTOBUF
                ) {
                    throw IOException("Expected ICCOA authentication confirmation")
                }
                val encryptedConfirmation = ProtoWire.parse(confirm.body).bytes(1)
                val clearText = UCarAesGcm.decrypt(result.sessionKey, encryptedConfirmation)
                    .toString(Charsets.UTF_8)
                val peerAddress = clearText.substringBefore(':').trim()
                if (peerAddress.isEmpty()) {
                    throw IOException("ICCOA authentication confirmation has no peer address")
                }
                onAuthenticated(AndroidLinkAuthSuccess(peerAddress, result.sessionKey))
                true
            } finally {
                result.sessionKey.fill(0)
            }
            is AndroidLinkKeyNegotiator.Result.UserConfirmationRequired -> {
                sendResponse(output, requestMessage.sequenceId, result.response)
                onUserConfirmationRequired()
                false
            }
            is AndroidLinkKeyNegotiator.Result.Failed -> {
                sendResponse(output, requestMessage.sequenceId, result.response)
                throw IOException(result.reason)
            }
        }
    }

    private fun sendResponse(
        output: java.io.OutputStream,
        sequenceId: Int,
        response: AndroidLinkAuthResponse,
    ) {
        UCarProtocolCodec.write(
            output,
            UCarMessage(
                sequenceId = sequenceId,
                sourceIsPhone = false,
                dataFormat = UCarDataFormat.PROTOBUF,
                messageType = UCarMessageType.RESPONSE,
                category = UCarCategory.AUTH,
                method = AUTH_RESPONSE_METHOD,
                body = response.encode(),
            ),
        )
    }

    companion object {
        private const val AUTH_REQUEST_METHOD = 1
        private const val AUTH_RESPONSE_METHOD = 2
        private const val AUTH_CONFIRM_METHOD = 3
        private const val MAXIMUM_AUTH_MESSAGE_SIZE = 64 * 1024
    }
}
