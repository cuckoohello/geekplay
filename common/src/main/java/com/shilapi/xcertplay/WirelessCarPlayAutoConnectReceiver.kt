package com.shilapi.xcertplay

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.util.Log
import com.shilapi.xcertplay.network.WirelessBluetoothBackendResolver
import com.shilapi.xcertplay.network.WirelessBluetoothBackendType
import com.shilapi.xcertplay.network.WirelessBluetoothDevice
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver
import java.util.Locale

class WirelessCarPlayAutoConnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!WirelessBluetoothConnectionBroadcasts.isKnownAction(intent.action)) return
        if (WirelessBluetoothConnectionBroadcasts.isDisconnect(intent)) {
            val pending = goAsync()
            Thread({
                try {
                    val connected = runCatching {
                        WirelessBluetoothBackendResolver.resolve(context).use { it.devices() }
                    }.getOrNull() ?: return@Thread
                    val live = connected.filter { it.connected }.map { it.address.uppercase(Locale.US) }.toSet()
                    CarPlayBackgroundSession.disconnected(CarPlayBackgroundSession.suppressedDevices() - live)
                } finally { pending.finish() }
            }, "geekplay-bluetooth-cycle").apply { isDaemon = true; start() }
            return
        }
        if (!AirPlayPersistence.loadWirelessEnabled(context)) return
        if (
            AirPlayPersistence.loadWirelessProjectionMode(context) !=
            WirelessProjectionMode.CARPLAY
        ) {
            return
        }
        if (!WirelessBluetoothConnectionBroadcasts.isConnected(context, intent)) return
        if (AirPlayPersistence.loadWirelessCarPlayDevices(context).isEmpty()) return
        if (CarPlayBackgroundSession.hasSession()) return
        val capabilities = HeadUnitCapabilityResolver.read(context)
        if (
            capabilities.gocFirmwareManagement &&
            E01GocFirmwareManager.repairProgress(context).reconnectPending
        ) {
            return
        }
        if (
            capabilities.gocFirmwareManagement &&
            E01GocFirmwareManager.blocksAutomaticConnection(context)
        ) {
            return
        }

        val pendingResult = goAsync()
        Thread(
            {
                try {
                    val connected = runCatching {
                        WirelessBluetoothBackendResolver.resolve(context).use { it.devices() }
                    }.getOrDefault(emptyList())
                    val trusted = AirPlayPersistence.loadWirelessCarPlayDevices(context)
                    val device = WirelessCarPlayAutoConnectPolicy.select(trusted, connected)
                        ?: return@Thread
                    if (CarPlayBackgroundSession.automaticSuppressed(device.address)) return@Thread
                    if (
                        capabilities.gocFirmwareManagement &&
                        E01GocFirmwareManager.blocksAutomaticConnection(context)
                    ) {
                        return@Thread
                    }
                    if (!canStartWireless(context, device.address)) return@Thread
                    if (!claimAutomaticLaunch()) return@Thread

                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (CarPlayBackgroundSession.hasSession() ||
                            CarPlayBackgroundSession.automaticSuppressed(device.address)) return@post
                        AirPlayPersistence.saveWirelessBluetoothAddress(context, device.address)
                        AirPlayPersistence.saveWirelessBluetoothName(context, device.name)
                        runCatching {
                            context.startActivity(
                                Intent(context, CarPlayHostActivity::class.java)
                                    .putExtra("automatic_device", device.address)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                                        Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                            )
                        }.onFailure { Log.w(TAG, "Automatic Host launch failed", it) }
                    }
                } catch (error: RuntimeException) {
                    Log.w(TAG, "Trusted wireless CarPlay auto-connect could not start", error)
                } finally {
                    pendingResult.finish()
                }
            },
            "geekplay-wireless-auto-connect",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun canStartWireless(context: Context, bluetoothAddress: String): Boolean {
        val hotspotMode = AirPlayPersistence.loadWirelessHotspotMode(context)
        if (!WirelessWifiPermissions.hasRequired(context, hotspotMode)) return false
        val usbIphoneAttached = (
            context.getSystemService(Context.USB_SERVICE) as? UsbManager
            )?.deviceList
            ?.values
            ?.any {
                it.vendorId ==
                    com.shilapi.xcertplay.orchestration.CarPlayRuntimeConfig.APPLE_VENDOR_ID
            } == true
        val wirelessConfigured = CarPlayTransportPolicy.hasWirelessConfiguration(
            hotspotMode = hotspotMode,
            bluetoothAddress = bluetoothAddress,
            hotspotSsid = AirPlayPersistence.loadManualHotspotSsid(context),
            hotspotPassphrase = AirPlayPersistence.loadManualHotspotPassphrase(context),
            hotspotSecurity = AirPlayPersistence.loadManualHotspotSecurity(context),
        )
        return WirelessCarPlayAutoConnectPolicy.shouldStart(
            hasSession = CarPlayBackgroundSession.hasSession(),
            wirelessEnabled = AirPlayPersistence.loadWirelessEnabled(context),
            wirelessProjectionMode =
                AirPlayPersistence.loadWirelessProjectionMode(context),
            wiredEnabled = AirPlayPersistence.loadWiredEnabled(context),
            wiredIphoneAttached = usbIphoneAttached,
            wirelessConfigured = wirelessConfigured,
        )
    }

    private companion object {
        const val TAG = "geekplay-wireless-auto"
        const val DUPLICATE_LAUNCH_WINDOW_MILLIS = 10_000L
        var lastAutomaticLaunchElapsedRealtime = Long.MIN_VALUE

        @Synchronized
        fun claimAutomaticLaunch(): Boolean {
            val now = SystemClock.elapsedRealtime()
            if (
                lastAutomaticLaunchElapsedRealtime != Long.MIN_VALUE &&
                now - lastAutomaticLaunchElapsedRealtime < DUPLICATE_LAUNCH_WINDOW_MILLIS
            ) {
                return false
            }
            lastAutomaticLaunchElapsedRealtime = now
            return true
        }
    }
}

