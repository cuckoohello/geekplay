// SPDX-License-Identifier: GPL-3.0-or-later
// Adapted from WirelessDiPlay; see THIRD_PARTY_NOTICES.md.
package com.geekplay.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal enum class AppUpdateFailureKind {
    NETWORK,
    INVALID_RESPONSE,
    INVALID_APK,
}

internal sealed interface AppUpdateCheckResult {
    data object Disabled : AppUpdateCheckResult
    data class Success(val decision: AppUpdateDecision) : AppUpdateCheckResult
    data class Failure(
        val kind: AppUpdateFailureKind,
        val detail: String,
    ) : AppUpdateCheckResult
}

internal sealed interface AppUpdateDownloadResult {
    data class Success(val apk: File) : AppUpdateDownloadResult
    data class Failure(
        val kind: AppUpdateFailureKind,
        val detail: String,
    ) : AppUpdateDownloadResult
}

internal sealed interface AppUpdateInstallAction {
    data class LaunchInstaller(val intent: Intent) : AppUpdateInstallAction
    data class RequestUnknownSourcesPermission(val intent: Intent) : AppUpdateInstallAction
    data class Failure(val detail: String) : AppUpdateInstallAction
}

internal interface AppUpdateTransport {
    @Throws(IOException::class)
    fun readText(url: URL, maxBytes: Int): String

    @Throws(IOException::class)
    fun download(
        url: URL,
        destination: File,
        expectedBytes: Long,
        onProgress: (downloadedBytes: Long, expectedBytes: Long) -> Unit,
    )
}

internal interface AppPackageInspector {
    fun installed(): AppPackageIdentity
    fun archive(apk: File): AppPackageIdentity
}

internal sealed interface AppUpdateSource {
    val url: URL

    data class GiteeLatestRelease(
        override val url: URL,
    ) : AppUpdateSource

    data class GitHubLatestRelease(
        override val url: URL,
    ) : AppUpdateSource

    data class DirectManifest(
        override val url: URL,
    ) : AppUpdateSource

    /** Tries each source in order and keeps the first usable manifest. */
    data class Fallback(
        val sources: List<AppUpdateSource>,
    ) : AppUpdateSource {
        init { require(sources.isNotEmpty()) }

        override val url: URL get() = sources.first().url
    }
}

