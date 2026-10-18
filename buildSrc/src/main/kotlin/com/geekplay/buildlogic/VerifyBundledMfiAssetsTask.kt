package com.geekplay.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.ByteArrayInputStream
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Locale

@DisableCachingByDefault(because = "The task validates local deployment credentials")
abstract class VerifyBundledMfiAssetsTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val certificateFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val privateKeyFile: RegularFileProperty

    @TaskAction
    fun verifyAssets() {
        val certificate = certificateFile.get().asFile
        val privateKey = privateKeyFile.get().asFile
        requireReadable(certificate, "MFi certificate", MAXIMUM_CERTIFICATE_BYTES)
        requireReadable(privateKey, "MFi private key", MAXIMUM_PRIVATE_KEY_BYTES)

        val certificateBytes = certificate.readBytes()
        val privateKeyBytes = privateKey.readBytes()
        val certificates = try {
            CertificateFactory.getInstance("X.509")
                .generateCertificates(ByteArrayInputStream(certificateBytes))
                .toList()
        } catch (error: Exception) {
            throw IllegalStateException("MFi certificate is not a valid DER PKCS#7 document", error)
        }
        if (certificates.isEmpty()) {
            throw IllegalStateException("MFi PKCS#7 document contains no certificates")
        }

        val matches = certificates.mapNotNull { candidate ->
            candidate.matchingPrivateKey(privateKeyBytes)
        }
        if (matches.size != 1) {
            throw IllegalStateException(
                "MFi private key must match exactly one certificate in the PKCS#7 document",
            )
        }
    }

    private fun requireReadable(file: java.io.File, label: String, maximumBytes: Long) {
        if (!file.isFile || !file.canRead()) {
            throw IllegalStateException("$label is missing or unreadable")
        }
        if (file.length() !in 1..maximumBytes) {
            throw IllegalStateException("$label length must be in 1..$maximumBytes bytes")
        }
    }

    private fun Certificate.matchingPrivateKey(privateKeyBytes: ByteArray): PrivateKey? {
        val keyAlgorithm = publicKey.algorithm.uppercase(Locale.US)
        val normalizedAlgorithm = when (keyAlgorithm) {
            "EC", "ECDSA" -> "EC"
            "RSA" -> "RSA"
            else -> return null
        }
        val privateKey = try {
            KeyFactory.getInstance(normalizedAlgorithm)
                .generatePrivate(PKCS8EncodedKeySpec(privateKeyBytes))
        } catch (_: Exception) {
            return null
        }
        val signatureAlgorithm = when (normalizedAlgorithm) {
            "EC" -> "SHA256withECDSA"
            else -> "SHA256withRSA"
        }
        val signature = try {
            Signature.getInstance(signatureAlgorithm).run {
                initSign(privateKey)
                update(KEY_MATCH_PROBE)
                sign()
            }
        } catch (_: Exception) {
            return null
        }
        val matches = try {
            Signature.getInstance(signatureAlgorithm).run {
                initVerify(publicKey)
                update(KEY_MATCH_PROBE)
                verify(signature)
            }
        } catch (_: Exception) {
            false
        }
        return privateKey.takeIf { matches }
    }

    private companion object {
        const val MAXIMUM_CERTIFICATE_BYTES = 65_525L
        const val MAXIMUM_PRIVATE_KEY_BYTES = 16L * 1024L
        val KEY_MATCH_PROBE = ByteArray(32) { (it + 1).toByte() }
    }
}