internal object WirelessBluetoothConnectionBroadcasts {
    fun isDisconnect(intent: Intent): Boolean = when (intent.action) {
        BluetoothDevice.ACTION_ACL_DISCONNECTED -> true
        EcarxBluetoothConnectionBroadcasts.HEADSET_CONNECTION_STATE_CHANGED,
        EcarxBluetoothConnectionBroadcasts.A2DP_CONNECTION_STATE_CHANGED ->
            intent.getIntExtra("ecarx.bluetooth.profile.extra.STATE", -1) == BluetoothProfile.STATE_DISCONNECTED
        BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED, BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED ->
            intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothProfile.STATE_DISCONNECTED
        else -> false
    }

    fun intentFilter(): IntentFilter = IntentFilter().apply {
        EcarxBluetoothConnectionBroadcasts.addTo(this)
        AndroidBluetoothConnectionBroadcasts.addTo(this)
    }

    fun isConnected(context: Context, intent: Intent): Boolean =
        when (WirelessBluetoothBackendResolver.type(context)) {
            WirelessBluetoothBackendType.GOC ->
                EcarxBluetoothConnectionBroadcasts.isConnected(context, intent)
            WirelessBluetoothBackendType.ANDROID_RFCOMM ->
                AndroidBluetoothConnectionBroadcasts.isConnected(intent)
            WirelessBluetoothBackendType.UNAVAILABLE -> false
        }

    fun isKnownAction(action: String?): Boolean =
        EcarxBluetoothConnectionBroadcasts.isKnownAction(action) ||
            AndroidBluetoothConnectionBroadcasts.isKnownAction(action)
}

internal object EcarxBluetoothConnectionBroadcasts {
    const val HEADSET_CONNECTION_STATE_CHANGED =
        "ecarx.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED"
    const val A2DP_CONNECTION_STATE_CHANGED =
        "ecarx.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED"
    private const val EXTRA_STATE = "ecarx.bluetooth.profile.extra.STATE"
    private const val STATE_CONNECTED = 2
    private const val SERVICE_PACKAGE = "ecarx.bluetooth.service"

    fun intentFilter(): IntentFilter = IntentFilter().apply {
        addTo(this)
    }

