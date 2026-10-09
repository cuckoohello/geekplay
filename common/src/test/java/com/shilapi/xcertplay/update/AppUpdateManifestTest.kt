package com.shilapi.xcertplay.update

import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AppUpdateManifestTest {
    @Test
    fun decodesLocalizedReleaseFromSameHttpsHost() {
        val release = AppUpdateManifestCodec.decode(
            json = manifestJson(),
            manifestUrl = URL("https://updates.example.test/latest.json"),
            preferredLanguage = "zh-CN",
        )

        assertEquals("com.shihab.geekplay", release.packageName)
        assertEquals(102, release.versionCode)
        assertEquals("0.2.92", release.versionName)
        assertEquals(21, release.minSdk)
        assertEquals("geekplay-0.2.92-r2-updates.apk", release.apkFile)
        assertEquals(
            "https://updates.example.test/geekplay-0.2.92-r2-updates.apk",
            release.apkUrl.toString(),
        )
        assertEquals("安全更新。", release.releaseNotes)
    }

    @Test
    fun resolvesApkNextToPrefixedManifest() {
        val release = AppUpdateManifestCodec.decode(
            json = manifestJson(),
            manifestUrl = URL("https://updates.example.test/geekplay/latest.json"),
            preferredLanguage = "en",
        )

        assertEquals(
            "https://updates.example.test/geekplay/geekplay-0.2.92-r2-updates.apk",
            release.apkUrl.toString(),
        )
    }

    @Test
    fun rejectsUnsafeApkFileName() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            AppUpdateManifestCodec.decode(
                manifestJson(apkFile = "../other.apk"),
                URL("https://updates.example.test/latest.json"),
                "en",
            )
        }

        assertEquals("Invalid update APK file name", error.message)
    }

    @Test
    fun rejectsNonHttpsManifestUrl() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            AppUpdateManifestCodec.decode(
                manifestJson(),
                URL("http://updates.example.test/latest.json"),
                "en",
            )
        }

        assertEquals("Update manifest URL must use HTTPS", error.message)
    }

    @Test
    fun choosesAvailabilityFromPackageVersionAndSdk() {
        val release = AppUpdateManifestCodec.decode(
            manifestJson(),
            URL("https://updates.example.test/latest.json"),
            "en",
        )

        assertEquals(
            AppUpdateDecision.Available(release),
            AppUpdateManifestCodec.decide(
                release,
                installedPackageName = "com.shihab.geekplay",
                installedVersionCode = 101,
                deviceSdk = 22,
            ),
        )
        assertEquals(
            AppUpdateDecision.UpToDate(release),
            AppUpdateManifestCodec.decide(
                release,
                installedPackageName = "com.shihab.geekplay",
                installedVersionCode = 102,
                deviceSdk = 22,
            ),
        )
        val unsupportedRelease = release.copy(minSdk = 23)
        assertEquals(
            AppUpdateDecision.Unsupported(unsupportedRelease),
            AppUpdateManifestCodec.decide(
                unsupportedRelease,
                installedPackageName = "com.shihab.geekplay",
                installedVersionCode = 101,
                deviceSdk = 22,
            ),
        )
    }

    @Test
    fun validatesDownloadedIdentityAndRejectsDifferentSigner() {
        val release = AppUpdateManifestCodec.decode(
            manifestJson(),
            URL("https://updates.example.test/latest.json"),
            "en",
        )
        val installed = AppPackageIdentity("com.shihab.geekplay", 101, setOf("signer"))
        val downloaded = AppPackageIdentity("com.shihab.geekplay", 102, setOf("signer"))

        AppUpdateManifestCodec.validateDownloadedApk(
            release,
            installed,
            downloaded,
            actualSha256 = release.sha256,
            actualSizeBytes = release.sizeBytes,
        )

        val error = assertThrows(IllegalArgumentException::class.java) {
            AppUpdateManifestCodec.validateDownloadedApk(
                release,
                installed,
                downloaded.copy(signerSha256 = setOf("attacker")),
                actualSha256 = release.sha256,
                actualSizeBytes = release.sizeBytes,
            )
        }
        assertEquals("Downloaded APK is signed by a different certificate", error.message)
    }

    private fun manifestJson(
        apkFile: String = "geekplay-0.2.92-r2-updates.apk",
    ): String =
        """
        {
          "schemaVersion": 1,
          "packageName": "com.shihab.geekplay",
          "versionCode": 102,
          "versionName": "0.2.92",
          "minSdk": 21,
          "apkFile": "$apkFile",
          "sha256": "${"a".repeat(64)}",
          "sizeBytes": 12,
          "publishedAt": "2026-10-09T02:00:00Z",
          "releaseNotes": {
            "en": "Security update.",
            "zh-CN": "安全更新。"
          }
        }
        """.trimIndent()
}
