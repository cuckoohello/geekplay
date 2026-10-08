package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.system.E01GocFirmwareManager

/** Process-local request ownership. All mutations and wakeups run on the main looper. */
internal object CarPlayBackgroundSession {
    @Volatile var active = false
    @Volatile var projectionForeground = false
    @Volatile var request: HostConnectionRequest? = null
        private set
    @Volatile var cleaning = false
        private set
    private var owner: Any? = null
    private var stopAction: ((() -> Unit) -> Unit)? = null
    private var changed: (() -> Unit)? = null
    private var controller: CarPlayController? = null
    private var sink: AndroidMediaSink? = null
    private val main = Handler(Looper.getMainLooper())
    private val cleanupWaiters = mutableListOf<() -> Unit>()
    private var receiver: BroadcastReceiver? = null
    private var preferenceListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var observationContext: Context? = null
    private val cancelledDevices = mutableSetOf<String>()
    private val retry = Runnable { changed?.invoke() }

    @Synchronized fun isOwner(candidate: Any): Boolean = owner === candidate
    fun hasSession(): Boolean = request != null
    fun acceptsResume(id: String?): Boolean = id == null || request?.id == id
    @Synchronized fun automaticSuppressed(address: String): Boolean = address.uppercase() in cancelledDevices
    @Synchronized fun disconnected(addresses: Set<String>) { cancelledDevices.removeAll(addresses.map { it.uppercase() }.toSet()) }
    @Synchronized fun suppressedDevices(): Set<String> = cancelledDevices.toSet()

    fun claim(
        context: Context,
        candidate: Any,
        initial: () -> HostConnectionRequest,
        onChanged: () -> Unit,
        stop: (() -> Unit) -> Unit,
    ): HostConnectionRequest {
        val current = request ?: initial().also {
            request = it
            synchronized(this) { cancelledDevices.remove(it.targetAddress.uppercase()) }
        }
        owner = candidate
        changed = onChanged
        stopAction = stop
        observe(context.applicationContext)
        return current
    }

    data class Snapshot(
        val controller: CarPlayController?,
        val sink: AndroidMediaSink?,
        val width: Int,
        val height: Int,
        val launchMode: CarPlayLaunchMode,
    )

    fun snapshot(): Snapshot? = request?.let {
        Snapshot(controller, sink, it.width, it.height, it.launchMode)
    }

    fun store(
        controller: CarPlayController,
        sink: AndroidMediaSink,
        width: Int,
        height: Int,
        launchMode: CarPlayLaunchMode,
        owner: Any,
        stop: (() -> Unit) -> Unit,
    ) {
        check(!cleaning) { "Previous connection cleanup is incomplete" }
        check(this.controller == null || this.controller === controller)
        this.controller = controller
        this.sink = sink
        this.owner = owner
        this.stopAction = stop
        request?.let { it.width = width; it.height = height; it.launchMode = launchMode }
    }

    fun scheduleRetry() {
        main.removeCallbacks(retry)
        val deadline = request?.retryAt ?: return
        if (deadline > 0) main.postDelayed(retry, (deadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0))
    }

    fun cancelRetry() { main.removeCallbacks(retry); request?.retryAt = 0 }

    /** The cleanup ticket survives cancellation and owner replacement. */
    fun releaseResources(completion: () -> Unit = {}) {
        if (cleaning) { cleanupWaiters.add(completion); return }
        val oldController = controller
        val oldSink = sink
        controller = null
        sink = null
        active = false
        if (oldController == null && oldSink == null) { completion(); return }
        cleaning = true
        cleanupWaiters.add(completion)
        Thread({
            try {
                oldController?.close()
                while (oldController != null && !oldController.awaitClosed(4_000)) {
                    Log.w("geekplay-cleanup", "Previous controller cleanup is not yet confirmed")
                }
                oldSink?.close()
                main.post {
                    cleaning = false
                    val callbacks = cleanupWaiters.toList()
                    cleanupWaiters.clear()
                    callbacks.forEach { it() }
                    changed?.invoke()
                }
            } catch (error: Exception) {
                Log.e("geekplay-cleanup", "Resource cleanup failed; new connections remain blocked", error)
            }
        }, "geekplay-request-cleanup").apply { isDaemon = true; start() }
    }

    fun cancel(context: Context, completion: () -> Unit = {}) {
        request?.let {
            it.generation++
            synchronized(this) { cancelledDevices.add(it.targetAddress.uppercase()) }
        }
        cancelRetry()
        request = null
        owner = null
        stopAction = null
        changed = null
        projectionForeground = false
        stopObserving()
        releaseResources {
            if (!hasSession() && !CarLifeBackgroundSession.hasSession()) {
                context.applicationContext.stopService(
                    Intent(context, GeekPlaySessionService::class.java),
                )
            }
            completion()
        }
    }

    fun stop(context: Context, completion: () -> Unit = {}) {
        val stoppedRequest = request
        main.post {
            if (request !== stoppedRequest) { completion(); return@post }
            val stop = stopAction
            val finished = {
                E01GocFirmwareManager.requestTemporaryStop(context.applicationContext)
                completion()
            }
            if (stop != null) stop(finished) else releaseResources(finished)
        }
    }

    fun wake() { main.post { changed?.invoke() } }

    private fun observe(context: Context) {
        if (observationContext != null) return
        observationContext = context
        receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { wake() }
        }.also {
            val filter = IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION).apply {
                addAction(ConnectivityManager.CONNECTIVITY_ACTION)
                addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED)
            }
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(it, filter, Context.RECEIVER_NOT_EXPORTED)
            else context.registerReceiver(it, filter)
        }
        preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key in CONFIG_KEYS) {
                request?.configRevision = (request?.configRevision ?: 0) + 1
                wake()
            }
        }.also { context.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(it) }
    }

    private fun stopObserving() {
        val context = observationContext ?: return
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        preferenceListener?.let {
            context.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(it)
        }
        receiver = null
        preferenceListener = null
        observationContext = null
    }

    private val CONFIG_KEYS = setOf(
        "projection_protocol_mode", "wired_enabled", "wireless_enabled",
        "wireless_projection_mode",
        "wireless_bluetooth_address", "wireless_hotspot_mode",
        "manual_hotspot_ssid", "manual_hotspot_passphrase", "manual_hotspot_band",
        "manual_hotspot_channel", "manual_hotspot_security",
    )
}