internal class AppUpdateManager(
    private val context: Context,
    private val source: AppUpdateSource? = DEFAULT_SOURCE,
    private val transport: AppUpdateTransport = HttpsAppUpdateTransport(),
    private val packageInspector: AppPackageInspector = AndroidAppPackageInspector(context),
) {
    val isEnabled: Boolean
        get() = source != null

    val installationAllowed: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun check(preferredLanguage: String): AppUpdateCheckResult {
        val activeSource = source ?: return AppUpdateCheckResult.Disabled
        val installed = try {
            packageInspector.installed()
        } catch (error: Throwable) {
            return AppUpdateCheckResult.Failure(AppUpdateFailureKind.INVALID_RESPONSE,
                error.message ?: error.javaClass.simpleName)
        }
        return check(activeSource, installed, preferredLanguage)
    }

    private fun check(
        activeSource: AppUpdateSource,
        installed: AppPackageIdentity,
        preferredLanguage: String,
    ): AppUpdateCheckResult {
        if (activeSource is AppUpdateSource.Fallback) {
            var failure: AppUpdateCheckResult.Failure? = null
            var mismatch: AppUpdateCheckResult.Success? = null
            for (candidate in activeSource.sources) {
                when (val result = check(candidate, installed, preferredLanguage)) {
                    is AppUpdateCheckResult.Success -> {
                        // A manifest for another package means this mirror is stale, not that
                        // every mirror is; keep trying the remaining sources.
                        if (result.decision is AppUpdateDecision.OtherApplication) {
                            if (mismatch == null) mismatch = result
                        } else {
                            return result
                        }
                    }
                    is AppUpdateCheckResult.Failure -> failure = result
                    AppUpdateCheckResult.Disabled -> Unit
                }
            }
            return mismatch ?: failure ?: AppUpdateCheckResult.Disabled
        }
        return try {
            var releaseTag: String? = null
            val manifestUrl = when (activeSource) {
                is AppUpdateSource.DirectManifest -> activeSource.url
                is AppUpdateSource.GiteeLatestRelease -> {
                    val releaseJson = transport.readText(activeSource.url, MAX_RELEASE_INDEX_BYTES)
                    GiteeReleaseCodec.latestManifest(releaseJson, activeSource.url).also { releaseTag = it.tag }.url
                }
                is AppUpdateSource.GitHubLatestRelease -> {
                    val releaseJson = transport.readText(activeSource.url, MAX_RELEASE_INDEX_BYTES)
                    GitHubReleaseCodec.latestManifest(releaseJson, activeSource.url).also { releaseTag = it.tag }.url
                }
                is AppUpdateSource.Fallback -> error("Fallback sources are resolved before reading a manifest")
            }
            val release = AppUpdateManifestCodec.decode(
                transport.readText(manifestUrl, MAX_MANIFEST_BYTES), manifestUrl, preferredLanguage)
            releaseTag?.let { tag ->
                require(tag == "v${release.versionName}") { "Release tag does not match manifest version" }
            }
            AppUpdateCheckResult.Success(AppUpdateManifestCodec.decide(release, installed.packageName,
                installed.versionCode, Build.VERSION.SDK_INT))
        } catch (error: IOException) {
            AppUpdateCheckResult.Failure(AppUpdateFailureKind.NETWORK, activeSource.failureDetail(error))
        } catch (error: Throwable) {
            AppUpdateCheckResult.Failure(AppUpdateFailureKind.INVALID_RESPONSE, activeSource.failureDetail(error))
        }
    }

    fun download(
        release: AppUpdateRelease,
        onProgress: (downloadedBytes: Long, expectedBytes: Long) -> Unit,
    ): AppUpdateDownloadResult {
        val updateDirectory = File(context.cacheDir, UPDATE_CACHE_DIRECTORY)
        if (!updateDirectory.exists() && !updateDirectory.mkdirs()) {
            return AppUpdateDownloadResult.Failure(
                AppUpdateFailureKind.INVALID_APK,
                "Could not create the update cache directory",
            )
        }
        updateDirectory.listFiles()?.forEach { it.delete() }
        val partial = File(updateDirectory, ".partial-${release.apkFile}")
        val complete = File(updateDirectory, release.apkFile)
        return try {
            transport.download(release.apkUrl, partial, release.sizeBytes, onProgress)
            AppUpdateManifestCodec.validateDownloadedApk(release, packageInspector.installed(),
                packageInspector.archive(partial), sha256(partial), partial.length())
            check(partial.renameTo(complete)) { "Could not finalize the downloaded APK" }
            AppUpdateDownloadResult.Success(complete)
        } catch (error: IOException) {
            complete.delete()
            AppUpdateDownloadResult.Failure(AppUpdateFailureKind.NETWORK, release.apkUrl.failureDetail(error))
        } catch (error: Throwable) {
            complete.delete()
            AppUpdateDownloadResult.Failure(AppUpdateFailureKind.INVALID_APK, release.apkUrl.failureDetail(error))
        } finally {
            partial.delete()
        }
    }

    fun installAction(apk: File): AppUpdateInstallAction {
        val updateDirectory = File(context.cacheDir, UPDATE_CACHE_DIRECTORY)
        val isInUpdateDirectory = runCatching {
            apk.canonicalFile.parentFile == updateDirectory.canonicalFile
        }.getOrDefault(false)
        if (!apk.isFile || !isInUpdateDirectory) {
            return AppUpdateInstallAction.Failure("Verified update APK is unavailable")
        }
        if (
            requiresUnknownSourcesPermission(
                sdkInt = Build.VERSION.SDK_INT,
                canRequestPackageInstalls = installationAllowed,
            )
        ) {
            return AppUpdateInstallAction.RequestUnknownSourcesPermission(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        return try {
            val intent = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                legacyInstallerIntent(apk)
            } else {
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.updates",
                    apk,
                )
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, APK_MIME_TYPE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            AppUpdateInstallAction.LaunchInstaller(intent)
        } catch (error: Throwable) {
            AppUpdateInstallAction.Failure(
                error.message ?: error.javaClass.simpleName,
            )
        }
    }

    private fun legacyInstallerIntent(apk: File): Intent {
        val externalDirectory = context.externalCacheDir
            ?.let { File(it, UPDATE_CACHE_DIRECTORY) }
            ?: throw IOException("External update cache is unavailable")
        if (!externalDirectory.exists() && !externalDirectory.mkdirs()) {
            throw IOException("Could not create the external update cache directory")
        }
        externalDirectory.listFiles()?.forEach { it.delete() }
        val externalApk = File(externalDirectory, apk.name)
        apk.copyTo(externalApk, overwrite = true)
        if (!externalApk.setReadable(true, false)) {
            throw IOException("Could not make the update APK readable by the installer")
        }
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.fromFile(externalApk), APK_MIME_TYPE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    companion object {
        /** Cloudflare R2 first, then Gitee, then GitHub for networks where both are unreachable. */
        val DEFAULT_SOURCE: AppUpdateSource = AppUpdateSource.Fallback(
            listOf(
                AppUpdateSource.DirectManifest(URL("https://dl.geekplay.889121.xyz/geekplay/latest.json")),
                AppUpdateSource.GiteeLatestRelease(
                    URL("https://gitee.com/api/v5/repos/cuckoohello/geekplay-releases/releases/latest")),
                AppUpdateSource.GitHubLatestRelease(
                    URL("https://api.github.com/repos/cuckoohello/geekplay/releases?per_page=30")),
            ),
        )
        private const val UPDATE_CACHE_DIRECTORY = "updates"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val MAX_MANIFEST_BYTES = 64 * 1024
        private const val MAX_RELEASE_INDEX_BYTES = 512 * 1024

    }

    fun verifyForInstall(release: AppUpdateRelease, apk: File) {
        AppUpdateManifestCodec.validateDownloadedApk(
            release, packageInspector.installed(), packageInspector.archive(apk), sha256(apk), apk.length(),
        )
    }
}

private fun AppUpdateSource.failureDetail(error: Throwable): String =
    url.host + ": " + (error.message ?: error.javaClass.simpleName)

private fun URL.failureDetail(error: Throwable): String =
    host + ": " + (error.message ?: error.javaClass.simpleName)

private class HttpsAppUpdateTransport : AppUpdateTransport {
    override fun readText(url: URL, maxBytes: Int): String =
        open(url, accept = "application/json").useConnection { connection ->
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(BUFFER_BYTES)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(output.size() + count <= maxBytes) {
                        "Update manifest exceeded $maxBytes bytes"
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            bytes.toString(Charsets.UTF_8)
        }

    override fun download(
        url: URL,
        destination: File,
        expectedBytes: Long,
        onProgress: (downloadedBytes: Long, expectedBytes: Long) -> Unit,
    ) {
        open(url, accept = APK_MIME_TYPE).useConnection { connection ->
            val reportedLength = connection.contentLength.toLong()
            if (reportedLength >= 0 && reportedLength != expectedBytes) {
                throw IOException(
                    "Server reported $reportedLength bytes; expected $expectedBytes",
                )
            }
            connection.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    var downloaded = 0L
                    onProgress(downloaded, expectedBytes)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        if (downloaded > expectedBytes) {
                            throw IOException("Downloaded APK exceeded its declared size")
                        }
                        output.write(buffer, 0, count)
                        onProgress(downloaded, expectedBytes)
                    }
                    output.fd.sync()
                    if (downloaded != expectedBytes) {
                        throw IOException(
                            "Downloaded $downloaded bytes; expected $expectedBytes",
                        )
                    }
                }
            }
        }
    }

    private fun open(url: URL, accept: String): HttpsURLConnection {
        var currentUrl = url
        repeat(MAX_REDIRECTS + 1) { redirectCount ->
            if (!currentUrl.protocol.equals("https", ignoreCase = true)) {
                throw IOException("Update URL must use HTTPS")
            }
            val connection = currentUrl.openConnection() as? HttpsURLConnection
                ?: throw IOException("Update URL did not create an HTTPS connection")
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
            connection.readTimeout = READ_TIMEOUT_MILLIS
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("User-Agent", "GeekPlay-Updater/1")
            val status = connection.responseCode
            if (status == HttpsURLConnection.HTTP_OK) return connection
            if (status !in REDIRECT_STATUSES || redirectCount == MAX_REDIRECTS) {
                connection.disconnect()
                throw IOException("Update server returned HTTP $status")
            }
            val location = connection.getHeaderField("Location")
            connection.disconnect()
            val redirectUrl = location?.let { URL(currentUrl, it) }
                ?: throw IOException("Update redirect omitted its destination")
            if (!isAllowedUpdateRedirect(currentUrl, redirectUrl)) {
                throw IOException("Update redirect target is not allowed")
            }
            currentUrl = redirectUrl
        }
        throw IOException("Update server exceeded redirect limit")
    }

    private inline fun <T> HttpsURLConnection.useConnection(
        block: (HttpsURLConnection) -> T,
    ): T {
        try {
            return block(this)
        } finally {
            disconnect()
        }
    }

    private companion object {
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        const val BUFFER_BYTES = 32 * 1024
        const val CONNECT_TIMEOUT_MILLIS = 10_000
        const val READ_TIMEOUT_MILLIS = 30_000
        const val MAX_REDIRECTS = 3
        val REDIRECT_STATUSES = setOf(
            HttpsURLConnection.HTTP_MOVED_PERM,
            HttpsURLConnection.HTTP_MOVED_TEMP,
            HttpsURLConnection.HTTP_SEE_OTHER,
            307,
            308,
        )
    }
}

