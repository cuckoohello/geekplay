// SPDX-License-Identifier: GPL-3.0-or-later
// Adapted from WirelessDiPlay; see THIRD_PARTY_NOTICES.md.
package com.geekplay.update

import java.net.URL
import java.util.Locale
import org.json.JSONObject

internal data class AppUpdateRelease(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val minSdk: Int,
    val apkFile: String,
    val apkUrl: URL,
    val fallbackApkUrls: List<URL> = emptyList(),
    val sha256: String,
    val sizeBytes: Long,
    val publishedAt: String,
    val releaseNotes: String,
)

internal data class AppPackageIdentity(
    val packageName: String,
    val versionCode: Long,
    val signerSha256: Set<String>,
)

internal sealed interface AppUpdateDecision {
    data class OtherApplication(val release: AppUpdateRelease) : AppUpdateDecision
    data class Available(val release: AppUpdateRelease) : AppUpdateDecision
    data class UpToDate(val release: AppUpdateRelease) : AppUpdateDecision
    data class Unsupported(val release: AppUpdateRelease) : AppUpdateDecision
}

internal object AppUpdateManifestCodec {
    fun decode(
        json: String,
        manifestUrl: URL,
        preferredLanguage: String,
    ): AppUpdateRelease {
        require(json.toByteArray(Charsets.UTF_8).size <= MAX_MANIFEST_BYTES) {
            "Update manifest is too large"
        }
        val root = JSONObject(json)
        require(root.getInt("schemaVersion") == SCHEMA_VERSION) {
            "Unsupported update manifest schema"
        }
        val packageName = root.getString("packageName")
        require(PACKAGE_NAME.matches(packageName)) { "Invalid update package name" }
        val versionCode = root.getLong("versionCode")
        require(versionCode > 0) { "Invalid update version code" }
        val versionName = root.getString("versionName")
        require(versionName.isNotBlank() && versionName.length <= MAX_VERSION_NAME_LENGTH) {
            "Invalid update version name"
        }
        val minSdk = root.getInt("minSdk")
        require(minSdk > 0) { "Invalid update minimum SDK" }
        val apkFile = root.getString("apkFile")
        require(APK_FILE_NAME.matches(apkFile)) { "Invalid update APK file name" }
        val sha256 = root.getString("sha256")
        require(SHA256.matches(sha256)) { "Invalid update APK SHA-256" }
        val sizeBytes = root.getLong("sizeBytes")
        require(sizeBytes in 1..MAX_APK_BYTES) { "Invalid update APK size" }
        val publishedAt = root.getString("publishedAt")
        require(publishedAt.isNotBlank() && publishedAt.length <= MAX_TIMESTAMP_LENGTH) {
            "Invalid update publication timestamp"
        }
        val notes = root.optJSONObject("releaseNotes")
        val preferredNotesKey =
            if (preferredLanguage.lowercase(Locale.US).startsWith("zh")) "zh-CN" else "en"
        val releaseNotes = notes
            ?.optString(preferredNotesKey)
            ?.takeIf(String::isNotBlank)
            ?: notes?.optString("en").orEmpty()
        require(releaseNotes.length <= MAX_RELEASE_NOTES_LENGTH) {
            "Update release notes are too long"
        }

        return AppUpdateRelease(
            packageName = packageName,
            versionCode = versionCode,
            versionName = versionName,
            minSdk = minSdk,
            apkFile = apkFile,
            apkUrl = resolveApkUrl(manifestUrl, apkFile),
            sha256 = sha256,
            sizeBytes = sizeBytes,
            publishedAt = publishedAt,
            releaseNotes = releaseNotes,
        )
    }

    fun resolveApkUrl(
        manifestUrl: URL,
        apkFile: String,
    ): URL {
        require(APK_FILE_NAME.matches(apkFile)) { "Invalid update APK file name" }
        val manifestUri = manifestUrl.toURI()
        require(
            manifestUri.scheme.equals("https", ignoreCase = true) &&
                manifestUri.host != null &&
                manifestUri.userInfo == null &&
                manifestUri.fragment == null,
        ) {
            "Update manifest URL must use HTTPS"
        }
        val apkUri = manifestUri.resolve(apkFile)
        require(
            apkUri.scheme.equals("https", ignoreCase = true) &&
                apkUri.host.equals(manifestUri.host, ignoreCase = true) &&
                apkUri.port == manifestUri.port &&
                apkUri.userInfo == null &&
                apkUri.query == null &&
                apkUri.fragment == null,
        ) {
            "Update APK URL must stay on the manifest host"
        }
        return apkUri.toURL()
    }

    fun decide(
        release: AppUpdateRelease,
        installedPackageName: String,
        installedVersionCode: Long,
        deviceSdk: Int,
    ): AppUpdateDecision {
        return when {
            release.packageName != installedPackageName -> AppUpdateDecision.OtherApplication(release)
            release.minSdk > deviceSdk -> AppUpdateDecision.Unsupported(release)
            release.versionCode <= installedVersionCode -> AppUpdateDecision.UpToDate(release)
            else -> AppUpdateDecision.Available(release)
        }
    }

    fun validateDownloadedApk(
        release: AppUpdateRelease,
        installed: AppPackageIdentity,
        downloaded: AppPackageIdentity,
        actualSha256: String,
        actualSizeBytes: Long,
    ) {
        require(actualSizeBytes == release.sizeBytes) {
            "Downloaded APK size does not match the update manifest"
        }
        require(actualSha256 == release.sha256) {
            "Downloaded APK SHA-256 does not match the update manifest"
        }
        require(installed.packageName == release.packageName) {
            "Installed package identity does not match the update manifest"
        }
        require(downloaded.packageName == release.packageName) {
            "Downloaded APK package name does not match GeekPlay"
        }
        require(downloaded.versionCode == release.versionCode) {
            "Downloaded APK version does not match the update manifest"
        }
        require(downloaded.versionCode > installed.versionCode) {
            "Downloaded APK is not newer than the installed version"
        }
        require(installed.signerSha256.isNotEmpty()) {
            "Installed APK has no readable signing certificate"
        }
        require(downloaded.signerSha256 == installed.signerSha256) {
            "Downloaded APK is signed by a different certificate"
        }
    }

    private val PACKAGE_NAME =
        Regex("""[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+""")
    private val APK_FILE_NAME =
        Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,127}\.apk""")
    private val SHA256 = Regex("""[0-9a-f]{64}""")
    private const val SCHEMA_VERSION = 1
    private const val MAX_MANIFEST_BYTES = 64 * 1024
    private const val MAX_APK_BYTES = 256L * 1024L * 1024L
    private const val MAX_VERSION_NAME_LENGTH = 64
    private const val MAX_TIMESTAMP_LENGTH = 64
    private const val MAX_RELEASE_NOTES_LENGTH = 4_096
}
