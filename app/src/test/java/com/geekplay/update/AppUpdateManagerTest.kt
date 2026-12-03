package com.geekplay.update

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
        shadowOf(activity.packageManager).setCanRequestPackageInstalls(false)
        // FileProvider caches paths, but Robolectric gives each test a different cache directory.
        org.robolectric.util.ReflectionHelpers.getStaticField<MutableMap<String, Any>>(androidx.core.content.FileProvider::class.java, "sCache").clear()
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
            sources = listOf(
                AppUpdateSource.DirectManifest(
                    URL("https://updates.example.test/latest.json"),
                ),
            ),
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
            sources = listOf(
                AppUpdateSource.DirectManifest(
                    URL("https://updates.example.test/latest.json"),
                ),
            ),
            transport = FakeTransport(manifestJson(), readFailure = IOException("offline")),
            packageInspector = FakeInspector(),
        )

        val result = manager.check("en")

        assertTrue(result is AppUpdateCheckResult.Failure)
        result as AppUpdateCheckResult.Failure
        assertEquals(AppUpdateFailureKind.NETWORK, result.kind)
        assertEquals("updates.example.test: offline", result.detail)
    }

    @Test
    fun prefersGiteeAndAddsR2AsApkFallback() {
        val giteeApi =
            URL("https://gitee.com/api/v5/repos/cuckoohello/geekplay-releases/releases/latest")
        val giteeManifest = URL(
            "https://gitee.com/cuckoohello/geekplay-releases/" +
                "releases/download/v0.2.92/geekplay-0.2.92.json",
        )
        val r2Manifest = URL("https://updates.example.test/geekplay/latest.json")
        val transport = FakeTransport(
            manifest = manifestJson(),
            textResponses = mapOf(
                giteeApi.toExternalForm() to giteeReleaseJson(giteeManifest),
                giteeManifest.toExternalForm() to manifestJson(),
            ),
        )
        val manager = AppUpdateManager(
            context = activity,
            sources = listOf(
                AppUpdateSource.GiteeLatestRelease(giteeApi),
                AppUpdateSource.DirectManifest(r2Manifest),
            ),
            transport = transport,
            packageInspector = FakeInspector(),
        )

        val result = manager.check("en")

        assertTrue(result is AppUpdateCheckResult.Success)
        val release = ((result as AppUpdateCheckResult.Success).decision as
            AppUpdateDecision.Available).release
        assertEquals(
            "https://gitee.com/cuckoohello/geekplay-releases/" +
                "releases/download/v0.2.92/geekplay-0.2.92.apk",
            release.apkUrl.toExternalForm(),
        )
        assertEquals(
            listOf("https://updates.example.test/geekplay/geekplay-0.2.92.apk"),
            release.fallbackApkUrls.map(URL::toExternalForm),
        )
        assertEquals(
            listOf(giteeApi.toExternalForm(), giteeManifest.toExternalForm()),
            transport.textUrls,
        )
    }

    @Test
    fun fallsBackToR2WhenGiteeReleaseApiFails() {
        val giteeApi =
            URL("https://gitee.com/api/v5/repos/cuckoohello/geekplay-releases/releases/latest")
        val r2Manifest = URL("https://updates.example.test/geekplay/latest.json")
        val transport = FakeTransport(
            manifest = manifestJson(),
            readFailures = mapOf(giteeApi.toExternalForm() to IOException("gitee offline")),
            textResponses = mapOf(r2Manifest.toExternalForm() to manifestJson()),
        )
        val manager = AppUpdateManager(
            context = activity,
            sources = listOf(
                AppUpdateSource.GiteeLatestRelease(giteeApi),
                AppUpdateSource.DirectManifest(r2Manifest),
            ),
            transport = transport,
            packageInspector = FakeInspector(),
        )

        val result = manager.check("en")

        assertTrue(result is AppUpdateCheckResult.Success)
        val release = ((result as AppUpdateCheckResult.Success).decision as
            AppUpdateDecision.Available).release
        assertEquals(
            "https://updates.example.test/geekplay/geekplay-0.2.92.apk",
            release.apkUrl.toExternalForm(),
        )
        assertEquals(
            listOf(giteeApi.toExternalForm(), r2Manifest.toExternalForm()),
            transport.textUrls,
        )
    }

    @Test
    fun fallsBackToR2WhenGiteeManifestIsInvalid() {
        val giteeApi =
            URL("https://gitee.com/api/v5/repos/cuckoohello/geekplay-releases/releases/latest")
        val giteeManifest = URL(
            "https://gitee.com/cuckoohello/geekplay-releases/" +
                "releases/download/v0.2.92/geekplay-0.2.92.json",
        )
        val r2Manifest = URL("https://updates.example.test/geekplay/latest.json")
        val transport = FakeTransport(
            manifest = manifestJson(),
            textResponses = mapOf(
                giteeApi.toExternalForm() to giteeReleaseJson(giteeManifest),
                giteeManifest.toExternalForm() to "{not-json",
                r2Manifest.toExternalForm() to manifestJson(),
            ),
        )
        val manager = AppUpdateManager(
            context = activity,
            sources = listOf(
                AppUpdateSource.GiteeLatestRelease(giteeApi),
                AppUpdateSource.DirectManifest(r2Manifest),
            ),
            transport = transport,
            packageInspector = FakeInspector(),
        )

        val result = manager.check("zh-CN")

        assertTrue(result is AppUpdateCheckResult.Success)
        assertEquals(
            listOf(
                giteeApi.toExternalForm(),
                giteeManifest.toExternalForm(),
                r2Manifest.toExternalForm(),
            ),
            transport.textUrls,
        )
    }

    @Test
    fun fallsBackToR2WhenGiteeTagDisagreesWithManifestVersion() {
        val giteeApi =
            URL("https://gitee.com/api/v5/repos/cuckoohello/geekplay-releases/releases/latest")
        val giteeManifest = URL(
            "https://gitee.com/cuckoohello/geekplay-releases/" +
                "releases/download/v0.2.91/geekplay-0.2.91.json",
        )
        val r2Manifest = URL("https://updates.example.test/geekplay/latest.json")
        val transport = FakeTransport(
            manifest = manifestJson(),
            textResponses = mapOf(
                giteeApi.toExternalForm() to giteeReleaseJson(
                    manifestUrl = giteeManifest,
                    tag = "v0.2.91",
                ),
                giteeManifest.toExternalForm() to manifestJson(),
                r2Manifest.toExternalForm() to manifestJson(),
            ),
        )
        val manager = AppUpdateManager(
            context = activity,
            sources = listOf(
                AppUpdateSource.GiteeLatestRelease(giteeApi),
                AppUpdateSource.DirectManifest(r2Manifest),
            ),
            transport = transport,
            packageInspector = FakeInspector(),
        )

        val result = manager.check("en")

        assertTrue(result is AppUpdateCheckResult.Success)
        assertEquals(
            listOf(
                giteeApi.toExternalForm(),
                giteeManifest.toExternalForm(),
                r2Manifest.toExternalForm(),
            ),
            transport.textUrls,
        )
    }

    @Test
    fun downloadsAndValidatesApkBeforeMakingItInstallable() {
        val bytes = "signed-update".toByteArray()
        val release = release(bytes)
        val inspector = FakeInspector(
            downloadedIdentity = AppPackageIdentity(
                "com.geekplay",
                102,
                setOf("release-signer"),
            ),
        )
        val manager = AppUpdateManager(
            context = activity,
            sources = listOf(
                AppUpdateSource.DirectManifest(
                    URL("https://updates.example.test/latest.json"),
                ),
            ),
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
    fun fallsBackToR2WhenGiteeApkFailsValidation() {
        val bytes = "signed-update".toByteArray()
        val giteeApk = URL(
            "https://gitee.com/cuckoohello/geekplay-releases/" +
                "releases/download/v0.2.92/geekplay-0.2.92.apk",
        )
        val r2Apk = URL("https://updates.example.test/geekplay/geekplay-0.2.92.apk")
        val release = release(bytes).copy(
            apkUrl = giteeApk,
            fallbackApkUrls = listOf(r2Apk),
        )
        val transport = FakeTransport(
            manifest = manifestJson(),
            downloadResponses = mapOf(
                giteeApk.toExternalForm() to "invalid".toByteArray(),
                r2Apk.toExternalForm() to bytes,
            ),
        )
        val manager = AppUpdateManager(
            context = activity,
            sources = emptyList(),
            transport = transport,
            packageInspector = FakeInspector(
                downloadedIdentity = AppPackageIdentity(
                    "com.geekplay",
                    102,
                    setOf("release-signer"),
                ),
            ),
        )

        val result = manager.download(release) { _, _ -> }

        assertTrue(result is AppUpdateDownloadResult.Success)
        assertEquals(
            listOf(giteeApk.toExternalForm(), r2Apk.toExternalForm()),
            transport.downloadUrls,
        )
        assertEquals(
            bytes.toList(),
            (result as AppUpdateDownloadResult.Success).apk.readBytes().toList(),
        )
    }

    @Test
    fun rejectsWrongSignerAndDeletesPartialApk() {
        val bytes = "signed-update".toByteArray()
        val inspector = FakeInspector(
            downloadedIdentity = AppPackageIdentity(
                "com.geekplay",
                102,
                setOf("wrong-signer"),
            ),
        )
        val manager = AppUpdateManager(
            context = activity,
            sources = listOf(
                AppUpdateSource.DirectManifest(
                    URL("https://updates.example.test/latest.json"),
                ),
            ),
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
    fun reportsNetworkFailureAfterBothApkSourcesFail() {
        val giteeApk = URL(
            "https://gitee.com/cuckoohello/geekplay-releases/" +
                "releases/download/v0.2.92/geekplay-0.2.92.apk",
        )
        val r2Apk = URL("https://updates.example.test/geekplay/geekplay-0.2.92.apk")
        val release = release().copy(
            apkUrl = giteeApk,
            fallbackApkUrls = listOf(r2Apk),
        )
        val transport = FakeTransport(
            manifest = manifestJson(),
            downloadFailures = mapOf(
                giteeApk.toExternalForm() to IOException("gitee offline"),
                r2Apk.toExternalForm() to IOException("r2 offline"),
            ),
        )
        val manager = AppUpdateManager(
            context = activity,
            sources = emptyList(),
            transport = transport,
            packageInspector = FakeInspector(),
        )

        val result = manager.download(release) { _, _ -> }

        assertTrue(result is AppUpdateDownloadResult.Failure)
        result as AppUpdateDownloadResult.Failure
        assertEquals(AppUpdateFailureKind.NETWORK, result.kind)
        assertEquals("updates.example.test: r2 offline", result.detail)
        assertFalse(File(activity.cacheDir, "updates").listFiles().orEmpty().any())
    }

    @Test
    fun authorizedInstallerCreatesUserConfirmedPackageInstallerIntent() {
        shadowOf(activity.packageManager).setCanRequestPackageInstalls(true)
        val manager = AppUpdateManager(
            context = activity,
            sources = emptyList(),
            transport = FakeTransport(manifestJson()),
            packageInspector = FakeInspector(),
        )
        val apk = File(activity.cacheDir, "updates/app.apk").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1))
        }

        val action = manager.installAction(apk)

        assertTrue(action.toString(), action is AppUpdateInstallAction.LaunchInstaller)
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

    @Test
    fun allowsOnlyControlledHttpsRedirects() {
        assertTrue(
            isAllowedUpdateRedirect(
                URL(
                    "https://gitee.com/cuckoohello/geekplay-releases/" +
                        "releases/download/v0.2.95/geekplay-0.2.95.json",
                ),
                URL(
                    "https://gitee.com/cuckoohello/geekplay-releases/" +
                        "attach_files/95/download/geekplay-0.2.95.json",
                ),
            ),
        )
        assertTrue(
            isAllowedUpdateRedirect(
                URL(
                    "https://gitee.com/cuckoohello/geekplay-releases/" +
                        "attach_files/95/download/geekplay-0.2.95.json",
                ),
                URL(
                    "https://foruda.gitee.com/attach_file/95/" +
                        "geekplay-0.2.95.json?token=short-lived",
                ),
            ),
        )
        assertFalse(
            isAllowedUpdateRedirect(
                URL("https://gitee.com/source"),
                URL("https://downloads.example.test/latest.json"),
            ),
        )
        assertFalse(
            isAllowedUpdateRedirect(
                URL("https://updates.example.test/latest.json"),
                URL("http://updates.example.test/latest.json"),
            ),
        )
    }

    private class FakeTransport(
        private val manifest: String,
        private val downloadBytes: ByteArray = ByteArray(0),
        private val readFailure: IOException? = null,
        private val textResponses: Map<String, String> = emptyMap(),
        private val readFailures: Map<String, IOException> = emptyMap(),
        private val downloadResponses: Map<String, ByteArray> = emptyMap(),
        private val downloadFailures: Map<String, IOException> = emptyMap(),
    ) : AppUpdateTransport {
        var manifestReads = 0
        val textUrls = mutableListOf<String>()
        val downloadUrls = mutableListOf<String>()

        override fun readText(url: URL, maxBytes: Int): String {
            manifestReads += 1
            textUrls += url.toExternalForm()
            readFailures[url.toExternalForm()]?.let { throw it }
            readFailure?.let { throw it }
            return textResponses[url.toExternalForm()] ?: manifest
        }

        override fun download(
            url: URL,
            destination: File,
            expectedBytes: Long,
            onProgress: (downloadedBytes: Long, expectedBytes: Long) -> Unit,
        ) {
            val urlValue = url.toExternalForm()
            downloadUrls += urlValue
            downloadFailures[urlValue]?.let { throw it }
            val responseBytes = downloadResponses[urlValue] ?: downloadBytes
            onProgress(0, expectedBytes)
            destination.writeBytes(responseBytes)
            onProgress(responseBytes.size.toLong(), expectedBytes)
        }
    }

    private class FakeInspector(
        private val installedIdentity: AppPackageIdentity = AppPackageIdentity(
            "com.geekplay",
            101,
            setOf("release-signer"),
        ),
        private val downloadedIdentity: AppPackageIdentity = AppPackageIdentity(
            "com.geekplay",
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
            packageName = "com.geekplay",
            versionCode = 102,
            versionName = "0.2.92",
            minSdk = 21,
            apkFile = "geekplay-0.2.92.apk",
            apkUrl = URL("https://updates.example.test/geekplay-0.2.92.apk"),
            sha256 = sha256(bytes),
            sizeBytes = bytes.size.toLong(),
            publishedAt = "2026-10-09T02:00:00Z",
            releaseNotes = "Security update.",
        )

    private fun manifestJson(): String =
        """
        {
          "schemaVersion": 1,
          "packageName": "com.geekplay",
          "versionCode": 102,
          "versionName": "0.2.92",
          "minSdk": 21,
          "apkFile": "geekplay-0.2.92.apk",
          "sha256": "${sha256(ByteArray(12))}",
          "sizeBytes": 12,
          "publishedAt": "2026-10-09T02:00:00Z",
          "releaseNotes": {
            "en": "Security update.",
            "zh-CN": "安全更新。"
          }
        }
        """.trimIndent()

    private fun giteeReleaseJson(
        manifestUrl: URL,
        tag: String = "v0.2.92",
    ): String =
        """
        {
          "id": 92,
          "tag_name": "$tag",
          "prerelease": false,
          "assets": [
            {
              "name": "geekplay-${tag.removePrefix("v")}.json",
              "browser_download_url": "${manifestUrl.toExternalForm()}"
            }
          ]
        }
        """.trimIndent()

    private fun sha256(value: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