private class AndroidAppPackageInspector(context: Context) : AppPackageInspector {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager

    override fun installed(): AppPackageIdentity =
        identity(
            packageManager.getPackageInfo(appContext.packageName, signatureFlags()),
        )

    override fun archive(apk: File): AppPackageIdentity =
        packageManager.getPackageArchiveInfo(apk.absolutePath, signatureFlags())
            ?.let(::identity)
            ?: throw IllegalArgumentException("Downloaded file is not a readable APK")

    private fun identity(info: PackageInfo): AppPackageIdentity {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
                ?: throw IllegalArgumentException("APK signing information is unavailable")
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }.orEmpty()
        return AppPackageIdentity(
            packageName = info.packageName,
            versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            },
            signerSha256 = signatures.mapTo(linkedSetOf()) { signature ->
                MessageDigest.getInstance("SHA-256")
                    .digest(signature.toByteArray())
                    .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
            },
        )
    }

    private fun signatureFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

internal fun requiresUnknownSourcesPermission(
    sdkInt: Int,
    canRequestPackageInstalls: Boolean,
): Boolean =
    sdkInt >= Build.VERSION_CODES.O && !canRequestPackageInstalls

internal fun isAllowedUpdateRedirect(
    from: URL,
    to: URL,
): Boolean {
    if (
        !from.protocol.equals("https", ignoreCase = true) ||
        !to.protocol.equals("https", ignoreCase = true) ||
        to.userInfo != null
    ) {
        return false
    }
    val fromHost = from.host.lowercase()
    val toHost = to.host.lowercase()
    return if (fromHost == "gitee.com") {
        toHost == "gitee.com" || toHost == "foruda.gitee.com"
    } else {
        fromHost == toHost && from.port == to.port
    }
}
