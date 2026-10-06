package com.shilapi.xcertplay.carlife

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeSdkArtifactTest {
    @Test
    fun verifiedAssetIsInstalledWithExpectedDigest() {
        val directory = Files.createTempDirectory("carlife-sdk-test").toFile()
        try {
            val bytes = "verified CarLife SDK".toByteArray()
            val target = File(directory, "sdk.dex")

            CarLifeSdkArtifact.copyVerified(
                input = ByteArrayInputStream(bytes),
                target = target,
                expectedSha256 = sha256(bytes),
            )

            assertTrue(target.isFile)
            assertArrayEquals(bytes, target.readBytes())
            assertEquals(sha256(bytes), CarLifeSdkArtifact.sha256(target))
        } finally {
            directory.setWritable(true, false)
            directory.deleteRecursively()
        }
    }

    @Test
    fun integrityMismatchFailsBeforeInstallingTarget() {
        val directory = Files.createTempDirectory("carlife-sdk-test").toFile()
        try {
            val target = File(directory, "sdk.dex")
            val failure = runCatching {
                CarLifeSdkArtifact.copyVerified(
                    input = ByteArrayInputStream("unexpected".toByteArray()),
                    target = target,
                    expectedSha256 = sha256("expected".toByteArray()),
                )
            }.exceptionOrNull() as CarLifeSdkException

            assertEquals(CarLifeFailureKind.SDK_INTEGRITY, failure.failureKind)
            assertFalse(target.exists())
            assertFalse(File(directory, "sdk.dex.tmp").exists())
        } finally {
            directory.setWritable(true, false)
            directory.deleteRecursively()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }
}
