package com.geekplay.platform.android.network

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.HandlerThread
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.annotation.RequiresApi
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.net.UnknownHostException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Creates a temporary 5 GHz Wi-Fi Direct group owner that can also be joined by clients using ordinary AP credentials.
 *
 * The group is deliberately not persistent. [close] removes it and releases the callback thread.
 */
@SuppressLint("MissingPermission")
internal class WifiP2pGroupManager(
    context: Context,
    private val requestedCredentials: HeadUnitWifiCredentials? = null,
) : WirelessHotspotManager {
    private val appContext = context.applicationContext
    private val p2pManager = (appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager)
        ?: throw IllegalStateException("WifiP2pManager is unavailable")
    private val stateLock = Object()

    private var channel: WifiP2pManager.Channel? = null
    private var callbackThread: HandlerThread? = null
    private var created = false
    private var closed = false
    private var startAttempt: StartAttempt? = null

    override fun start(timeoutMillis: Long): WirelessHotspotInfo {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "WifiP2pGroupManager.start must not run on the main thread"
        }
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }

        val attempt = StartAttempt()
        synchronized(stateLock) {
            check(!closed) { "WifiP2pGroupManager is closed" }
            check(startAttempt == null && !created) {
                "A Wi-Fi P2P group is already starting or active"
            }
            startAttempt = attempt
        }

        val thread = HandlerThread("geekplay-wifi-p2p").apply { start() }
        attempt.thread = thread
        val deadlineNanos = deadlineAfter(timeoutMillis)
        val credentials = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            requireNotNull(requestedCredentials) {
                "Wi-Fi P2P credentials are required on Android 10 (API 29) and newer"
            }
        } else {
            null
        }

        try {
            val p2pChannel = p2pManager.initialize(
                appContext,
                thread.looper,
                createChannelListener(attempt),
            )
            attempt.channel = p2pChannel
            synchronized(stateLock) {
                ensureStartActiveLocked(attempt)
                channel = p2pChannel
                callbackThread = thread
            }

            ensureStartActive(attempt)
            val existingGroup = requestGroupInfo(
                attempt = attempt,
                channel = p2pChannel,
                timeoutNanos = minOf(
                    remainingNanos(deadlineNanos),
                    REQUEST_POLL_NANOS,
                ),
            )
            val existingGroupDecision =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    configuredWifiP2pGroupDecision(
                        groupExists = existingGroup != null,
                        isGroupOwner = existingGroup?.isGroupOwner == true,
                        networkName = existingGroup?.networkName,
                        passphrase = existingGroup?.passphrase,
                        frequencyMHz = existingGroup?.frequency ?: 0,
                        requestedCredentials = checkNotNull(credentials),
                    )
                } else if (
                    shouldReuseSystemManagedWifiP2pGroup(
                        apiLevel = Build.VERSION.SDK_INT,
                        groupExists = existingGroup != null,
                        isGroupOwner = existingGroup?.isGroupOwner == true,
                    )
                ) {
                    ExistingWifiP2pGroupDecision.REUSE
                } else if (existingGroup != null) {
                    ExistingWifiP2pGroupDecision.CONFLICT
                } else {
                    ExistingWifiP2pGroupDecision.CREATE
                }
            when (existingGroupDecision) {
                ExistingWifiP2pGroupDecision.REPLACE -> {
                    removeGroupBlocking(p2pChannel)
                    awaitGroupRemoved(
                        attempt = attempt,
                        channel = p2pChannel,
                        deadlineNanos = deadlineNanos,
                    )
                }
                ExistingWifiP2pGroupDecision.CONFLICT ->
                    throw IOException("Wi-Fi P2P is already in use by another group")
                ExistingWifiP2pGroupDecision.CREATE,
                ExistingWifiP2pGroupDecision.REUSE,
                -> Unit
            }
            val reuseExistingGroup =
                existingGroupDecision == ExistingWifiP2pGroupDecision.REUSE
            if (reuseExistingGroup) {
                synchronized(stateLock) {
                    ensureStartActiveLocked(attempt)
                    attempt.createSucceeded = true
                    created = true
                }
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    createGroupWithRequestedCredentials(
                        channel = p2pChannel,
                        credentials = checkNotNull(credentials),
                        listener = createActionListener(attempt),
                    )
                } else {
                    p2pManager.createGroup(p2pChannel, createActionListener(attempt))
                }
                awaitGroupCreated(attempt, deadlineNanos, timeoutMillis)
            }

            val group = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                awaitUsableConfiguredGroup(
                    attempt = attempt,
                    channel = p2pChannel,
                    credentials = checkNotNull(credentials),
                    deadlineNanos = deadlineNanos,
                    timeoutMillis = timeoutMillis,
                )
            } else {
                awaitUsableSystemManagedGroup(
                    attempt = attempt,
                    channel = p2pChannel,
                    deadlineNanos = deadlineNanos,
                    timeoutMillis = timeoutMillis,
                )
            }
            synchronized(stateLock) {
                ensureStartActiveLocked(attempt)
                created = true
                startAttempt = null
            }
            return group
        } catch (failure: Exception) {
            cleanupFailedStart(attempt)
            throw failure
        }
    }

    /** Recheck the same owned group without mutating radio state or creating another manager. */
    fun matchesLiveGroup(
        endpoint: HeadUnitNetworkEndpoint,
        deadline: HeadUnitNetworkDeadline,
    ): Boolean {
        check(Looper.myLooper() != Looper.getMainLooper())
        val activeChannel = synchronized(stateLock) {
            if (closed || !created || startAttempt != null) return false
            channel ?: return false
        }
        val result = AtomicReference<WifiP2pGroup?>()
        val ready = CountDownLatch(1)
        p2pManager.requestGroupInfo(activeChannel) {
            result.set(it)
            ready.countDown()
        }
        val remaining = deadline.remainingMillis().coerceAtMost(500)
        if (remaining == 0L || !ready.await(remaining, TimeUnit.MILLISECONDS)) return false
        val group = result.get() ?: return false
        val interfaceName = endpoint.interfaceName ?: return false
        if (!group.isGroupOwner ||
            group.networkName != endpoint.credentials.ssid ||
            group.getInterface() != interfaceName ||
            group.passphrase != endpoint.credentials.passphrase
        ) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            group.frequency != endpoint.frequencyMHz
        ) return false
        val currentAddress = interfaceAddress(interfaceName) ?: return false
        return currentAddress == endpoint.hostAddress &&
            synchronized(stateLock) { !closed && channel === activeChannel }
    }

    /** Recheck the owned group and report only a live associated P2P client. */
    override fun hasConnectedPeer(deadline: HeadUnitNetworkDeadline): Boolean {
        check(Looper.myLooper() != Looper.getMainLooper())
        val activeChannel = synchronized(stateLock) {
            if (closed || !created || startAttempt != null) return false
            channel ?: return false
        }
        val result = AtomicReference<WifiP2pGroup?>()
        val ready = CountDownLatch(1)
        p2pManager.requestGroupInfo(activeChannel) {
            result.set(it)
            ready.countDown()
        }
        val remaining = deadline.remainingMillis().coerceAtMost(PEER_QUERY_TIMEOUT_MILLIS)
        if (remaining == 0L || !ready.await(remaining, TimeUnit.MILLISECONDS)) return false
        val group = result.get() ?: return false
        return group.isGroupOwner &&
            group.clientList.isNotEmpty() &&
            synchronized(stateLock) { !closed && channel === activeChannel }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun createGroupWithRequestedCredentials(
        channel: WifiP2pManager.Channel,
        credentials: HeadUnitWifiCredentials,
        listener: WifiP2pManager.ActionListener,
    ) {
        val config = WifiP2pConfig.Builder()
            .setNetworkName(credentials.ssid)
            .setPassphrase(credentials.passphrase)
            .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            config.groupOwnerIntent = WifiP2pConfig.GROUP_OWNER_INTENT_MAX
        }
        p2pManager.createGroup(channel, config, listener)
    }

    override fun close() {
        val attempt: StartAttempt?
        val activeChannel: WifiP2pManager.Channel?
        val activeThread: HandlerThread?
        val removeGroup: Boolean
        synchronized(stateLock) {
            if (closed) return
            closed = true
            attempt = startAttempt
            attempt?.stopped = true
            stateLock.notifyAll()
            activeChannel = channel ?: attempt?.channel
            activeThread = callbackThread ?: attempt?.thread
            removeGroup = created || attempt?.createSucceeded == true
            channel = null
            callbackThread = null
            startAttempt = null
        }

        try {
            if (removeGroup) {
                removeOwnedGroup(activeChannel ?: throw IOException("Wi-Fi P2P channel is unavailable during release"))
            }
        } finally {
            activeChannel?.let(::closeChannel)
            activeThread?.quitSafely()
        }
    }

    private fun removeOwnedGroup(channel: WifiP2pManager.Channel) {
        try {
            removeGroupBlocking(channel, duringCleanup = true)
        } catch (failure: IOException) {
            val group = AtomicReference<WifiP2pGroup?>()
            val ready = CountDownLatch(1)
            val replied = try {
                p2pManager.requestGroupInfo(channel) {
                    group.set(it)
                    ready.countDown()
                }
                awaitCleanup(ready, REQUEST_POLL_NANOS)
            } catch (queryFailure: Exception) {
                failure.addSuppressed(queryFailure)
                throw IOException("${failure.message}; group state could not be checked", failure)
            }
            // An explicit empty reply is evidence of release. A missing callback is not.
            if (replied && group.get() == null) return
            val state = if (replied) "a group is still present" else "group query timed out"
            throw IOException("${failure.message}; $state", failure)
        }
    }

    private fun createChannelListener(
        attempt: StartAttempt,
    ): WifiP2pManager.ChannelListener = object : WifiP2pManager.ChannelListener {
        override fun onChannelDisconnected() {
            failAttempt(attempt, IOException("Wi-Fi P2P channel disconnected"))
        }
    }

    private fun createActionListener(
        attempt: StartAttempt,
    ): WifiP2pManager.ActionListener = object : WifiP2pManager.ActionListener {
        override fun onSuccess() {
            val activeChannel = attempt.channel
            val removeDetachedGroup = synchronized(stateLock) {
                attempt.createSucceeded = true
                created = true
                if (startAttempt === attempt && !attempt.stopped && !closed) {
                    stateLock.notifyAll()
                    false
                } else {
                    true
                }
            }
            if (removeDetachedGroup && activeChannel != null) {
                removeGroupAsync(activeChannel)
            }
        }

        override fun onFailure(reason: Int) {
            failAttempt(
                attempt,
                IOException("Wi-Fi P2P createGroup failed: ${failureReason(reason)}"),
            )
        }
    }

    private fun failAttempt(attempt: StartAttempt, failure: IOException) {
        synchronized(stateLock) {
            if (startAttempt === attempt && !attempt.stopped && !closed) {
                if (attempt.failure == null) attempt.failure = failure
                stateLock.notifyAll()
            }
        }
    }

    private fun awaitGroupCreated(
        attempt: StartAttempt,
        deadlineNanos: Long,
        timeoutMillis: Long,
    ) {
        synchronized(stateLock) {
            while (true) {
                ensureStartActiveLocked(attempt)
                attempt.failure?.let { throw it }
                if (attempt.createSucceeded) return

                val remainingNanos = remainingNanos(deadlineNanos)
                if (remainingNanos <= 0) {
                    throw HeadUnitNetworkException(
                        HeadUnitNetworkFailureReason.TIMED_OUT,
                        "Timed out after ${timeoutMillis}ms waiting for Wi-Fi P2P group creation",
                    )
                }
                waitNanos(remainingNanos)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun awaitUsableConfiguredGroup(
        attempt: StartAttempt,
        channel: WifiP2pManager.Channel,
        credentials: HeadUnitWifiCredentials,
        deadlineNanos: Long,
        timeoutMillis: Long,
    ): WirelessHotspotInfo {
        var lastReason = "group information was not available"
        while (true) {
            ensureStartActive(attempt)
            val remainingNanos = remainingNanos(deadlineNanos)
            if (remainingNanos <= 0) {
                throw HeadUnitNetworkException(
                    HeadUnitNetworkFailureReason.TIMED_OUT,
                    "Timed out after ${timeoutMillis}ms waiting for a usable Wi-Fi P2P group: " +
                        lastReason,
                )
            }

            val group = requestGroupInfo(
                attempt = attempt,
                channel = channel,
                timeoutNanos = minOf(remainingNanos, REQUEST_POLL_NANOS),
            )
            if (group == null) continue
            if (!group.isGroupOwner) {
                throw IOException("Wi-Fi P2P device became a group client instead of owner")
            }

            val networkName = group.networkName?.takeIf { it.isNotBlank() }
            val passphrase = group.passphrase?.takeIf { it.isNotBlank() }
                ?: credentials.passphrase
            val interfaceName = group.getInterface()?.takeIf { it.isNotBlank() }
            val frequencyMHz = group.frequency
            val channelNumber = wifiFrequencyMhzToChannel(frequencyMHz)
            if (
                networkName == null ||
                interfaceName == null ||
                frequencyMHz <= 0 ||
                channelNumber == null
            ) {
                lastReason = "networkName=$networkName interface=$interfaceName " +
                    "frequencyMHz=$frequencyMHz"
                continue
            }
            if (!is5Ghz(frequencyMHz)) {
                throw IOException(
                    "Wi-Fi P2P created the group at ${frequencyMHz}MHz instead of 5 GHz",
                )
            }

            val hostAddress = interfaceAddress(interfaceName)
                ?: requestConnectionAddress(
                    attempt = attempt,
                    channel = channel,
                    timeoutNanos = minOf(remainingNanos(deadlineNanos), REQUEST_POLL_NANOS),
                )
            if (hostAddress == null) {
                lastReason = "interface $interfaceName has no usable IPv6 or IPv4 address"
                continue
            }

            return WirelessHotspotInfo(
                ssid = networkName,
                passphrase = passphrase,
                security = groupSecurity(group),
                channel = channelNumber,
                frequencyMHz = frequencyMHz,
                bssid = interfaceHardwareAddress(interfaceName)
                    ?: group.owner?.deviceAddress?.takeIf { it.isNotBlank() },
                interfaceName = interfaceName,
                hostAddress = hostAddress,
                bandLabel = "5 GHz",
                backend = HeadUnitNetworkBackend.WIFI_DIRECT,
                peerDeviceName = advertisedDeviceName(group.owner?.deviceName),
            )
        }
    }

    private fun awaitUsableSystemManagedGroup(
        attempt: StartAttempt,
        channel: WifiP2pManager.Channel,
        deadlineNanos: Long,
        timeoutMillis: Long,
    ): WirelessHotspotInfo {
        var lastReason = "group information was not available"
        while (true) {
            ensureStartActive(attempt)
            val remainingNanos = remainingNanos(deadlineNanos)
            if (remainingNanos <= 0) {
                throw HeadUnitNetworkException(
                    HeadUnitNetworkFailureReason.TIMED_OUT,
                    "Timed out after ${timeoutMillis}ms waiting for a usable Wi-Fi P2P group: " +
                        lastReason,
                )
            }

            val group = requestGroupInfo(
                attempt = attempt,
                channel = channel,
                timeoutNanos = minOf(remainingNanos, REQUEST_POLL_NANOS),
            )
            if (group == null) continue
            if (!group.isGroupOwner) {
                throw IOException("Wi-Fi P2P device became a group client instead of owner")
            }

            val networkName = group.networkName?.takeIf { it.isNotBlank() }
            val passphrase = group.passphrase?.takeIf { it.isNotBlank() }
            val interfaceName = group.getInterface()?.takeIf { it.isNotBlank() }
            if (networkName == null || passphrase == null) {
                lastReason = "networkName=$networkName passphrase=${passphrase != null}"
                continue
            }

            val hostAddress = interfaceName?.let(::interfaceAddress)
                ?: requestConnectionAddress(
                    attempt = attempt,
                    channel = channel,
                    timeoutNanos = minOf(remainingNanos(deadlineNanos), REQUEST_POLL_NANOS),
                )
            if (hostAddress == null) {
                lastReason = "Wi-Fi P2P group has no usable IPv6 or IPv4 address"
                continue
            }

            return WirelessHotspotInfo(
                ssid = networkName,
                passphrase = passphrase,
                security = HeadUnitWifiSecurity.WPA2,
                channel = 0,
                frequencyMHz = null,
                bssid = interfaceName?.let(::interfaceHardwareAddress)
                    ?: group.owner?.deviceAddress?.takeIf { it.isNotBlank() },
                interfaceName = interfaceName,
                hostAddress = hostAddress,
                bandLabel = "System selected",
                backend = HeadUnitNetworkBackend.WIFI_DIRECT,
                peerDeviceName = advertisedDeviceName(group.owner?.deviceName),
            )
        }
    }

    private fun advertisedDeviceName(ownerDeviceName: String?): String? {
        val persistedDeviceName = Settings.Global.getString(
            appContext.contentResolver,
            WIFI_P2P_DEVICE_NAME_SETTING,
        )
        val androidId = if (persistedDeviceName.isNullOrBlank()) {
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

    private fun requestGroupInfo(
        attempt: StartAttempt,
        channel: WifiP2pManager.Channel,
        timeoutNanos: Long,
    ): WifiP2pGroup? {
        val result = AtomicReference<WifiP2pGroup?>()
        val latch = CountDownLatch(1)
        p2pManager.requestGroupInfo(channel) {
            result.set(it)
            latch.countDown()
        }
        if (!await(latch, timeoutNanos)) return null
        ensureStartActive(attempt)
        return result.get()
    }

    private fun requestConnectionAddress(
        attempt: StartAttempt,
        channel: WifiP2pManager.Channel,
        timeoutNanos: Long,
    ): InetAddress? {
        val result = AtomicReference<WifiP2pInfo?>()
        val latch = CountDownLatch(1)
        p2pManager.requestConnectionInfo(channel) {
            result.set(it)
            latch.countDown()
        }
        if (!await(latch, timeoutNanos)) return null
        ensureStartActive(attempt)
        val info = result.get() ?: return null
        if (!info.groupFormed) return null
        return info.groupOwnerAddress?.takeUnless(InetAddress::isAnyLocalAddress)
    }

    private fun awaitGroupRemoved(
        attempt: StartAttempt,
        channel: WifiP2pManager.Channel,
        deadlineNanos: Long,
    ) {
        while (true) {
            ensureStartActive(attempt)
            val remainingNanos = remainingNanos(deadlineNanos)
            if (remainingNanos <= 0) {
                throw IOException("Timed out waiting for the stale Wi-Fi P2P group to stop")
            }
            val group = requestGroupInfo(
                attempt = attempt,
                channel = channel,
                timeoutNanos = minOf(remainingNanos, REQUEST_POLL_NANOS),
            )
            if (group == null) return
            sleepNanos(minOf(GROUP_STATE_POLL_NANOS, remainingNanos(deadlineNanos)))
        }
    }

    private fun await(latch: CountDownLatch, timeoutNanos: Long): Boolean = try {
        val waitNanos = timeoutNanos.coerceAtLeast(1L)
        latch.await(waitNanos, TimeUnit.NANOSECONDS)
    } catch (interrupted: InterruptedException) {
        Thread.currentThread().interrupt()
        throw IOException("Interrupted while waiting for Wi-Fi P2P", interrupted)
    }

    // Cancellation stops projection, but must not skip confirmation that its group was removed.
    private fun awaitCleanup(latch: CountDownLatch, timeoutNanos: Long): Boolean {
        val deadline = System.nanoTime() + timeoutNanos
        var remaining = timeoutNanos
        var interrupted = false
        try {
            while (remaining > 0) {
                try {
                    return latch.await(remaining, TimeUnit.NANOSECONDS)
                } catch (_: InterruptedException) {
                    interrupted = true
                    remaining = remainingNanos(deadline)
                }
            }
            return latch.count == 0L
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private fun interfaceAddress(interfaceName: String): InetAddress? {
        val networkInterface = networkInterface(interfaceName) ?: return null
        var linkLocalIpv6: InetAddress? = null
        for (address in Collections.list(networkInterface.inetAddresses)) {
            if (address is Inet4Address && !address.isLoopbackAddress) {
                return address
            }
            if (address is Inet6Address && address.isLinkLocalAddress) {
                linkLocalIpv6 = if (address.scopeId == networkInterface.index) {
                    address
                } else {
                    try {
                        Inet6Address.getByAddress(null, address.address, networkInterface)
                    } catch (_: UnknownHostException) {
                        null
                    }
                }
            }
        }
        return linkLocalIpv6
    }

    private fun interfaceHardwareAddress(interfaceName: String): String? =
        networkInterface(interfaceName)
            ?.hardwareAddress
            ?.takeIf { it.isNotEmpty() }
            ?.joinToString(":") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private fun networkInterface(interfaceName: String): NetworkInterface? = try {
        NetworkInterface.getByName(interfaceName)
    } catch (_: SocketException) {
        null
    }

    private fun groupSecurity(group: WifiP2pGroup): HeadUnitWifiSecurity {
        if (Build.VERSION.SDK_INT < 36) return HeadUnitWifiSecurity.WPA2
        return when (group.securityType) {
            WifiP2pGroup.SECURITY_TYPE_WPA2_PSK -> HeadUnitWifiSecurity.WPA2
            WifiP2pGroup.SECURITY_TYPE_WPA3_COMPATIBILITY ->
                HeadUnitWifiSecurity.WPA3_TRANSITION
            WifiP2pGroup.SECURITY_TYPE_WPA3_SAE -> HeadUnitWifiSecurity.WPA3
            // Vendor frameworks can leave the type unset (-1) even after a successful
            // createGroup. Groups created here always use a WPA2-PSK passphrase, so an
            // unreported type must not fail the start and tear the group down.
            else -> {
                Log.w(
                    TAG,
                    "Unreported Wi-Fi P2P security type ${group.securityType}, assuming WPA2-PSK",
                )
                HeadUnitWifiSecurity.WPA2
            }
        }
    }

    private fun ensureStartActive(attempt: StartAttempt) {
        synchronized(stateLock) {
            ensureStartActiveLocked(attempt)
        }
    }

    private fun ensureStartActiveLocked(attempt: StartAttempt) {
        if (closed) throw IOException("WifiP2pGroupManager closed while starting")
        if (startAttempt !== attempt) throw IOException("Wi-Fi P2P startup was cancelled")
        if (attempt.stopped) throw IOException("Wi-Fi P2P group stopped before startup completed")
    }

    private fun cleanupFailedStart(attempt: StartAttempt) {
        val failedChannel: WifiP2pManager.Channel?
        val failedThread: HandlerThread?
        val removeGroup: Boolean
        synchronized(stateLock) {
            if (startAttempt === attempt) startAttempt = null
            attempt.stopped = true
            stateLock.notifyAll()
            failedChannel = attempt.channel
            failedThread = attempt.thread
            removeGroup = attempt.createSucceeded
            if (channel === failedChannel) channel = null
            if (callbackThread === failedThread) callbackThread = null
        }
        try {
            if (removeGroup && failedChannel != null) {
                removeGroupBlocking(failedChannel, duringCleanup = true)
            }
        } catch (cleanupFailure: IOException) {
            Log.w(TAG, "Could not remove the Wi-Fi P2P group after a failed start", cleanupFailure)
        } finally {
            failedChannel?.let(::closeChannel)
            failedThread?.quitSafely()
        }
    }

    private fun closeChannel(channel: WifiP2pManager.Channel) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return
        try {
            channel.close()
        } catch (failure: RuntimeException) {
            Log.w(TAG, "Wi-Fi P2P channel could not be closed", failure)
        }
    }

    private fun removeGroupBlocking(channel: WifiP2pManager.Channel, duringCleanup: Boolean = false) {
        val deadlineNanos = deadlineAfter(REMOVE_GROUP_TIMEOUT_MILLIS)
        while (true) {
            val remainingBudgetNanos = remainingNanos(deadlineNanos)
            if (remainingBudgetNanos <= 0) {
                throw IOException("Wi-Fi P2P group removal remained busy until the cleanup deadline")
            }

            val result = AtomicReference(REMOVE_GROUP_PENDING)
            val latch = CountDownLatch(1)
            try {
                p2pManager.removeGroup(
                    channel,
                    object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            result.set(REMOVE_GROUP_SUCCEEDED)
                            latch.countDown()
                        }

                        override fun onFailure(reason: Int) {
                            result.set(reason)
                            latch.countDown()
                        }
                    },
                )
            } catch (failure: RuntimeException) {
                throw IOException("Could not request Wi-Fi P2P group removal", failure)
            }

            val replied = if (duringCleanup) awaitCleanup(latch, remainingBudgetNanos)
            else await(latch, remainingBudgetNanos)
            if (!replied) {
                throw IOException("Wi-Fi P2P group removal callback timed out")
            }

            val outcome = result.get()
            if (outcome == REMOVE_GROUP_SUCCEEDED) return
            if (outcome != WifiP2pManager.BUSY) {
                throw IOException("Wi-Fi P2P group removal failed: ${failureReason(outcome)}")
            }

            val retryDelayNanos = minOf(
                REMOVE_GROUP_RETRY_NANOS,
                remainingNanos(deadlineNanos),
            )
            if (retryDelayNanos <= 0) continue
            if (duringCleanup) awaitCleanup(CountDownLatch(1), retryDelayNanos) else sleepNanos(retryDelayNanos)
        }
    }

    private fun removeGroupAsync(channel: WifiP2pManager.Channel) {
        try {
            p2pManager.removeGroup(
                channel,
                object : WifiP2pManager.ActionListener {
                    override fun onSuccess() = Unit

                    override fun onFailure(reason: Int) {
                        Log.w(TAG, "Wi-Fi P2P removeGroup failed: ${failureReason(reason)}")
                    }
                },
            )
        } catch (failure: RuntimeException) {
            Log.w(TAG, "Wi-Fi P2P removeGroup could not be issued", failure)
        }
    }

    private fun waitNanos(nanos: Long) {
        val millis = nanos / NANOS_PER_MILLISECOND
        val remainder = (nanos % NANOS_PER_MILLISECOND).toInt()
        try {
            stateLock.wait(millis, remainder)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Interrupted while waiting for Wi-Fi P2P", interrupted)
        }
    }

    private fun sleepNanos(nanos: Long) {
        if (nanos <= 0) return
        try {
            TimeUnit.NANOSECONDS.sleep(nanos)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Interrupted while waiting for Wi-Fi P2P", interrupted)
        }
    }

    private fun deadlineAfter(timeoutMillis: Long): Long {
        val now = System.nanoTime()
        val delta = timeoutMillis * NANOS_PER_MILLISECOND
        return if (Long.MAX_VALUE - now < delta) Long.MAX_VALUE else now + delta
    }

    private fun remainingNanos(deadlineNanos: Long): Long =
        (deadlineNanos - System.nanoTime()).coerceAtLeast(0L)

    private fun failureReason(reason: Int): String = when (reason) {
        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi P2P is unsupported"
        WifiP2pManager.BUSY -> "Wi-Fi P2P is busy"
        WifiP2pManager.ERROR -> "generic error"
        WifiP2pManager.NO_PERMISSION -> "permission denied"
        else -> "reason $reason"
    }

    private fun is5Ghz(frequencyMHz: Int): Boolean = frequencyMHz in 5150..5895

    private class StartAttempt {
        var channel: WifiP2pManager.Channel? = null
        var thread: HandlerThread? = null
        var createSucceeded = false
        var failure: IOException? = null
        var stopped = false
    }

    private companion object {
        const val TAG = "geekplay-usb"
        const val NANOS_PER_MILLISECOND = 1_000_000L
        const val REMOVE_GROUP_TIMEOUT_MILLIS = 2_000L
        const val PEER_QUERY_TIMEOUT_MILLIS = 500L
        const val REMOVE_GROUP_PENDING = -1
        const val REMOVE_GROUP_SUCCEEDED = -2
        const val WIFI_P2P_DEVICE_NAME_SETTING = "wifi_p2p_device_name"
        val GROUP_STATE_POLL_NANOS: Long = TimeUnit.MILLISECONDS.toNanos(50)
        val REMOVE_GROUP_RETRY_NANOS: Long = TimeUnit.MILLISECONDS.toNanos(100)
        val REQUEST_POLL_NANOS: Long = TimeUnit.MILLISECONDS.toNanos(500)
    }
}

internal enum class ExistingWifiP2pGroupDecision {
    CREATE,
    REUSE,
    REPLACE,
    CONFLICT,
}

internal fun configuredWifiP2pGroupDecision(
    groupExists: Boolean,
    isGroupOwner: Boolean,
    networkName: String?,
    passphrase: String?,
    frequencyMHz: Int,
    requestedCredentials: HeadUnitWifiCredentials,
): ExistingWifiP2pGroupDecision {
    if (!groupExists) return ExistingWifiP2pGroupDecision.CREATE
    if (networkName != requestedCredentials.ssid) {
        return ExistingWifiP2pGroupDecision.CONFLICT
    }
    return if (
        isGroupOwner &&
        passphrase == requestedCredentials.passphrase &&
        frequencyMHz in 5150..5895
    ) {
        ExistingWifiP2pGroupDecision.REUSE
    } else {
        ExistingWifiP2pGroupDecision.REPLACE
    }
}

internal fun shouldReuseSystemManagedWifiP2pGroup(
    apiLevel: Int,
    groupExists: Boolean,
    isGroupOwner: Boolean,
): Boolean =
    apiLevel < Build.VERSION_CODES.Q && groupExists && isGroupOwner

internal fun resolveWifiP2pAdvertisedDeviceName(
    ownerDeviceName: String?,
    persistedDeviceName: String?,
    androidId: String?,
): String? {
    ownerDeviceName?.takeIf(String::isNotBlank)?.let { return it }
    persistedDeviceName?.takeIf(String::isNotBlank)?.let { return it }
    return androidId
        ?.takeIf(String::isNotBlank)
        ?.let { "Android_${it.take(4)}" }
}
