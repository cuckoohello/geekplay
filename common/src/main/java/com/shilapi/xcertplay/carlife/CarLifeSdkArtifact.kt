package com.shilapi.xcertplay.carlife

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

internal class CarLifeSdkException(
    val failureKind: CarLifeFailureKind,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

internal object CarLifeSdkArtifact {
    const val ASSET_PATH = "carlife/carlife-sdk-2.1.8.dex"
    const val FILE_NAME = "carlife-sdk-2.1.8.dex"
    const val SHA256 = "2460b2e89736953ed8d61982fb1adfb6090b26b1a025d646081b58a6d2a63abb"

    fun prepare(context: Context): File {
        val directory = File(context.codeCacheDir, "carlife")
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw CarLifeSdkException(
                CarLifeFailureKind.SDK_LOAD,
                "Could not create the private CarLife code-cache directory",
            )
        }
        val target = File(directory, FILE_NAME)
        if (target.isFile && sha256(target) == SHA256) {
            makeReadOnly(target)
            return target
        }
        deleteWritable(target)

        val input = try {
            context.assets.open(ASSET_PATH)
        } catch (error: IOException) {
            throw CarLifeSdkException(
                CarLifeFailureKind.SDK_MISSING,
                "CarLife SDK asset is missing",
                error,
            )
        }
        return input.use {
            copyVerified(
                input = it,
                target = target,
                expectedSha256 = SHA256,
            )
        }
    }

    internal fun copyVerified(
        input: InputStream,
        target: File,
        expectedSha256: String,
    ): File {
        val temporary = File(target.parentFile, "${target.name}.tmp")
        deleteWritable(temporary)
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            FileOutputStream(temporary).use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                }
                output.fd.sync()
            }
            val actualSha256 = digest.digest().toHex()
            if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                throw CarLifeSdkException(
                    CarLifeFailureKind.SDK_INTEGRITY,
                    "CarLife SDK integrity mismatch: $actualSha256",
                )
            }
            deleteWritable(target)
            if (!temporary.renameTo(target)) {
                throw CarLifeSdkException(
                    CarLifeFailureKind.SDK_LOAD,
                    "Could not install the verified CarLife SDK asset",
                )
            }
            makeReadOnly(target)
            return target
        } catch (error: CarLifeSdkException) {
            deleteWritable(temporary)
            throw error
        } catch (error: IOException) {
            deleteWritable(temporary)
            throw CarLifeSdkException(
                CarLifeFailureKind.SDK_LOAD,
                "Could not prepare the CarLife SDK asset",
                error,
            )
        }
    }

    internal fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        return digest.digest().toHex()
    }

    private fun makeReadOnly(file: File) {
        if (!file.setReadable(true, true) || !file.setWritable(false, false)) {
            throw CarLifeSdkException(
                CarLifeFailureKind.SDK_LOAD,
                "Could not make the CarLife SDK asset read-only",
            )
        }
    }

    private fun deleteWritable(file: File) {
        if (!file.exists()) return
        file.setWritable(true, true)
        if (!file.delete()) {
            throw CarLifeSdkException(
                CarLifeFailureKind.SDK_LOAD,
                "Could not replace ${file.name}",
            )
        }
    }

    private fun ByteArray.toHex(): String =
        joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
}
