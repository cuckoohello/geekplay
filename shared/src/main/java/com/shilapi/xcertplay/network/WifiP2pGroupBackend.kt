package com.shilapi.xcertplay.network

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.provider.Settings
import com.shilapi.xcertplay.transport.Iap2WirelessSecurity
import java.io.IOException
import java.net.NetworkInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Wi-Fi Direct group owner backend that works on Android 5.1 (GE13).
 *
 * Calls the single-argument [WifiP2pManager.createGroup] so the framework reuses the same
 * persistent group (SSID/passphrase) across restarts. The head unit stores the group in
 * wpa_supplicant.conf keyed on the device address, so callers that avoid
 * [WifiP2pManager.deletePersistentGroup] see identical credentials on every call.
 *
 * GE13 firmware verification (see analysis/reference):
 * - WifiP2pServiceImpl.CREATE_GROUP handler in InactiveState calls
 *   `mGroups.getNetworkId(mThisDevice.deviceAddress)`; when the netId is non-null the daemon
 *   restores the previous group via `p2pGroupAdd(netId)` rather than requesting a new one.
 * - WifiP2pServiceImpl permission guards require only ACCESS_WIFI_STATE and CHANGE_WIFI_STATE,
 *   both normal-protection permissions that this app already holds.
 */
class WifiP2pGroupBackend(context: Context) : WirelessHotspotManager {
    private val appContext = context.applicationContext
    private val p2pManager = appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        ?: throw WirelessNetworkException(WirelessNetworkBlocker.UNSUPPORTED, "Wi-Fi P2P service is unavailable")
    private val legacySoftAp = WifiApConfigurationLookup(appContext)
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null
    private var restoreLegacySoftApOnClose = false
    private val lock = Any()
    @Volatile private var closed = false

