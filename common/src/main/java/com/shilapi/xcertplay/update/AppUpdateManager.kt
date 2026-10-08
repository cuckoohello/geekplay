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

internal class AppUpdateManager(
    private val context: Context,
    private val manifestUrl: URL? = configuredManifestUrl(context),
    private val transport: AppUpdateTransport = HttpsAppUpdateTransport(),
    private val packageInspector: AppPackageInspector = AndroidAppPackageInspector(context),
) {
    val isEnabled: Boolean
        get() = manifestUrl != null

    fun check(preferredLanguage: String): AppUpdateCheckResult {
        val url = manifestUrl ?: return AppUpdateCheckResult.Disabled
        return try {
            val json = transport.readText(url, MAX_MANIFEST_BYTES)
            val release = AppUpdateManifestCodec.decode(json, url, preferredLanguage)
            val installed = packageInspector.installed()
            AppUpdateCheckResult.Success(
                AppUpdateManifestCodec.decide(
                    release = release,
                    installedPackageName = installed.packageName,
                    installedVersionCode = installed.versionCode,
                    deviceSdk = Build.VERSION.SDK_INT,
                ),
            )
        } catch (error: IOException) {
            AppUpdateCheckResult.Failure(
                AppUpdateFailureKind.NETWORK,
                error.message ?: error.javaClass.simpleName,
            )
        } catch (error: Throwable) {
            AppUpdateCheckResult.Failure(
                AppUpdateFailureKind.INVALID_RESPONSE,
                error.message ?: error.javaClass.simpleName,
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
        return try {
            transport.download(
                url = release.apkUrl,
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
            AppUpdateDownloadResult.Success(complete)
        } catch (error: IOException) {
            partial.delete()
            complete.delete()
            AppUpdateDownloadResult.Failure(
                AppUpdateFailureKind.NETWORK,
                error.message ?: error.javaClass.simpleName,
            )
        } catch (error: Throwable) {
            partial.delete()
            complete.delete()
            AppUpdateDownloadResult.Failure(
                AppUpdateFailureKind.INVALID_APK,
                error.message ?: error.javaClass.simpleName,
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
            "com.shilapi.xcertplay.UPDATE_MANIFEST_URL"
        private const val UPDATE_CACHE_DIRECTORY = "updates"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val MAX_MANIFEST_BYTES = 64 * 1024

        private fun configuredManifestUrl(context: Context): URL? {
            val value = runCatching {
                context.packageManager
                    .getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
                    .metaData
                    ?.getString(CONFIGURATION_METADATA)
            }.getOrNull()?.trim().orEmpty()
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
        if (!url.protocol.equals("https", ignoreCase = true)) {
            throw IOException("Update URL must use HTTPS")
        }
        val connection = url.openConnection() as? HttpsURLConnection
            ?: throw IOException("Update URL did not create an HTTPS connection")
        connection.instanceFollowRedirects = false
        connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
        connection.readTimeout = READ_TIMEOUT_MILLIS
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept", accept)
        connection.setRequestProperty("Accept-Encoding", "identity")
        connection.setRequestProperty("User-Agent", "GeekPlay-Updater/1")
        return connection
    }

    private inline fun <T> HttpsURLConnection.useConnection(
        block: (HttpsURLConnection) -> T,
    ): T {
        try {
            val status = responseCode
            if (status != HttpsURLConnection.HTTP_OK) {
                throw IOException("Update server returned HTTP $status")
            }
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
