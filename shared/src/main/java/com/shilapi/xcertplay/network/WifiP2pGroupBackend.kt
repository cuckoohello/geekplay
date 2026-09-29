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
import com.shilapi.xcertplay.transport.Iap2WirelessSecurity
import java.io.IOException
import java.net.NetworkInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
        ?: throw IOException("Wi-Fi P2P service is unavailable")
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null
    private val lock = Any()
    @Volatile private var closed = false

    @SuppressLint("MissingPermission")
    override fun start(timeoutMillis: Long): WirelessHotspotInfo {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        requireRuntimePermission()
        synchronized(lock) {
            check(!closed) { "WifiP2pGroupBackend is closed" }
            channel = p2pManager.initialize(appContext, appContext.mainLooper, null)
                ?: throw IOException("Wi-Fi P2P initialize returned null; disabled by policy or hardware")
        }
        val channel = channel!!

        val actionResult = AtomicReference<Int?>(null)
        val actionLatch = CountDownLatch(1)
        p2pManager.createGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                actionResult.set(SUCCESS_CODE)
                actionLatch.countDown()
            }
            override fun onFailure(reason: Int) {
                actionResult.set(reason)
                actionLatch.countDown()
            }
        })
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        if (!actionLatch.await(remaining(deadline), TimeUnit.MILLISECONDS)) {
            throw IOException("Wi-Fi P2P createGroup timed out before ActionListener responded")
        }
        val code = actionResult.get()
        if (code != SUCCESS_CODE) {
            throw IOException("Wi-Fi P2P createGroup failed with reason=$code")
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

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            receiver?.let { runCatching { appContext.unregisterReceiver(it) } }
            receiver = null
            channel?.let { runCatching { p2pManager.removeGroup(it, null) } }
            channel = null
        }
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
        )
    }

    private fun firstIpv4Address(interfaceName: String): java.net.InetAddress? = runCatching {
        val nif = NetworkInterface.getByName(interfaceName) ?: return null
        nif.inetAddresses.toList().firstOrNull { addr ->
            !addr.isLoopbackAddress && addr is java.net.Inet4Address
        }
    }.getOrNull()

    private fun requireRuntimePermission() {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            appContext.checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException("Nearby Wi-Fi devices permission is required")
        }
    }

    private companion object {
        const val SUCCESS_CODE = -1
        fun remaining(deadlineNanos: Long): Long {
            val remaining = deadlineNanos - System.nanoTime()
            if (remaining <= 0) return 0
            return TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1)
        }
    }
}