    @Synchronized
    @SuppressLint("MissingPermission")
    override fun start(timeoutMillis: Long): WirelessHotspotInfo {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        requireRuntimePermission()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val legacySoftApEnabled = legacySoftAp.isEnabled()
        if (legacySoftApEnabled) restoreLegacySoftApOnClose = true
        prepareWifiP2pRadio(
            legacySoftApEnabled = legacySoftApEnabled,
            remainingTimeoutMillis = { remaining(deadline) },
            disableLegacySoftAp = legacySoftAp::ensureDisabled,
            enableWifi = ::ensureWifiEnabled,
        )
        synchronized(lock) {
            check(!closed) { "WifiP2pGroupBackend is closed" }
            channel = p2pManager.initialize(appContext, appContext.mainLooper, null)
                ?: throw WirelessNetworkException(WirelessNetworkBlocker.UNSUPPORTED, "Wi-Fi P2P initialize returned null")
        }
        val channel = channel!!

        var lastReason: Int? = null
        var attempt = 0
        while (attempt < CREATE_GROUP_MAX_ATTEMPTS && remaining(deadline) > 0) {
            attempt += 1
            val code = requestCreateGroup(channel, remaining(deadline))
            if (code == SUCCESS_CODE) {
                lastReason = null
                break
            }
            lastReason = code
            if (code != BUSY_REASON) break
            // BUSY typically means an earlier group/client state is still lingering. Force a
            // removeGroup and retry; framework rejects concurrent createGroup calls otherwise.
            awaitRemoveGroup(channel, remaining(deadline))
        }
        if (lastReason != null) {
            if (lastReason == P2P_UNSUPPORTED_REASON) {
                throw WirelessNetworkException(WirelessNetworkBlocker.UNSUPPORTED, "Wi-Fi Direct is unsupported")
            }
            throw IOException(
                "Wi-Fi P2P createGroup failed with ${describeReason(lastReason)}. " +
                    diagnostics(),
            )
        }

        val groupHolder = AtomicReference<WifiP2pGroup?>(null)
        val groupLatch = CountDownLatch(1)
        val filter = IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        val listener = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION) return
                val group = intent.getParcelableExtra<WifiP2pGroup>(WifiP2pManager.EXTRA_WIFI_P2P_GROUP)
                if (group != null && group.isGroupOwner && !group.networkName.isNullOrBlank()) {
                    groupHolder.set(group)
                    groupLatch.countDown()
                }
            }
        }
        synchronized(lock) { receiver = listener }
        appContext.registerReceiver(listener, filter)

        // The broadcast usually fires before we register, so pull the current state too.
        p2pManager.requestGroupInfo(channel) { fresh ->
            if (fresh != null && fresh.isGroupOwner && !fresh.networkName.isNullOrBlank()) {
                groupHolder.compareAndSet(null, fresh)
                groupLatch.countDown()
            }
        }

        if (!groupLatch.await(remaining(deadline), TimeUnit.MILLISECONDS)) {
            throw IOException("Wi-Fi P2P group owner details did not arrive before the deadline")
        }
        val group = groupHolder.get()
            ?: throw IOException("Wi-Fi P2P reported no group owner details")
        return toInfo(group)
    }

    @SuppressLint("MissingPermission")
    fun hasConnectedClient(timeoutMillis: Long): Boolean {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val activeChannel = synchronized(lock) {
            if (closed) null else channel
        } ?: return false
        val result = AtomicBoolean(false)
        val completed = CountDownLatch(1)
        return try {
            p2pManager.requestGroupInfo(activeChannel) { group ->
                result.set(
                    group != null &&
                        group.isGroupOwner &&
                        group.clientList.isNotEmpty(),
                )
                completed.countDown()
            }
            completed.await(timeoutMillis, TimeUnit.MILLISECONDS) && result.get()
        } catch (_: SecurityException) {
            false
        }
    }

    @Synchronized
    override fun close() {
        var failure: Throwable? = null
        synchronized(lock) {
            closed = true
            receiver?.let { appContext.unregisterReceiver(it) }
            receiver = null
            try {
                channel?.let { current ->
                    val removed = CountDownLatch(1)
                    val success = java.util.concurrent.atomic.AtomicBoolean(false)
                    p2pManager.removeGroup(current, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() { success.set(true); removed.countDown() }
                        override fun onFailure(reason: Int) {
                            // ERROR can also mean no group exists (e.g. createGroup was rejected).
                            try {
                                p2pManager.requestGroupInfo(current) { group ->
                                    success.set(group == null)
                                    removed.countDown()
                                }
                            } catch (_: SecurityException) {
                                removed.countDown()
                            }
                        }
                    })
                    if (
                        !removed.await(REMOVE_GROUP_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS) ||
                        !success.get()
                    ) {
                        throw IOException("Wi-Fi P2P group removal was not confirmed")
                    }
                }
            } catch (error: Throwable) {
                failure = error
            } finally {
                channel = null
            }
        }
        try {
            restoreLegacySoftAp()
        } catch (error: Throwable) {
            failure?.addSuppressed(error) ?: run { failure = error }
        }
        failure?.let { throw it }
    }

    private fun toInfo(group: WifiP2pGroup): WirelessHotspotInfo {
        val ssid = group.networkName.trim().removeSurrounding("\"")
        val passphrase = group.passphrase.orEmpty().trim().removeSurrounding("\"")
        val interfaceName = group.getInterface()
        val hostAddress = interfaceName?.let { firstIpv4Address(it) }
        val frequencyMHz = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { group.frequency.takeIf { it > 0 } }.getOrNull()
        } else {
            null
        }
        val channel = frequencyMHz?.let { wifiFrequencyMhzToChannel(it) } ?: 0
        val security = if (passphrase.isEmpty()) Iap2WirelessSecurity.NONE else Iap2WirelessSecurity.WPA_WPA2
        return WirelessHotspotInfo(
            ssid = ssid,
            passphrase = passphrase,
            security = security,
            channel = channel,
            frequencyMHz = frequencyMHz,
            bssid = group.owner?.deviceAddress,
            interfaceName = interfaceName,
            hostAddress = hostAddress,
            bandLabel = if (frequencyMHz != null && frequencyMHz >= 5000) "5 GHz" else "2.4 GHz",
            backend = WirelessHotspotBackend.WIFI_P2P,
            peerDeviceName = advertisedDeviceName(group.owner?.deviceName),
        )
    }

    private fun advertisedDeviceName(ownerDeviceName: String?): String? {
        if (!ownerDeviceName.isNullOrBlank()) return ownerDeviceName
        val persistedDeviceName = Settings.Global.getString(
            appContext.contentResolver,
            WIFI_P2P_DEVICE_NAME_SETTING,
        )
        val androidId = if (persistedDeviceName == null) {
            Settings.Secure.getString(
                appContext.contentResolver,
                Settings.Secure.ANDROID_ID,
            )
        } else {
            null
        }
        return resolveWifiP2pAdvertisedDeviceName(
            ownerDeviceName = ownerDeviceName,
            persistedDeviceName = persistedDeviceName,
            androidId = androidId,
        )
    }

    private fun firstIpv4Address(interfaceName: String): java.net.InetAddress? = runCatching {
        val nif = NetworkInterface.getByName(interfaceName) ?: return null
        nif.inetAddresses.toList().firstOrNull { addr ->
            !addr.isLoopbackAddress && addr is java.net.Inet4Address
        }
    }.getOrNull()

    private fun requireRuntimePermission() {
        if (WirelessNetworkPermissions.missing(
                appContext, com.shilapi.xcertplay.orchestration.WirelessHotspotMode.WIFI_P2P,
            ).isNotEmpty()) {
            throw WirelessNetworkException(WirelessNetworkBlocker.PERMISSION, "Wi-Fi Direct permission is required")
        }
    }

    @Suppress("DEPRECATION")
    private fun ensureWifiEnabled(timeoutMillis: Long) {
        val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE)
            as? android.net.wifi.WifiManager
            ?: throw WirelessNetworkException(WirelessNetworkBlocker.UNSUPPORTED, "Wi-Fi service is unavailable")
        if (wifiManager.isWifiEnabled) return
        // setWifiEnabled is a no-op on Android Q+ for regular apps, but GE13 (Android 5.1) still
        // honors it with only CHANGE_WIFI_STATE (normal-protection). The framework needs Wi-Fi
        // driver up before wpa_supplicant can advertise p2p0; without this every createGroup
        // returns BUSY.
        val requested = runCatching { wifiManager.setWifiEnabled(true) }.getOrDefault(false)
        if (!requested) {
            throw WirelessNetworkException(
                WirelessNetworkBlocker.WIFI_DISABLED,
                "Wi-Fi is disabled and could not be enabled automatically. " +
                    "Please turn on Wi-Fi to start Wi-Fi Direct.",
            )
        }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!wifiManager.isWifiEnabled && remaining(deadline) > 0) {
            Thread.sleep(WIFI_ENABLE_POLL_MILLIS)
        }
        if (!wifiManager.isWifiEnabled) {
            if (wifiManager.wifiState == android.net.wifi.WifiManager.WIFI_STATE_DISABLED) {
                throw WirelessNetworkException(WirelessNetworkBlocker.WIFI_DISABLED, "Wi-Fi remains disabled")
            }
            throw IOException("Wi-Fi did not reach the enabled state within ${timeoutMillis}ms")
        }
    }

    @Suppress("DEPRECATION")
    private fun restoreLegacySoftAp() {
        if (!restoreLegacySoftApOnClose) return
        val deadline =
            System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RADIO_RESTORE_TIMEOUT_MILLIS)
        restoreWifiP2pRadio(
            restoreLegacySoftAp = true,
            disableWifi = {
                val timeout = remaining(deadline)
                if (timeout <= 0) {
                    false
                } else {
                    ensureWifiDisabled(timeout)
                }
            },
            enableLegacySoftAp = {
                val timeout = remaining(deadline)
                timeout > 0 && legacySoftAp.ensureEnabled(timeout)
            },
        )
        restoreLegacySoftApOnClose = false
    }

    @Suppress("DEPRECATION")
    private fun ensureWifiDisabled(timeoutMillis: Long): Boolean {
        val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE)
            as? android.net.wifi.WifiManager ?: return false
        if (!wifiManager.isWifiEnabled) return true
        if (!runCatching { wifiManager.setWifiEnabled(false) }.getOrDefault(false)) return false
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (wifiManager.isWifiEnabled && remaining(deadline) > 0) {
            Thread.sleep(WIFI_ENABLE_POLL_MILLIS)
        }
        return !wifiManager.isWifiEnabled
    }

    @SuppressLint("MissingPermission")
    private fun requestCreateGroup(
        channel: WifiP2pManager.Channel,
        timeoutMillis: Long,
    ): Int? {
        if (timeoutMillis <= 0) return null
        val result = AtomicReference<Int?>(null)
        val latch = CountDownLatch(1)
        p2pManager.createGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                result.set(SUCCESS_CODE)
                latch.countDown()
            }
            override fun onFailure(reason: Int) {
                result.set(reason)
                latch.countDown()
            }
        })
        return if (latch.await(timeoutMillis, TimeUnit.MILLISECONDS)) result.get() else null
    }

    @SuppressLint("MissingPermission")
    private fun awaitRemoveGroup(
        channel: WifiP2pManager.Channel,
        timeoutMillis: Long,
    ) {
        if (timeoutMillis <= 0) return
        val latch = CountDownLatch(1)
        p2pManager.removeGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { latch.countDown() }
            override fun onFailure(reason: Int) { latch.countDown() }
        })
        latch.await(timeoutMillis.coerceAtMost(REMOVE_GROUP_TIMEOUT_MILLIS), TimeUnit.MILLISECONDS)
    }

    private fun describeReason(reason: Int): String = when (reason) {
        BUSY_REASON -> "reason=BUSY(2)"
        P2P_UNSUPPORTED_REASON -> "reason=P2P_UNSUPPORTED(1)"
        NO_SERVICE_REQUESTS_REASON -> "reason=NO_SERVICE_REQUESTS(3)"
        ERROR_REASON -> "reason=ERROR(0)"
        else -> "reason=$reason"
    }

    private fun diagnostics(): String {
        val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE)
            as? android.net.wifi.WifiManager
        val wifiEnabled = runCatching { wifiManager?.isWifiEnabled }.getOrNull()
        val connectionInfo = runCatching { wifiManager?.connectionInfo }.getOrNull()
        val stationSsid = connectionInfo?.ssid?.removeSurrounding("\"")
            ?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
        val stationConnected = connectionInfo != null &&
            connectionInfo.networkId != -1 &&
            !stationSsid.isNullOrBlank()
        return "wifiEnabled=$wifiEnabled stationConnected=$stationConnected " +
            "stationBand=${stationBand(connectionInfo)}"
    }

    private fun stationBand(info: android.net.wifi.WifiInfo?): String {
        val freq = info?.frequency ?: return "unknown"
        return when {
            freq <= 0 -> "unknown"
            freq >= 5000 -> "5GHz(${freq}MHz)"
            else -> "2.4GHz(${freq}MHz)"
        }
    }

    private companion object {
        const val SUCCESS_CODE = -1
        const val ERROR_REASON = 0
        const val P2P_UNSUPPORTED_REASON = 1
        const val BUSY_REASON = 2
        const val NO_SERVICE_REQUESTS_REASON = 3
        const val CREATE_GROUP_MAX_ATTEMPTS = 2
        const val REMOVE_GROUP_TIMEOUT_MILLIS = 3_000L
        const val RADIO_RESTORE_TIMEOUT_MILLIS = 15_000L
        const val WIFI_ENABLE_POLL_MILLIS = 200L
        const val WIFI_P2P_DEVICE_NAME_SETTING = "wifi_p2p_device_name"
        fun remaining(deadlineNanos: Long): Long {
            val remaining = deadlineNanos - System.nanoTime()
            if (remaining <= 0) return 0
            return TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1)
        }
    }
}

