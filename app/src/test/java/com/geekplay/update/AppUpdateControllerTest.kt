package com.geekplay.update

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import com.geekplay.ui.host.HostAppUpdateStatus
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28], application = Application::class)
class AppUpdateControllerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val worker = Queue()
    private val transport = Transport()
    private var now = 1_800_000_000_000L
    private val inspector = object : AppPackageInspector {
        override fun installed() = AppPackageIdentity("com.geekplay", 2000, setOf("signer"))
        override fun archive(apk: File) = AppPackageIdentity("com.geekplay", 2001, setOf("signer"))
    }

    @Before
    fun reset() {
        context.getSharedPreferences("app-update-runtime", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(context.packageManager).setCanRequestPackageInstalls(false)
        org.robolectric.util.ReflectionHelpers.getStaticField<MutableMap<String, Any>>(androidx.core.content.FileProvider::class.java, "sCache").clear()
    }

    @Test
    fun automaticChecksAreDailyAndNeverDownloadOrLaunchAnInstaller() {
        val controller = controller()
        val changes = mutableListOf<HostAppUpdateStatus>()
        controller.observe { changes += controller.state.status }
        controller.onIdleHome(true, "en")
        controller.onIdleHome(true, "en")
        assertEquals(1, worker.tasks.size)
        assertEquals(HostAppUpdateStatus.CHECKING, controller.state.status)
        worker.runAll()
        assertEquals(HostAppUpdateStatus.AVAILABLE, controller.state.status)
        controller.onIdleHome(true, "en")
        assertTrue(worker.tasks.isEmpty())
        assertEquals(1, transport.checks)
        assertEquals(0, transport.downloads)
        assertEquals(listOf(HostAppUpdateStatus.CHECKING, HostAppUpdateStatus.AVAILABLE), changes)
        assertNull(shadowOf(context as Application).nextStartedActivity)
        now += 24 * 60 * 60 * 1000
        controller.onIdleHome(true, "en")
        worker.runAll()
        assertEquals(2, transport.checks)
    }

    @Test
    fun disabledAutomaticChecksStillAllowExplicitChecksAndAttemptsSurviveProcessRestart() {
        val controller = controller()
        controller.onIdleHome(false, "en")
        assertTrue(worker.tasks.isEmpty())
        controller.check("en")
        worker.runAll()
        val restarted = controller()
        restarted.onIdleHome(true, "en")
        assertTrue(worker.tasks.isEmpty())
        restarted.check("en")
        worker.runAll()
        assertEquals(2, transport.checks)
    }

    @Test
    fun failedAutomaticCheckIsVisibleButDoesNotRetryOnEveryHomeRender() {
        transport.offline = true
        val controller = controller()
        controller.onIdleHome(true, "en")
        worker.runAll()
        assertEquals(HostAppUpdateStatus.FAILED, controller.state.status)
        assertTrue(controller.state.failureDetail.orEmpty().contains("offline"))
        repeat(10) { controller.onIdleHome(true, "en") }
        assertTrue(worker.tasks.isEmpty())
        assertEquals(1, transport.checks)
    }

    @Test
    fun legacyFeedPackageIsNotAnUpdateAndCannotBeDownloaded() {
        transport.packageName = "com.shihab.geekplay"
        val controller = controller()
        controller.check("en")
        worker.runAll()
        assertEquals(HostAppUpdateStatus.SOURCE_MISMATCH, controller.state.status)
        assertNull(controller.state.release)
        controller.download()
        worker.runAll()
        assertEquals(0, transport.downloads)
    }

    @Test
    fun newerUnsupportedAndroidReleaseIsNotDownloadable() {
        transport.minSdk = 35
        val controller = controller()
        controller.check("en")
        worker.runAll()
        assertEquals(HostAppUpdateStatus.UNSUPPORTED, controller.state.status)
        controller.download()
        worker.runAll()
        assertEquals(0, transport.downloads)
    }

    @Test
    fun explicitDownloadBecomesPendingInstallationWithoutLaunchingAnything() {
        val controller = checkedController()
        controller.download()
        assertEquals(HostAppUpdateStatus.DOWNLOADING, controller.state.status)
        worker.runAll()
        assertEquals(HostAppUpdateStatus.READY_TO_INSTALL, controller.state.status)
        assertEquals(100, controller.state.downloadPercent)
        assertEquals(1, transport.downloads)
        controller.onIdleHome(true, "en")
        assertTrue(worker.tasks.isEmpty())
        assertNull(shadowOf(context as Application).nextStartedActivity)
        controller.check("en")
        worker.runAll()
        assertEquals(HostAppUpdateStatus.READY_TO_INSTALL, controller.state.status)
    }

    @Test
    fun installationCannotBeginOrCompleteOverAProjectionSession() {
        val controller = checkedController()
        controller.download()
        worker.runAll()
        val intents = mutableListOf<Intent>()
        controller.install({ false }, intents::add)
        assertTrue(worker.tasks.isEmpty())
        var idle = true
        controller.install({ idle }, intents::add)
        idle = false
        worker.runAll()
        assertTrue(intents.isEmpty())
        assertEquals(HostAppUpdateStatus.READY_TO_INSTALL, controller.state.status)
    }

    @Test
    fun installationRechecksTheDownloadedFileBeforeRequestingSystemPermission() {
        val controller = checkedController()
        controller.download()
        worker.runAll()
        File(context.cacheDir, "updates/geekplay-2.0.1.apk").writeText("tampered")
        val intents = mutableListOf<Intent>()
        controller.install({ true }, intents::add)
        worker.runAll()
        assertTrue(intents.isEmpty())
        assertEquals(HostAppUpdateStatus.FAILED, controller.state.status)
        assertFalse(controller.state.canInstall)
    }

    @Test
    fun explicitInstallationUsesSystemConfirmationAndRefreshesGrantedSourcePermission() {
        val controller = checkedController()
        controller.download()
        worker.runAll()
        assertEquals(HostAppUpdateStatus.READY_TO_INSTALL, controller.state.status)
        val intents = mutableListOf<Intent>()
        controller.install({ true }, intents::add)
        worker.runAll()
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intents.single().action)
            assertEquals(HostAppUpdateStatus.INSTALL_PERMISSION_REQUIRED, controller.state.status)
            shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
            controller.refreshInstallPermission()
            assertEquals(HostAppUpdateStatus.READY_TO_INSTALL, controller.state.status)
            controller.install({ true }, intents::add)
            worker.runAll()
        }
        val installer = intents.last()
        assertEquals(Intent.ACTION_VIEW, installer.action)
        assertEquals("application/vnd.android.package-archive", installer.type)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            assertEquals("file", installer.data?.scheme)
            assertTrue(File(requireNotNull(installer.data?.path)).isFile)
        } else {
            assertEquals("content", installer.data?.scheme)
            assertTrue(installer.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        }
    }

    private fun checkedController() = controller().also { it.check("en"); worker.runAll() }

    private fun controller() = AppUpdateController(context,
        AppUpdateManager(context, AppUpdateSource.DirectManifest(URL("https://updates.example.test/latest.json")), transport, inspector),
        worker, Executor(Runnable::run), { now },
    )

    private class Queue : Executor {
        val tasks = java.util.ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { tasks.add(command) }
        fun runAll() { while (tasks.isNotEmpty()) tasks.remove().run() }
    }

    private class Transport : AppUpdateTransport {
        var checks = 0
        var downloads = 0
        var offline = false
        var packageName = "com.geekplay"
        var minSdk = 21
        private val bytes = "verified APK fixture".toByteArray()
        override fun readText(url: URL, maxBytes: Int): String {
            checks++
            if (offline) throw IOException("offline")
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            return """{"schemaVersion":1,"packageName":"$packageName","versionCode":2001,"versionName":"2.0.1","minSdk":$minSdk,"apkFile":"geekplay-2.0.1.apk","sha256":"$hash","sizeBytes":${bytes.size},"publishedAt":"2026-12-03T01:00:00Z","releaseNotes":{"en":"Update notes","zh-CN":"Update notes"}}"""
        }
        override fun download(url: URL, destination: File, expectedBytes: Long, onProgress: (Long, Long) -> Unit) {
            downloads++
            destination.writeBytes(bytes)
            onProgress(bytes.size.toLong(), expectedBytes)
        }
    }
}
