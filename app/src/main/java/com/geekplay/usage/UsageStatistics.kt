package com.geekplay.usage

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import com.geekplay.BuildConfig
import com.geekplay.platform.android.network.AndroidDefaultInternet
import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.projection.ConnectionMethodKind
import org.json.JSONException
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection.HTTP_NO_CONTENT
import java.net.URL
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

/** Host events arrive on the main thread; the journal and HTTPS are serialized off it. */
internal class UsageStatistics(
    private val journal: UsageJournal,
    private val today: () -> LocalDate,
    private val worker: Executor,
    private val canTryNetwork: () -> Boolean,
    private val observeNetwork: (() -> Unit) -> Closeable,
    private val upload: ((UsageBatch, () -> Boolean) -> Boolean)?,
) {
    @Volatile private var enabledEpoch: Any? = null
    private var initialized = false
    private var networkObservation: Closeable? = null
    private val uploadLock = Any()
    private var uploadQueued = false
    private var nextOpportunity: Any? = null

    fun setEnabled(enabled: Boolean) {
        if (initialized && (enabledEpoch != null) == enabled) return
        initialized = true
        enabledEpoch = if (enabled) Any() else null
        if (!enabled) {
            networkObservation?.close()
            networkObservation = null
            enqueue(journal::clearDays)
        }
    }

    fun onForeground() {
        val epoch = enabledEpoch ?: return
        if (upload == null) return
        recordActivity(epoch)
        if (networkObservation == null) {
            networkObservation = try {
                observeNetwork { requestUpload(epoch) }
            } catch (_: RuntimeException) {
                Log.w(TAG, "Usage statistics could not observe network changes")
                null
            }
        }
        requestUpload(epoch)
    }

    fun onConnectionAttempt(
        protocol: String,
        method: ConnectionMethodKind,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
    ) {
        val epoch = enabledEpoch ?: return
        if (upload == null) return
        val tracked = UsageProtocol.entries.firstOrNull { it.wireName == protocol } ?: return
        recordAttempt(epoch, tracked, method, trigger, networkMode)
    }

    fun onConnectionSuccess(
        protocol: String,
        method: ConnectionMethodKind,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
    ) {
        val epoch = enabledEpoch ?: return
        if (upload == null) return
        val tracked = UsageProtocol.entries.firstOrNull { it.wireName == protocol } ?: return
        recordSuccess(epoch, tracked, method, trigger, networkMode)
    }

    fun onConnectionCanceled(
        protocol: String,
        method: ConnectionMethodKind,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
    ) {
        val epoch = enabledEpoch ?: return
        if (upload == null) return
        val tracked = UsageProtocol.entries.firstOrNull { it.wireName == protocol } ?: return
        recordCanceled(epoch, tracked, method, trigger, networkMode)
    }

    fun onConnectionFailure(
        protocol: String,
        method: ConnectionMethodKind,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
        backend: UsageBackend,
        failureCode: String?,
    ) {
        val epoch = enabledEpoch ?: return
        if (upload == null) return
        val tracked = UsageProtocol.entries.firstOrNull { it.wireName == protocol } ?: return
        recordFailure(epoch, tracked, method, trigger, networkMode, backend, failureCode)
    }

    private fun recordActivity(epoch: Any) {
        val date = today()
        enqueue {
            if (enabledEpoch === epoch) journal.recordActivity(date)
        }
    }

    private fun recordAttempt(
        epoch: Any,
        protocol: UsageProtocol,
        method: ConnectionMethodKind,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
    ) {
        val date = today()
        enqueue {
            if (enabledEpoch === epoch) {
                journal.recordAttempt(date, protocol, method.toUsageMethod(), trigger, networkMode)
            }
        }
        requestUpload(epoch)
    }

    private fun recordSuccess(
        epoch: Any,
        protocol: UsageProtocol,
        method: ConnectionMethodKind,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
    ) {
        val date = today()
        enqueue {
            if (enabledEpoch === epoch) {
                journal.recordSuccess(date, protocol, method.toUsageMethod(), trigger, networkMode)
            }
        }
        requestUpload(epoch)
    }

    private fun recordCanceled(
        epoch: Any,
        protocol: UsageProtocol,
        method: ConnectionMethodKind,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
    ) {
        val date = today()
        enqueue {
            if (enabledEpoch === epoch) {
                journal.recordCanceled(date, protocol, method.toUsageMethod(), trigger, networkMode)
            }
        }
        requestUpload(epoch)
    }

    private fun recordFailure(
        epoch: Any,
        protocol: UsageProtocol,
        method: ConnectionMethodKind,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
        backend: UsageBackend,
        failureCode: String?,
    ) {
        val date = today()
        enqueue {
            if (enabledEpoch === epoch) {
                journal.recordFailure(
                    date,
                    protocol,
                    method.toUsageMethod(),
                    trigger,
                    networkMode,
                    backend,
                    failureCode,
                )
            }
        }
        requestUpload(epoch)
    }

    private fun requestUpload(epoch: Any) {
        if (upload == null) return
        synchronized(uploadLock) {
            if (enabledEpoch !== epoch) return
            if (uploadQueued) {
                // A new route may become usable while an earlier request is still failing.
                nextOpportunity = epoch
                return
            }
            uploadQueued = true
        }
        uploadAtOpportunity(epoch)
    }

    private fun uploadAtOpportunity(epoch: Any) {
        enqueue {
            try {
                if (enabledEpoch !== epoch) return@enqueue
                val date = today()
                val batch = journal.pending(date) ?: return@enqueue
                if (canTryNetwork() && upload?.invoke(batch) { enabledEpoch === epoch } == true) {
                    journal.acknowledge(batch)
                }
            } finally {
                val next = synchronized(uploadLock) {
                    nextOpportunity.also {
                        nextOpportunity = null
                        uploadQueued = it != null
                    }
                }
                next?.let(::uploadAtOpportunity)
            }
        }
    }

    private fun enqueue(action: () -> Unit) = worker.execute {
        try {
            action()
        } catch (_: IOException) {
            Log.d(TAG, "Usage statistics I/O did not complete")
        } catch (_: JSONException) {
            Log.w(TAG, "Usage statistics journal is not readable")
        }
    }

    companion object {
        private const val TAG = "GeekPlayUsage"
        private val reportingZone = ZoneOffset.ofHours(8)

        fun create(context: Context, build: HeadUnitBuildIdentity, profileId: String?): UsageStatistics {
            val app = context.applicationContext
            val endpoint = BuildConfig.USAGE_STATISTICS_URL.takeIf(String::isNotEmpty)?.let(::URL)
            val journal = UsageJournal(File(app.noBackupFilesDir, "usage-statistics.json")) {
                usageDevice(app, build, profileId)
            }
            val network by lazy { AndroidDefaultInternet(app) }
            return UsageStatistics(
                journal = journal,
                today = { LocalDate.now(reportingZone) },
                worker = Executors.newSingleThreadExecutor { task ->
                    Thread(task, "usage-statistics").apply { isDaemon = true }
                },
                canTryNetwork = { network.hasRoute() },
                observeNetwork = { network.observe(it) },
                upload = endpoint?.let { url -> { batch, allowed -> postUsage(url, batch, allowed) } },
            )
        }
    }
}

