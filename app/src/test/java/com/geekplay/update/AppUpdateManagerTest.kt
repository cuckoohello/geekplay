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
            source = AppUpdateSource.DirectManifest(
                    URL("https://updates.example.test/latest.json"),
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
            source = AppUpdateSource.DirectManifest(
                    URL("https://updates.example.test/latest.json"),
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
    fun usesOnlyTheGiteeManifestAndApk() {
        val api = URL("https://gitee.com/api/v5/repos/cuckoohello/geekplay-releases/releases/latest")
        val manifest = URL("https://gitee.com/cuckoohello/geekplay-releases/releases/download/v0.2.92/geekplay-0.2.92.json")
        val transport = FakeTransport(manifestJson(), textResponses = mapOf(
            api.toExternalForm() to giteeReleaseJson(manifest), manifest.toExternalForm() to manifestJson()))
        val manager = AppUpdateManager(activity, AppUpdateSource.GiteeLatestRelease(api), transport, FakeInspector())
        val result = manager.check("en") as AppUpdateCheckResult.Success
        val release = (result.decision as AppUpdateDecision.Available).release
        assertEquals("https://gitee.com/cuckoohello/geekplay-releases/releases/download/v0.2.92/geekplay-0.2.92.apk",
            release.apkUrl.toExternalForm())
        assertEquals(listOf(api.toExternalForm(), manifest.toExternalForm()), transport.textUrls)
    }

    @Test
    fun defaultSourceTriesCloudflareThenGiteeThenGitHub() {
        val sources = (AppUpdateManager.DEFAULT_SOURCE as AppUpdateSource.Fallback).sources
        assertEquals(
            listOf(
                AppUpdateSource.DirectManifest(URL("https://dl.geekplay.889121.xyz/geekplay/latest.json")),
                AppUpdateSource.GiteeLatestRelease(
                    URL("https://gitee.com/api/v5/repos/cuckoohello/geekplay-releases/releases/latest"),
                ),
                AppUpdateSource.GitHubLatestRelease(
                    URL("https://api.github.com/repos/cuckoohello/geekplay/releases?per_page=30"),
                ),
            ),
            sources,
        )
    }

    @Test
    fun staleMirrorServingAnotherPackageDoesNotStopTheFallback() {
        val cloudflare = URL("https://dl.geekplay.889121.xyz/geekplay/latest.json")
        val api = URL("https://gitee.com/api/v5/repos/cuckoohello/geekplay-releases/releases/latest")
        val manifest = URL("https://gitee.com/cuckoohello/geekplay-releases/releases/download/v0.2.92/geekplay-0.2.92.json")
        val transport = FakeTransport(
            manifestJson(),
            textResponses = mapOf(
                cloudflare.toExternalForm() to manifestJson(packageName = "com.shihab.geekplay"),
                api.toExternalForm() to giteeReleaseJson(manifest),
                manifest.toExternalForm() to manifestJson(),
            ),
        )
        val manager = AppUpdateManager(
            activity,
            AppUpdateSource.Fallback(
                listOf(AppUpdateSource.DirectManifest(cloudflare), AppUpdateSource.GiteeLatestRelease(api)),
            ),
            transport,
            FakeInspector(),
        )

        val result = manager.check("en")

        assertTrue(result is AppUpdateCheckResult.Success)
        assertEquals(
            AppUpdateDecision.Available::class.java,
            (result as AppUpdateCheckResult.Success).decision.javaClass,
        )
    }

    @Test
    fun unreachableGiteeAlsoFallsBackToGitHub() {
        val cloudflare = URL("https://dl.geekplay.889121.xyz/geekplay/latest.json")
        val api = URL("https://gitee.com/api/v5/repos/cuckoohello/geekplay-releases/releases/latest")
        val githubApi = URL("https://api.github.com/repos/cuckoohello/geekplay/releases?per_page=30")
        val manifest = URL("https://github.com/cuckoohello/geekplay/releases/download/v0.2.92/geekplay-0.2.92.json")
        val transport = FakeTransport(
            manifestJson(),
            textResponses = mapOf(
                githubApi.toExternalForm() to githubReleasesJson(manifest),
                manifest.toExternalForm() to manifestJson(),
            ),
            readFailures = mapOf(
                cloudflare.toExternalForm() to IOException("Cloudflare is unreachable"),
                api.toExternalForm() to IOException("Gitee is unreachable"),
            ),
        )
        val manager = AppUpdateManager(
            activity,
            AppUpdateSource.Fallback(
                listOf(
                    AppUpdateSource.DirectManifest(cloudflare),
                    AppUpdateSource.GiteeLatestRelease(api),
                    AppUpdateSource.GitHubLatestRelease(githubApi),
                ),
            ),
            transport,
            FakeInspector(),
        )

        val result = manager.check("en")

        assertTrue(result is AppUpdateCheckResult.Success)
        assertEquals(
            listOf(cloudflare.toExternalForm(), api.toExternalForm(), githubApi.toExternalForm(), manifest.toExternalForm()),
            transport.textUrls,
        )
    }

    @Test
    fun unreachableCloudflareManifestFallsBackToGitee() {
        val cloudflare = URL("https://dl.geekplay.889121.xyz/geekplay/latest.json")
        val api = URL("https://gitee.com/api/v5/repos/cuckoohello/geekplay-releases/releases/latest")
        val manifest = URL("https://gitee.com/cuckoohello/geekplay-releases/releases/download/v0.2.92/geekplay-0.2.92.json")
        val transport = FakeTransport(
            manifestJson(),
            textResponses = mapOf(
                api.toExternalForm() to giteeReleaseJson(manifest),
                manifest.toExternalForm() to manifestJson(),
            ),
            readFailures = mapOf(cloudflare.toExternalForm() to IOException("Cloudflare is unreachable")),
        )
        val manager = AppUpdateManager(
            activity,
            AppUpdateSource.Fallback(
                listOf(AppUpdateSource.DirectManifest(cloudflare), AppUpdateSource.GiteeLatestRelease(api)),
            ),
            transport,
            FakeInspector(),
        )

        val result = manager.check("en")

        assertTrue(result is AppUpdateCheckResult.Success)
        assertEquals(
            listOf(cloudflare.toExternalForm(), api.toExternalForm(), manifest.toExternalForm()),
            transport.textUrls,
        )
    }

    @Test
    fun giteeFailuresAreReportedWithoutTryingAnotherSource() {
        val api = URL("https://gitee.com/api/v5/repos/cuckoohello/geekplay-releases/releases/latest")
        val manifest = URL("https://gitee.com/cuckoohello/geekplay-releases/releases/download/v0.2.92/geekplay-0.2.92.json")
        for (kind in listOf("network", "invalid-json", "wrong-version")) {
            val transport = FakeTransport(manifestJson(),
                readFailures = if (kind == "network") mapOf(api.toExternalForm() to IOException("offline")) else emptyMap(),
                textResponses = mapOf(api.toExternalForm() to giteeReleaseJson(manifest),
                    manifest.toExternalForm() to when (kind) {
                        "invalid-json" -> "{not-json"
                        "wrong-version" -> manifestJson().replace("0.2.92", "0.2.93")
                        else -> manifestJson()
                    }))
            val manager = AppUpdateManager(activity, AppUpdateSource.GiteeLatestRelease(api), transport, FakeInspector())
            val result = manager.check("en") as AppUpdateCheckResult.Failure
            assertEquals(if (kind == "network") AppUpdateFailureKind.NETWORK else AppUpdateFailureKind.INVALID_RESPONSE, result.kind)
            assertEquals(if (kind == "network") listOf(api.toExternalForm())
                else listOf(api.toExternalForm(), manifest.toExternalForm()), transport.textUrls)
        }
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
            source = AppUpdateSource.DirectManifest(
                    URL("https://updates.example.test/latest.json"),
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
    fun rejectsInvalidGiteeApkWithoutFallback() {
        val bytes = "signed-update".toByteArray()
        val apk = URL("https://gitee.com/cuckoohello/geekplay-releases/releases/download/v0.2.92/geekplay-0.2.92.apk")
        val transport = FakeTransport(manifestJson(), downloadResponses = mapOf(apk.toExternalForm() to "invalid".toByteArray()))
        val manager = AppUpdateManager(activity, null, transport, FakeInspector())
        val result = manager.download(release(bytes).copy(apkUrl = apk)) { _, _ -> }
        assertTrue(result is AppUpdateDownloadResult.Failure)
        assertEquals(AppUpdateFailureKind.INVALID_APK, (result as AppUpdateDownloadResult.Failure).kind)
        assertEquals(listOf(apk.toExternalForm()), transport.downloadUrls)
        assertFalse(File(activity.cacheDir, "updates").listFiles().orEmpty().any())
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
            source = AppUpdateSource.DirectManifest(
                    URL("https://updates.example.test/latest.json"),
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
    fun reportsGiteeApkNetworkFailureWithoutAnotherDownload() {
        val apk = URL("https://gitee.com/cuckoohello/geekplay-releases/releases/download/v0.2.92/geekplay-0.2.92.apk")
        val transport = FakeTransport(manifestJson(), downloadFailures = mapOf(apk.toExternalForm() to IOException("gitee offline")))
        val manager = AppUpdateManager(activity, null, transport, FakeInspector())
        val result = manager.download(release().copy(apkUrl = apk)) { _, _ -> } as AppUpdateDownloadResult.Failure
        assertEquals(AppUpdateFailureKind.NETWORK, result.kind)
        assertEquals("gitee.com: gitee offline", result.detail)
        assertEquals(listOf(apk.toExternalForm()), transport.downloadUrls)
        assertFalse(File(activity.cacheDir, "updates").listFiles().orEmpty().any())
    }

    @Test
    fun authorizedInstallerCreatesUserConfirmedPackageInstallerIntent() {
        shadowOf(activity.packageManager).setCanRequestPackageInstalls(true)
        val manager = AppUpdateManager(
            context = activity,
            source = null,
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
    @Config(sdk = [23])
    fun legacyInstallerUsesAReadableFileUri() {
        shadowOf(activity.packageManager).setCanRequestPackageInstalls(false)
        val manager = AppUpdateManager(
            context = activity,
            source = null,
            transport = FakeTransport(manifestJson()),
            packageInspector = FakeInspector(),
        )
        val bytes = byteArrayOf(1, 2, 3)
        val apk = File(activity.cacheDir, "updates/app.apk").apply {
            parentFile?.mkdirs()
            writeBytes(bytes)
        }

        val action = manager.installAction(apk)

        assertTrue(action.toString(), action is AppUpdateInstallAction.LaunchInstaller)
        val intent = (action as AppUpdateInstallAction.LaunchInstaller).intent
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("file", intent.data?.scheme)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        val publicApk = File(requireNotNull(intent.data?.path))
        assertTrue(publicApk.isFile)
        assertTrue(publicApk.canRead())
        assertEquals(bytes.toList(), publicApk.readBytes().toList())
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

    private fun manifestJson(packageName: String = "com.geekplay"): String =
        """
        {
          "schemaVersion": 1,
          "packageName": "$packageName",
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

    private fun githubReleasesJson(
        manifestUrl: URL,
        tag: String = "v0.2.92",
    ): String =
        """
        [
          {
            "tag_name": "$tag",
            "draft": false,
            "prerelease": true,
            "assets": [
              {
                "name": "geekplay-${tag.removePrefix("v")}.json",
                "browser_download_url": "${manifestUrl.toExternalForm()}"
              }
            ]
          }
        ]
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
