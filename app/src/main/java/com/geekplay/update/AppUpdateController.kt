package com.geekplay.update

import android.content.Context
import android.content.Intent
import com.geekplay.ui.host.HostAppUpdateFailure
import com.geekplay.ui.host.HostAppUpdateRelease
import com.geekplay.ui.host.HostAppUpdateStatus
import com.geekplay.ui.host.HostAppUpdateUiState
import java.io.Closeable
import java.io.File
import java.util.Calendar
import java.util.concurrent.Executor

/** Application-owned updates survive protocol and Activity changes, but never initiate installation. */
internal class AppUpdateController(
    context: Context,
    private val manager: AppUpdateManager,
    private val worker: Executor,
    private val callbackExecutor: Executor,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val preferences = context.getSharedPreferences("app-update-runtime", Context.MODE_PRIVATE)
    private val observers = linkedSetOf<() -> Unit>()
    private var release: AppUpdateRelease? = null
    private var apk: File? = null
    private var verifyingInstall = false
    var state = HostAppUpdateUiState(checkedAtMillis = preferences.getLong(LAST_ATTEMPT, 0))
        private set

    fun observe(observer: () -> Unit): Closeable {
        observers += observer
        return Closeable { observers -= observer }
    }

    fun refreshInstallPermission() {
        if (state.status == HostAppUpdateStatus.INSTALL_PERMISSION_REQUIRED && manager.installationAllowed) {
            publish(state.copy(status = HostAppUpdateStatus.READY_TO_INSTALL))
        }
    }

    fun onIdleHome(automaticCheckEnabled: Boolean, language: String) {
        if (!automaticCheckEnabled || state.busy || verifyingInstall || apk != null) return
        val checkedAt = state.checkedAtMillis
        if (checkedAt > 0 && sameDay(checkedAt, now())) return
        check(language)
    }

    fun check(language: String) {
        if (state.busy || verifyingInstall) return
        val checkedAt = now()
        preferences.edit().putLong(LAST_ATTEMPT, checkedAt).apply()
        val previousRelease = release
        val previousApk = apk
        publish(state.copy(status = HostAppUpdateStatus.CHECKING, checkedAtMillis = checkedAt, failure = null, failureDetail = null))
        worker.execute {
            val result = manager.check(language)
            callbackExecutor.execute {
                when (result) {
                    AppUpdateCheckResult.Disabled -> publish(state.copy(status = HostAppUpdateStatus.NOT_CHECKED))
                    is AppUpdateCheckResult.Failure -> fail(result.kind, result.detail)
                    is AppUpdateCheckResult.Success -> when (val decision = result.decision) {
                        is AppUpdateDecision.Available -> {
                            release = decision.release
                            apk = previousApk?.takeIf {
                                it.isFile && previousRelease?.sha256 == decision.release.sha256 &&
                                    previousRelease.versionCode == decision.release.versionCode
                            }
                            publish(state.copy(
                                status = if (apk != null) HostAppUpdateStatus.READY_TO_INSTALL else HostAppUpdateStatus.AVAILABLE,
                                release = decision.release.toUiRelease(), downloadPercent = 0,
                            ))
                        }
                        is AppUpdateDecision.UpToDate -> clearRelease(HostAppUpdateStatus.UP_TO_DATE)
                        is AppUpdateDecision.Unsupported -> clearRelease(HostAppUpdateStatus.UNSUPPORTED)
                        is AppUpdateDecision.OtherApplication -> clearRelease(HostAppUpdateStatus.SOURCE_MISMATCH)
                    }
                }
            }
        }
    }

    fun download() {
        if (state.busy || verifyingInstall) return
        val target = release ?: return
        apk = null
        publish(state.copy(status = HostAppUpdateStatus.DOWNLOADING, downloadPercent = 0, failure = null, failureDetail = null))
        worker.execute {
            var lastProgress = -5
            val result = manager.download(target) { count, total ->
                val progress = (count * 100L / total).toInt().coerceIn(0, 100)
                if (progress == 100 || progress >= lastProgress + 5) {
                    lastProgress = progress
                    callbackExecutor.execute { publish(state.copy(downloadPercent = progress)) }
                }
            }
            callbackExecutor.execute {
                when (result) {
                    is AppUpdateDownloadResult.Success -> {
                        apk = result.apk
                        publish(state.copy(status = HostAppUpdateStatus.READY_TO_INSTALL, downloadPercent = 100))
                    }
                    is AppUpdateDownloadResult.Failure -> fail(result.kind, result.detail)
                }
            }
        }
    }

    fun install(canInstall: () -> Boolean, launch: (Intent) -> Unit) {
        if (state.busy || verifyingInstall || !canInstall()) return
        val target = release ?: return
        val downloaded = apk ?: return
        verifyingInstall = true
        worker.execute {
            val verified = runCatching { manager.verifyForInstall(target, downloaded) }
            callbackExecutor.execute callback@{
                verifyingInstall = false
                if (verified.isFailure) {
                    apk = null
                    fail(AppUpdateFailureKind.INVALID_APK, verified.exceptionOrNull()?.message.orEmpty())
                    return@callback
                }
                // A connection may start while verification runs. Never launch an installer over it.
                if (!canInstall()) return@callback
                when (val action = manager.installAction(downloaded)) {
                    is AppUpdateInstallAction.RequestUnknownSourcesPermission -> {
                        publish(state.copy(status = HostAppUpdateStatus.INSTALL_PERMISSION_REQUIRED))
                        launchSafely(action.intent, launch)
                    }
                    is AppUpdateInstallAction.LaunchInstaller -> launchSafely(action.intent, launch)
                    is AppUpdateInstallAction.Failure -> installationFailed(action.detail)
                }
            }
        }
    }

    private fun launchSafely(intent: Intent, launch: (Intent) -> Unit) {
        runCatching { launch(intent) }.onFailure { installationFailed(it.message.orEmpty()) }
    }

    private fun installationFailed(detail: String) {
        publish(state.copy(status = HostAppUpdateStatus.FAILED, failure = HostAppUpdateFailure.INSTALLATION, failureDetail = detail))
    }

    private fun clearRelease(status: HostAppUpdateStatus) {
        release = null
        apk = null
        publish(state.copy(status = status, release = null, downloadPercent = 0))
    }

    private fun fail(kind: AppUpdateFailureKind, detail: String) {
        publish(state.copy(status = HostAppUpdateStatus.FAILED, failure = when (kind) {
            AppUpdateFailureKind.NETWORK -> HostAppUpdateFailure.NETWORK
            AppUpdateFailureKind.INVALID_RESPONSE -> HostAppUpdateFailure.INVALID_RESPONSE
            AppUpdateFailureKind.INVALID_APK -> HostAppUpdateFailure.INVALID_APK
        }, failureDetail = detail))
    }

    private fun publish(next: HostAppUpdateUiState) {
        if (next == state) return
        state = next
        observers.toList().forEach { it() }
    }

    private fun sameDay(first: Long, second: Long): Boolean {
        val a = Calendar.getInstance().apply { timeInMillis = first }
        val b = Calendar.getInstance().apply { timeInMillis = second }
        return a.get(Calendar.ERA) == b.get(Calendar.ERA) && a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    }

    private fun AppUpdateRelease.toUiRelease() = HostAppUpdateRelease(versionName, sizeBytes, publishedAt, releaseNotes)

    private companion object { const val LAST_ATTEMPT = "last_attempt_millis" }
}
