package com.shilapi.xcertplay.update

import android.app.Activity
import android.content.Intent
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AppUpdateManagerTest {
    private lateinit var activity: Activity

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    }

    @After
    fun tearDown() {
        activity.finish()
    }

    @Test
    fun checksManifestWithoutTouchingPackageInstaller() {
        val transport = FakeTransport(manifestJson())
        val inspector = FakeInspector()
        val manager = AppUpdateManager(
            context = activity,
            manifestUrl = URL("https://updates.example.test/latest.json"),
            transport = transport,
            packageInspector = inspector,
        )

        val result = manager.check("en")

        assertEquals(
            AppUpdateCheckResult.Success(
                AppUpdateDecision.Available(release()),
            ),
            result,
        )
        assertEquals(1, transport.manifestReads)
        assertEquals(0, inspector.archiveReads)
    }

    @Test
    fun reportsNetworkFailureWithoutCrashing() {
        val manager = AppUpdateManager(
            context = activity,
            manifestUrl = URL("https://updates.example.test/latest.json"),
            transport = FakeTransport(manifestJson(), readFailure = IOException("offline")),
            packageInspector = FakeInspector(),
        )

        val result = manager.check("en")

        assertTrue(result is AppUpdateCheckResult.Failure)
        result as AppUpdateCheckResult.Failure
        assertEquals(AppUpdateFailureKind.NETWORK, result.kind)
        assertEquals("offline", result.detail)
    }

    @Test
    fun downloadsAndValidatesApkBeforeMakingItInstallable() {
        val bytes = "signed-update".toByteArray()
        val release = release(bytes)
        val inspector = FakeInspector(
            downloadedIdentity = AppPackageIdentity(
                "com.shihab.geekplay",
                102,
                setOf("release-signer"),
            ),
        )
        val manager = AppUpdateManager(
            context = activity,
            manifestUrl = URL("https://updates.example.test/latest.json"),
            transport = FakeTransport(manifestJson(), downloadBytes = bytes),
            packageInspector = inspector,
        )
        val progress = mutableListOf<Long>()

        val result = manager.download(release) { downloaded, _ ->
            progress += downloaded
        }

        assertTrue(result is AppUpdateDownloadResult.Success)
        result as AppUpdateDownloadResult.Success
        assertEquals(bytes.toList(), result.apk.readBytes().toList())
        assertEquals(listOf(0L, bytes.size.toLong()), progress)
        assertEquals(1, inspector.archiveReads)
    }

    @Test
    fun rejectsWrongSignerAndDeletesPartialApk() {
        val bytes = "signed-update".toByteArray()
        val inspector = FakeInspector(
            downloadedIdentity = AppPackageIdentity(
                "com.shihab.geekplay",
                102,
                setOf("wrong-signer"),
            ),
        )
        val manager = AppUpdateManager(
            context = activity,
            manifestUrl = URL("https://updates.example.test/latest.json"),
            transport = FakeTransport(manifestJson(), downloadBytes = bytes),
            packageInspector = inspector,
        )

        val result = manager.download(release(bytes)) { _, _ -> }

        assertTrue(result is AppUpdateDownloadResult.Failure)
        result as AppUpdateDownloadResult.Failure
        assertEquals(AppUpdateFailureKind.INVALID_APK, result.kind)
        assertFalse(File(activity.cacheDir, "updates").listFiles().orEmpty().any())
    }

    @Test
    fun authorizedInstallerCreatesUserConfirmedPackageInstallerIntent() {
        shadowOf(activity.packageManager).setCanRequestPackageInstalls(true)
        val manager = AppUpdateManager(
            context = activity,
            manifestUrl = null,
            transport = FakeTransport(manifestJson()),
            packageInspector = FakeInspector(),
        )
        val apk = File(activity.cacheDir, "updates/app.apk").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1))
        }

        val action = manager.installAction(apk)

        assertTrue(action is AppUpdateInstallAction.LaunchInstaller)
        val intent = (action as AppUpdateInstallAction.LaunchInstaller).intent
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("content", intent.data?.scheme)
        assertEquals(
            "application/vnd.android.package-archive",
            intent.type,
        )
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    fun unknownSourcesPermissionIsRequiredOnlyFromApi26() {
        assertFalse(
            requiresUnknownSourcesPermission(
                sdkInt = 22,
                canRequestPackageInstalls = false,
            ),
        )
        assertTrue(
            requiresUnknownSourcesPermission(
                sdkInt = 26,
                canRequestPackageInstalls = false,
            ),
        )
        assertFalse(
            requiresUnknownSourcesPermission(
                sdkInt = 28,
                canRequestPackageInstalls = true,
            ),
        )
    }

    private class FakeTransport(
        private val manifest: String,
        private val downloadBytes: ByteArray = ByteArray(0),
        private val readFailure: IOException? = null,
    ) : AppUpdateTransport {
        var manifestReads = 0

        override fun readText(url: URL, maxBytes: Int): String {
            manifestReads += 1
            readFailure?.let { throw it }
            return manifest
        }

        override fun download(
            url: URL,
            destination: File,
            expectedBytes: Long,
            onProgress: (downloadedBytes: Long, expectedBytes: Long) -> Unit,
        ) {
            onProgress(0, expectedBytes)
            destination.writeBytes(downloadBytes)
            onProgress(downloadBytes.size.toLong(), expectedBytes)
        }
    }

    private class FakeInspector(
        private val installedIdentity: AppPackageIdentity = AppPackageIdentity(
            "com.shihab.geekplay",
            101,
            setOf("release-signer"),
        ),
        private val downloadedIdentity: AppPackageIdentity = AppPackageIdentity(
            "com.shihab.geekplay",
            102,
            setOf("release-signer"),
        ),
    ) : AppPackageInspector {
        var archiveReads = 0

        override fun installed(): AppPackageIdentity = installedIdentity

        override fun archive(apk: File): AppPackageIdentity {
            archiveReads += 1
            return downloadedIdentity
        }
    }

    private fun release(
        bytes: ByteArray = ByteArray(12),
    ): AppUpdateRelease =
        AppUpdateRelease(
            packageName = "com.shihab.geekplay",
            versionCode = 102,
            versionName = "0.2.92",
            minSdk = 21,
            apkFile = "geekplay-0.2.92-r2-updates.apk",
            apkUrl = URL("https://updates.example.test/geekplay-0.2.92-r2-updates.apk"),
            sha256 = sha256(bytes),
            sizeBytes = bytes.size.toLong(),
            publishedAt = "2026-10-09T02:00:00Z",
            releaseNotes = "Security update.",
        )

    private fun manifestJson(): String =
        """
        {
          "schemaVersion": 1,
          "packageName": "com.shihab.geekplay",
          "versionCode": 102,
          "versionName": "0.2.92",
          "minSdk": 21,
          "apkFile": "geekplay-0.2.92-r2-updates.apk",
          "sha256": "${sha256(ByteArray(12))}",
          "sizeBytes": 12,
          "publishedAt": "2026-10-09T02:00:00Z",
          "releaseNotes": {
            "en": "Security update.",
            "zh-CN": "安全更新。"
          }
        }
        """.trimIndent()

    private fun sha256(value: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