private fun ConnectionMethodKind.toUsageMethod(): UsageMethod = when (this) {
    ConnectionMethodKind.USB -> UsageMethod.USB
    ConnectionMethodKind.WIRELESS -> UsageMethod.WIRELESS
}

private fun usageDevice(context: Context, build: HeadUnitBuildIdentity, profileId: String?): UsageDevice {
    val display = (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
        .getDisplay(Display.DEFAULT_DISPLAY)
    @Suppress("DEPRECATION")
    val metrics = DisplayMetrics().also { display?.getRealMetrics(it) }
    return UsageDevice(
        versionCode = BuildConfig.VERSION_CODE,
        androidApi = build.apiLevel,
        profileId = profileId,
        manufacturer = UsageDevice.buildLabel(build.manufacturer),
        brand = UsageDevice.buildLabel(build.brand),
        model = UsageDevice.buildLabel(build.model),
        device = UsageDevice.buildLabel(build.device),
        product = UsageDevice.buildLabel(build.product),
        screenWidth = metrics.widthPixels.takeIf { it in 1..32_768 },
        screenHeight = metrics.heightPixels.takeIf { it in 1..32_768 },
        densityDpi = metrics.densityDpi.takeIf { display != null && it in 1..4_096 },
    )
}

private fun postUsage(endpoint: URL, batch: UsageBatch, allowed: () -> Boolean): Boolean {
    val body = batch.toJson().toString().toByteArray(Charsets.UTF_8)
    if (!allowed()) return false
    val request = endpoint.openConnection() as HttpsURLConnection
    return try {
        request.requestMethod = "POST"
        request.instanceFollowRedirects = false
        request.connectTimeout = 5_000
        request.readTimeout = 5_000
        request.doOutput = true
        request.setRequestProperty("Content-Type", "application/json")
        request.setFixedLengthStreamingMode(body.size)
        if (!allowed()) return false
        request.outputStream.use {
            if (!allowed()) return false
            it.write(body)
        }
        request.responseCode == HTTP_NO_CONTENT
    } finally {
        request.disconnect()
    }
}
