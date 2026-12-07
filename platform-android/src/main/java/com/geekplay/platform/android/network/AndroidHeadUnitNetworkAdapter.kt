package com.geekplay.platform.android.network

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/** A passive signal; callers still check readiness for the network mode they own. */
fun observeHeadUnitWifiState(context: Context, onChange: () -> Unit): Closeable {
    val app = context.applicationContext
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == WifiManager.WIFI_STATE_CHANGED_ACTION) onChange()
        }
    }
    val filter = IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
    } else {
        @Suppress("DEPRECATION")
        app.registerReceiver(receiver, filter)
    }
    return Closeable { app.unregisterReceiver(receiver) }
}

object AndroidHeadUnitNetworkAdapterFactory : HeadUnitNetworkAdapterFactory {
    override fun create(context: Context): HeadUnitNetworkAdapter =
        AndroidHeadUnitNetworkAdapter(context)
}

internal class AndroidHeadUnitNetworkAdapter(
    context: Context,
    private val hasManualHotspot: () -> Boolean = { ManualHotspotManager.hasUsableInterface(context.applicationContext) },
    private val locationEnabled: () -> Boolean = { context.applicationContext.isSystemLocationEnabled() },
) : HeadUnitNetworkAdapter {
    override val label = "Android public network"

    private val appContext = context.applicationContext
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    override fun readiness(mode: HeadUnitNetworkMode): HeadUnitNetworkReadiness {
        if (mode == HeadUnitNetworkMode.MANUAL_HOTSPOT) {
            return if (hasManualHotspot()) HeadUnitNetworkReadiness.READY else HeadUnitNetworkReadiness.MANUAL_HOTSPOT_NOT_READY
        }
        if (mode == HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT &&
            Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.TIRAMISU && !locationEnabled()
        ) return HeadUnitNetworkReadiness.LOCATION_DISABLED
        if (mode != HeadUnitNetworkMode.WIFI_DIRECT) {
            return HeadUnitNetworkReadiness.READY
        }
        val manager = wifiManager ?: return HeadUnitNetworkReadiness.READY
        return if (manager.isWifiEnabled) {
            HeadUnitNetworkReadiness.READY
        } else {
            HeadUnitNetworkReadiness.WIFI_DISABLED
        }
    }

    override fun acquire(
        request: HeadUnitNetworkRequest,
        deadline: HeadUnitNetworkDeadline,
    ): HeadUnitNetworkLease {
        val missingPermissions = AndroidNetworkPermissions.missing(appContext, request.mode)
        if (missingPermissions.isNotEmpty()) {
            throw HeadUnitNetworkException(
                HeadUnitNetworkFailureReason.PERMISSION,
                "Missing network permission: ${missingPermissions.joinToString()}",
            )
        }
        if (request.mode == HeadUnitNetworkMode.WIFI_DIRECT && readiness(request.mode) == HeadUnitNetworkReadiness.WIFI_DISABLED) {
            throw HeadUnitNetworkException(
                HeadUnitNetworkFailureReason.WIFI_DISABLED,
                "Wi-Fi must be enabled before starting Wi-Fi Direct",
            )
        }
        if (request.mode == HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT && readiness(request.mode) == HeadUnitNetworkReadiness.LOCATION_DISABLED) {
            throw HeadUnitNetworkException(
                HeadUnitNetworkFailureReason.LOCATION_DISABLED,
                "System location services must be enabled before starting a local-only hotspot",
            )
        }
        val manager = createManager(request)
        val performanceLock =
            if (request.mode == HeadUnitNetworkMode.WIFI_DIRECT) {
                AndroidWifiPerformanceLock.acquire(wifiManager)
            } else {
                null
            }
        return try {
            val timeoutMillis = deadline.remainingMillis()
            if (timeoutMillis <= 0) {
                throw HeadUnitNetworkException(
                    HeadUnitNetworkFailureReason.TIMED_OUT,
                    "Network acquisition deadline expired before startup",
                )
            }
            val info = manager.start(timeoutMillis)
            AndroidHeadUnitNetworkLease(
                manager = manager,
                endpoint = info.toEndpoint(),
                performanceLock = performanceLock,
            )
        } catch (error: Throwable) {
            runCatching { manager.close() }.exceptionOrNull()?.let(error::addSuppressed)
            runCatching { performanceLock?.close() }.exceptionOrNull()?.let(error::addSuppressed)
            throw error
        }
    }

    private fun createManager(request: HeadUnitNetworkRequest): WirelessHotspotManager =
        when (request.mode) {
            HeadUnitNetworkMode.WIFI_DIRECT -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && request.credentials == null) {
                    throw HeadUnitNetworkException(
                        HeadUnitNetworkFailureReason.CONFIGURATION,
                        "Wi-Fi Direct credentials are required on Android 10 and newer",
                    )
                }
                WifiP2pGroupManager(
                    context = appContext,
                    requestedCredentials = request.credentials,
                )
            }
            HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                    throw HeadUnitNetworkException(
                        HeadUnitNetworkFailureReason.UNSUPPORTED,
                        "LocalOnlyHotspot requires Android 8.0 (API 26) or newer",
                    )
                }
                LocalOnlyHotspotManager(appContext)
            }
            HeadUnitNetworkMode.SYSTEM_HOTSPOT -> throw HeadUnitNetworkException(
                HeadUnitNetworkFailureReason.HOTSPOT_UNAVAILABLE,
                "This head unit does not provide an automatic hotspot",
            )
            HeadUnitNetworkMode.MANUAL_HOTSPOT -> {
                val credentials = requireNotNull(request.credentials)
                ManualHotspotManager(
                    context = appContext,
                    ssid = credentials.ssid,
                    passphrase = credentials.passphrase,
                    band = request.band,
                    channel = request.channel,
                    security = credentials.security,
                )
            }
        }
}

