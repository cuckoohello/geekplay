package com.geekplay.protocol.carlife

import android.util.Base64
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** Independent phone-side wire peer for the HU authentication and content exchange. */
internal class CarLifeTestPhone(
    val key: ByteArray = ByteArray(16) { it.toByte() },
    val contentEncryption: Int? = 1,
    val usesPhoneProof: Boolean = true,
    val reportsFeatures: Boolean = true,
    val sealsKeyConfirmation: Boolean = false,
    val sendsDeviceInfo: Boolean = true,
) {
    val info = CarLifeDeviceInfo(brand = "OPPO", model = "PHB110", sdk = "36")
    var encrypted = false
        private set
    var videoRequested = false
        private set
    private var keyRequested = false
    private var legacyResultSent = false

    fun proof(challenge: String): String = MessageDigest.getInstance("MD5")
        .digest(("CARLIFEOPPOPHB11036$challenge").toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun wrapKey(publicKey: String, bytes: ByteArray = key): String {
        val receiverPublicKey = KeyFactory.getInstance("RSA").generatePublic(
            X509EncodedKeySpec(Base64.decode(publicKey, Base64.DEFAULT)),
        )
        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        rsa.init(Cipher.ENCRYPT_MODE, receiverPublicKey)
        return Base64.encodeToString(rsa.doFinal(bytes), Base64.NO_WRAP)
    }

    fun encrypt(frame: CarLifeFrame): CarLifeFrame = frame.copy(payload = aes(Cipher.ENCRYPT_MODE, frame.payload))

    fun decrypt(frame: CarLifeFrame): CarLifeFrame = if (frame.payload.isEmpty()) frame else
        frame.copy(payload = aes(Cipher.DECRYPT_MODE, frame.payload))

    fun decodeHu(frame: CarLifeFrame): CarLifeFrame =
        if (encrypted) decrypt(frame) else frame

    fun toWire(frame: CarLifeFrame): CarLifeFrame =
        if (encrypted && frame.payload.isNotEmpty()) encrypt(frame) else frame

    private fun featureReport(): CarLifeFrame = command(CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST,
        CarLifeProtoCodec.encode(CarLifeFeatureConfigList(contentEncryption?.let {
            listOf(CarLifeFeatureConfig("CONTENT_ENCRYPTION", it))
        }.orEmpty())))

    fun respond(wire: CarLifeFrame): List<CarLifeFrame> {
        val frame = decodeHu(wire)
        val plain = when (frame.serviceType) {
            CarLifeService.HU_PROTOCOL_VERSION -> listOf(
                command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)),
            ) + if (sendsDeviceInfo) listOf(command(CarLifeService.MOBILE_DEVICE_INFO, CarLifeProtoCodec.encode(info)))
                else emptyList()
            CarLifeService.HU_STATISTICS -> if (!usesPhoneProof && !sendsDeviceInfo && !legacyResultSent) {
                legacyResultSent = true
                listOf(command(CarLifeService.MOBILE_PHONE_ELIGIBILITY, byteArrayOf(8, 1)))
            } else emptyList()
            CarLifeService.HU_DEVICE_INFO -> if (usesPhoneProof || legacyResultSent) emptyList() else {
                legacyResultSent = true
                (if (reportsFeatures && contentEncryption != null) listOf(featureReport()) else emptyList()) +
                    command(CarLifeService.MOBILE_PHONE_ELIGIBILITY, byteArrayOf(8, 1))
            }
            CarLifeService.HU_PHONE_CHALLENGE -> if (!usesPhoneProof) emptyList() else listOf(command(
                CarLifeService.MOBILE_AUTHENTICATION_RESPONSE,
                CarLifeProtoCodec.encodeAuthenticationText(proof(
                    CarLifeProtoCodec.decodeAuthenticationText(frame.payload).removePrefix("2.0;"))),
            ))
            CarLifeService.HU_VERIFIED_PHONE_RESULT -> {
                if (frame.payload.contentEquals(byteArrayOf(8, 1))) {
                    listOf(command(CarLifeService.MOBILE_PHONE_ELIGIBILITY, byteArrayOf(8, 1)))
                } else emptyList()
            }
            CarLifeService.HU_AUTHENTICATION_RESULT_ACK ->
                if (usesPhoneProof && reportsFeatures) listOf(featureReport()) else emptyList()
            CarLifeService.HU_FEATURE_CONFIG_RESPONSE -> {
                val offered = CarLifeProtoCodec.decodeFeatureConfigList(frame.payload).features.single {
                    it.key == "CONTENT_ENCRYPTION"
                }.value
                // Real senders can obey the HU's final request even after reporting zero.
                if (keyRequested || offered == 0) emptyList() else {
                keyRequested = true
                listOf(command(CarLifeService.MOBILE_START_CONTENT_ENCRYPTION))
                }
            }
            CarLifeService.HU_CONTENT_PUBLIC_KEY -> listOf(command(CarLifeService.MOBILE_CONTENT_KEY,
                CarLifeProtoCodec.encodeAuthenticationText(wrapKey(
                    CarLifeProtoCodec.decodeAuthenticationText(frame.payload)))))
            CarLifeService.HU_CONTENT_KEY_ACK -> {
                check(frame.payload.isEmpty())
                val ready = command(CarLifeService.MOBILE_CONTENT_ENCRYPTION_READY)
                listOf(if (sealsKeyConfirmation) encrypt(ready) else ready)
            }
            CarLifeService.HU_CONTENT_ENCRYPTION_READY -> {
                check(frame.payload.isEmpty())
                encrypted = true
                emptyList()
            }
            CarLifeService.VIDEO_ENCODER_INIT -> {
                videoRequested = true
                emptyList()
            }
            else -> emptyList()
        }
        return plain.map(::toWire)
    }

    private fun aes(mode: Int, bytes: ByteArray): ByteArray = Cipher.getInstance("AES/ECB/PKCS5Padding").run {
        init(mode, SecretKeySpec(key, "AES"))
        doFinal(bytes)
    }

    companion object {
        fun command(type: Int, payload: ByteArray = ByteArray(0)) = CarLifeFrame(CarLifeChannel.COMMAND, type, payload)
    }
}
