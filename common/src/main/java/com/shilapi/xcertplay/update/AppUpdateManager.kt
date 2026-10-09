package com.shilapi.xcertplay.update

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

    data class DirectManifest(
        override val url: URL,
    ) : AppUpdateSource
}

internal class AppUpdateManager(
    private val context: Context,
    private val sources: List<AppUpdateSource> = configuredSources(context),
    private val transport: AppUpdateTransport = HttpsAppUpdateTransport(),
    private val packageInspector: AppPackageInspector = AndroidAppPackageInspector(context),
) {
    val isEnabled: Boolean
        get() = sources.isNotEmpty()

    fun check(preferredLanguage: String): AppUpdateCheckResult {
        if (sources.isEmpty()) return AppUpdateCheckResult.Disabled
        val installed = try {
            packageInspector.installed()
        } catch (error: Throwable) {
            return AppUpdateCheckResult.Failure(
                AppUpdateFailureKind.INVALID_RESPONSE,
                error.message ?: error.javaClass.simpleName,
            )
        }
        var invalidResponseDetail: String? = null
        var networkDetail: String? = null
        sources.forEachIndexed { index, source ->
            try {
                var giteeTag: String? = null
                val manifestUrl = when (source) {
                    is AppUpdateSource.DirectManifest -> source.url
                    is AppUpdateSource.GiteeLatestRelease -> {
                        val releaseJson =
                            transport.readText(source.url, MAX_GITEE_RELEASE_BYTES)
                        GiteeReleaseCodec.latestManifest(releaseJson, source.url).also {
                            giteeTag = it.tag
                        }.url
                    }
                }
                val json = transport.readText(manifestUrl, MAX_MANIFEST_BYTES)
                val decodedRelease = AppUpdateManifestCodec.decode(
                    json,
                    manifestUrl,
                    preferredLanguage,
                )
                giteeTag?.let { tag ->
                    require(tag == "v${decodedRelease.versionName}") {
                        "Gitee release tag does not match manifest version"
                    }
                }
                val release = decodedRelease.copy(
                    fallbackApkUrls = sources
                        .drop(index + 1)
                        .mapNotNull { fallback ->
                            (fallback as? AppUpdateSource.DirectManifest)?.url
                        }
                        .map { fallbackManifestUrl ->
                            AppUpdateManifestCodec.resolveApkUrl(
                                fallbackManifestUrl,
                                decodedRelease.apkFile,
                            )
                        },
                )
                return AppUpdateCheckResult.Success(
                    AppUpdateManifestCodec.decide(
                        release = release,
                        installedPackageName = installed.packageName,
                        installedVersionCode = installed.versionCode,
                        deviceSdk = Build.VERSION.SDK_INT,
                    ),
                )
            } catch (error: IOException) {
                networkDetail = source.failureDetail(error)
            } catch (error: Throwable) {
                invalidResponseDetail = source.failureDetail(error)
            }
        }
        return if (invalidResponseDetail != null) {
            AppUpdateCheckResult.Failure(
                AppUpdateFailureKind.INVALID_RESPONSE,
                requireNotNull(invalidResponseDetail),
            )
        } else {
            AppUpdateCheckResult.Failure(
                AppUpdateFailureKind.NETWORK,
                networkDetail ?: "All update sources failed",
            )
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
        var invalidApkDetail: String? = null
        var networkDetail: String? = null
        (listOf(release.apkUrl) + release.fallbackApkUrls)
            .distinctBy { it.toExternalForm() }
            .forEach { downloadUrl ->
                partial.delete()
                complete.delete()
                try {
                    transport.download(
                        url = downloadUrl,
                        destination = partial,
                        expectedBytes = release.sizeBytes,
                        onProgress = onProgress,
                    )
                    val actualSize = partial.length()
                    val actualSha256 = sha256(partial)
                    val installed = packageInspector.installed()
                    val downloaded = packageInspector.archive(partial)
                    AppUpdateManifestCodec.validateDownloadedApk(
                        release = release,
                        installed = installed,
                        downloaded = downloaded,
                        actualSha256 = actualSha256,
                        actualSizeBytes = actualSize,
                    )
                    check(partial.renameTo(complete)) {
                        "Could not finalize the downloaded APK"
                    }
                    return AppUpdateDownloadResult.Success(complete)
                } catch (error: IOException) {
                    networkDetail = downloadUrl.failureDetail(error)
                } catch (error: Throwable) {
                    invalidApkDetail = downloadUrl.failureDetail(error)
                } finally {
                    partial.delete()
                }
            }
        complete.delete()
        return if (invalidApkDetail != null) {
            AppUpdateDownloadResult.Failure(
                AppUpdateFailureKind.INVALID_APK,
                requireNotNull(invalidApkDetail),
            )
        } else {
            AppUpdateDownloadResult.Failure(
                AppUpdateFailureKind.NETWORK,
                networkDetail ?: "All update downloads failed",
            )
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
        val canRequestPackageInstalls =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                context.packageManager.canRequestPackageInstalls()
        if (
            requiresUnknownSourcesPermission(
                sdkInt = Build.VERSION.SDK_INT,
                canRequestPackageInstalls = canRequestPackageInstalls,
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
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.updates",
                apk,
            )
            AppUpdateInstallAction.LaunchInstaller(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, APK_MIME_TYPE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        } catch (error: Throwable) {
            AppUpdateInstallAction.Failure(
                error.message ?: error.javaClass.simpleName,
            )
        }
    }

    companion object {
        private const val CONFIGURATION_METADATA =
            "com.shilapi.xcertplay.UPDATE_R2_MANIFEST_URL"
        private const val GITEE_CONFIGURATION_METADATA =
            "com.shilapi.xcertplay.UPDATE_GITEE_RELEASE_API_URL"
        private const val UPDATE_CACHE_DIRECTORY = "updates"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val MAX_MANIFEST_BYTES = 64 * 1024
        private const val MAX_GITEE_RELEASE_BYTES = 256 * 1024

        private fun configuredSources(context: Context): List<AppUpdateSource> {
            val metadata = runCatching {
                context.packageManager
                    .getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
                    .metaData
            }.getOrNull()
            return listOfNotNull(
                configuredUrl(metadata?.getString(GITEE_CONFIGURATION_METADATA))?.let {
                    AppUpdateSource.GiteeLatestRelease(it)
                },
                configuredUrl(metadata?.getString(CONFIGURATION_METADATA))?.let {
                    AppUpdateSource.DirectManifest(it)
                },
            )
        }

        private fun configuredUrl(rawValue: String?): URL? {
            val value = rawValue?.trim().orEmpty()
            if (value.isEmpty()) return null
            return runCatching {
                URL(value).also { url ->
                    require(
                        url.protocol.equals("https", ignoreCase = true) &&
                            url.host.isNotBlank() &&
                            url.userInfo == null &&
                            url.query == null &&
                            url.ref == null,
                    ) {
                        "Configured update manifest URL must use HTTPS"
                    }
                }
            }.getOrNull()
        }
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