internal fun resolveWifiP2pAdvertisedDeviceName(
    ownerDeviceName: String?,
    persistedDeviceName: String?,
    androidId: String?,
): String? {
    ownerDeviceName?.takeIf(String::isNotBlank)?.let { return it }
    if (persistedDeviceName != null) {
        return persistedDeviceName.takeIf(String::isNotBlank)
    }
    return androidId
        ?.takeIf(String::isNotBlank)
        ?.let { "Android_${it.take(4)}" }
}

internal fun prepareWifiP2pRadio(
    legacySoftApEnabled: Boolean,
    remainingTimeoutMillis: () -> Long,
    disableLegacySoftAp: (Long) -> Boolean,
    enableWifi: (Long) -> Unit,
) {
    if (legacySoftApEnabled) {
        val timeoutMillis = remainingTimeoutMillis()
        if (timeoutMillis <= 0 || !disableLegacySoftAp(timeoutMillis)) {
            throw WirelessNetworkException(
                WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE,
                "GKUI SoftAP could not be disabled before Wi-Fi Direct startup",
            )
        }
    }
    val timeoutMillis = remainingTimeoutMillis()
    if (timeoutMillis <= 0) {
        throw IOException("Wi-Fi Direct radio preparation exceeded its deadline")
    }
    enableWifi(timeoutMillis)
}

internal fun restoreWifiP2pRadio(
    restoreLegacySoftAp: Boolean,
    disableWifi: () -> Boolean,
    enableLegacySoftAp: () -> Boolean,
) {
    if (!restoreLegacySoftAp) return
    if (!disableWifi()) {
        throw IOException("Wi-Fi station mode could not be disabled after Wi-Fi Direct")
    }
    if (!enableLegacySoftAp()) {
        throw IOException("GKUI SoftAP could not be restored after Wi-Fi Direct")
    }
}