    fun addTo(filter: IntentFilter) {
        filter.addAction(HEADSET_CONNECTION_STATE_CHANGED)
        filter.addAction(A2DP_CONNECTION_STATE_CHANGED)
    }

    fun isConnected(context: Context, intent: Intent): Boolean {
        runCatching {
            val vendorContext = context.createPackageContext(
                SERVICE_PACKAGE,
                Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY,
            )
            intent.setExtrasClassLoader(vendorContext.classLoader)
        }
        return isConnected(intent.action, intent.getIntExtra(EXTRA_STATE, -1))
    }

    fun isConnected(action: String?, state: Int): Boolean =
        isKnownAction(action) && state == STATE_CONNECTED

    fun isKnownAction(action: String?): Boolean =
        action == HEADSET_CONNECTION_STATE_CHANGED ||
            action == A2DP_CONNECTION_STATE_CHANGED
}

internal object AndroidBluetoothConnectionBroadcasts {
    fun addTo(filter: IntentFilter) {
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        filter.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
        filter.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
    }

    fun isKnownAction(action: String?): Boolean = action in setOf(
        BluetoothDevice.ACTION_ACL_CONNECTED,
        BluetoothDevice.ACTION_ACL_DISCONNECTED,
        BluetoothDevice.ACTION_BOND_STATE_CHANGED,
        BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
        BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
    )

    fun isConnected(intent: Intent): Boolean = isConnected(
        action = intent.action,
        profileState = intent.getIntExtra(
            BluetoothProfile.EXTRA_STATE,
            BluetoothProfile.STATE_DISCONNECTED,
        ),
        bondState = intent.getIntExtra(
            BluetoothDevice.EXTRA_BOND_STATE,
            BluetoothDevice.BOND_NONE,
        ),
    )

    fun isConnected(
        action: String?,
        profileState: Int,
        bondState: Int,
    ): Boolean = when (action) {
        BluetoothDevice.ACTION_ACL_CONNECTED -> true
        BluetoothDevice.ACTION_BOND_STATE_CHANGED -> bondState == BluetoothDevice.BOND_BONDED
        BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
        BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED ->
            profileState == BluetoothProfile.STATE_CONNECTED
        else -> false
    }
}

internal object WirelessCarPlayDeviceRegistry {
    fun recordSuccessfulSession(
        context: Context,
        launchMode: CarPlayLaunchMode?,
    ) {
        if (launchMode != CarPlayLaunchMode.WIRELESS) return
        val address = AirPlayPersistence.loadWirelessBluetoothAddress(context)
            .trim()
            .takeIf(String::isNotEmpty)
            ?: return
        AirPlayPersistence.rememberWirelessCarPlayDevice(
            context,
            WirelessCarPlayDevice(
                address = address,
                name = AirPlayPersistence.loadWirelessBluetoothName(context),
            ),
        )
    }
}

internal object WirelessCarPlayAutoConnectPolicy {
    fun shouldStart(
        hasSession: Boolean,
        wirelessEnabled: Boolean,
        wirelessProjectionMode: WirelessProjectionMode,
        wiredEnabled: Boolean,
        wiredIphoneAttached: Boolean,
        wirelessConfigured: Boolean,
    ): Boolean =
        !hasSession &&
            wirelessEnabled &&
            wirelessProjectionMode == WirelessProjectionMode.CARPLAY &&
            wirelessConfigured &&
            !(wiredEnabled && wiredIphoneAttached)

    fun select(
        trustedDevices: List<WirelessCarPlayDevice>,
        connectedDevices: List<WirelessBluetoothDevice>,
    ): WirelessCarPlayDevice? {
        val connectedByAddress = connectedDevices.filter(WirelessBluetoothDevice::connected).associateBy {
            it.address.uppercase(Locale.US)
        }
        return trustedDevices.firstNotNullOfOrNull { trusted ->
            val connected = connectedByAddress[trusted.address.uppercase(Locale.US)]
                ?: return@firstNotNullOfOrNull null
            WirelessCarPlayDevice(
                address = trusted.address,
                name = connected.name.ifBlank { trusted.name },
            )
        }
    }
}