private fun Context.isSystemLocationEnabled(): Boolean {
    val manager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return true
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) manager.isLocationEnabled
    else manager.isProviderEnabled(LocationManager.GPS_PROVIDER) || manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
}

internal object AndroidWifiPerformanceLock {
    private const val TAG = "geekplay-network"
    private const val LOCK_TAG = "geekplay-projection"

    fun acquire(wifiManager: WifiManager?): AutoCloseable? {
        val manager = wifiManager ?: return null
        val mode = wifiPerformanceMode(Build.VERSION.SDK_INT)
        val lock = try {
            manager.createWifiLock(mode, LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (error: RuntimeException) {
            Log.w(TAG, "Wi-Fi performance lock unavailable", error)
            return null
        }
        val released = AtomicBoolean(false)
        return AutoCloseable {
            if (released.compareAndSet(false, true)) {
                lock.release()
            }
        }
    }
}

internal fun wifiPerformanceMode(apiLevel: Int): Int =
    if (apiLevel >= Build.VERSION_CODES.Q) {
        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
    } else {
        @Suppress("DEPRECATION")
        WifiManager.WIFI_MODE_FULL_HIGH_PERF
    }

internal class AndroidHeadUnitNetworkLease(
    private val manager: WirelessHotspotManager,
    override val endpoint: HeadUnitNetworkEndpoint,
    private val performanceLock: AutoCloseable? = null,
) : HeadUnitNetworkLease {
    private var outcome: HeadUnitNetworkRestoreOutcome? = null

    @Synchronized
    override fun isValidForReuse(deadline: HeadUnitNetworkDeadline): Boolean =
        outcome == null && deadline.remainingMillis() > 0 && when (manager) {
            is WifiP2pGroupManager -> manager.matchesLiveGroup(endpoint, deadline)
            is LocalOnlyHotspotManager -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) manager.matchesLiveHotspot(endpoint) else false
            is ManualHotspotManager -> manager.matchesLiveHotspot(endpoint)
            else -> false
        }

    @Synchronized
    override fun hasConnectedPeer(deadline: HeadUnitNetworkDeadline): Boolean =
        outcome == null && manager.hasConnectedPeer(deadline)

    @Synchronized
    override fun close(): HeadUnitNetworkRestoreOutcome {
        outcome?.let { return it }
        val failures = mutableListOf<HeadUnitNetworkRestoreFailure>()
        try {
            manager.close()
        } catch (error: Throwable) {
            failures += HeadUnitNetworkRestoreFailure(
                resource = HeadUnitNetworkResource.NETWORK_BACKEND,
                detail = error.message ?: error.javaClass.simpleName,
            )
        }
        try {
            performanceLock?.close()
        } catch (error: Throwable) {
            failures += HeadUnitNetworkRestoreFailure(
                resource = HeadUnitNetworkResource.NETWORK_PERFORMANCE,
                detail = error.message ?: error.javaClass.simpleName,
            )
        }
        return HeadUnitNetworkRestoreOutcome(
            releasedResources =
                buildSet {
                    if (failures.none {
                            it.resource == HeadUnitNetworkResource.NETWORK_BACKEND
                        }
                    ) {
                        add(HeadUnitNetworkResource.NETWORK_BACKEND)
                    }
                    if (
                        performanceLock != null &&
                        failures.none {
                            it.resource == HeadUnitNetworkResource.NETWORK_PERFORMANCE
                        }
                    ) {
                        add(HeadUnitNetworkResource.NETWORK_PERFORMANCE)
                    }
                },
            failures = failures,
        ).also { outcome = it }
    }
}

private fun WirelessHotspotInfo.toEndpoint(): HeadUnitNetworkEndpoint =
    HeadUnitNetworkEndpoint(
        credentials = HeadUnitWifiCredentials(
            ssid = ssid,
            passphrase = passphrase,
            security = security,
        ),
        channel = channel,
        frequencyMHz = frequencyMHz,
        bssid = bssid,
        interfaceName = interfaceName,
        hostAddress = hostAddress,
        bandLabel = bandLabel,
        backend = backend,
        peerDeviceName = peerDeviceName,
    )
