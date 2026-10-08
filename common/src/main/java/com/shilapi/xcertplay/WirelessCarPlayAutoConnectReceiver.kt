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
import com.shilapi.xcertplay.carlife.CarLifeTransport
import com.shilapi.xcertplay.carlife.CarLifeUsbTransition
import com.shilapi.xcertplay.network.WirelessBluetoothBackendResolver
import com.shilapi.xcertplay.network.WirelessBluetoothBackendType
import com.shilapi.xcertplay.network.WirelessBluetoothDevice
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import com.shilapi.xcertplay.system.HeadUnitCapabilities
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier
import com.shilapi.xcertplay.transport.UsbProjectionTarget
import java.util.Locale

/** Starts the configured wireless projection protocol when a trusted phone reconnects. */
class WirelessCarPlayAutoConnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!WirelessBluetoothConnectionBroadcasts.isKnownAction(intent.action)) return
        if (WirelessBluetoothConnectionBroadcasts.isDisconnect(context, intent)) {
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
        val projectionMode = AirPlayPersistence.loadEffectiveWirelessProjectionMode(context)
        if (!WirelessBluetoothConnectionBroadcasts.isConnected(context, intent)) return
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
        when (projectionMode) {
            WirelessProjectionMode.CARPLAY -> {
                if (AirPlayPersistence.loadWirelessCarPlayDevices(context).isEmpty()) return
                if (
                    CarPlayBackgroundSession.hasSession() ||
                    ProjectionSessionCoordinator.hasCarLifeHost()
                ) {
                    return
                }
            }
            WirelessProjectionMode.CARLIFE -> {
                if (
                    AirPlayPersistence.loadWirelessCarLifeNetworkMode(context) !=
                    WirelessHotspotMode.WIFI_P2P ||
                    AirPlayPersistence.loadWirelessCarLifeDevices(context).isEmpty() ||
                    CarPlayBackgroundSession.hasSession() ||
                    ProjectionSessionCoordinator.hasCarLifeHost()
                ) {
                    return
                }
            }
        }

        val pendingResult = goAsync()
        Thread(
            {
                try {
                    val connected = runCatching {
                        WirelessBluetoothBackendResolver.resolve(context).use { it.devices() }
                    }.getOrDefault(emptyList())
                    when (projectionMode) {
                        WirelessProjectionMode.CARPLAY ->
                            startCarPlayIfEligible(context, connected, capabilities)
                        WirelessProjectionMode.CARLIFE ->
                            startCarLifeIfEligible(context, connected, capabilities)
                    }
                } catch (error: RuntimeException) {
                    Log.w(TAG, "Trusted wireless projection auto-connect could not start", error)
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

    private fun startCarPlayIfEligible(
        context: Context,
        connected: List<WirelessBluetoothDevice>,
        capabilities: HeadUnitCapabilities,
    ) {
        val trusted = AirPlayPersistence.loadWirelessCarPlayDevices(context)
        val device = WirelessCarPlayAutoConnectPolicy.select(trusted, connected) ?: return
        if (CarPlayBackgroundSession.automaticSuppressed(device.address)) return
        if (
            capabilities.gocFirmwareManagement &&
            E01GocFirmwareManager.blocksAutomaticConnection(context)
        ) {
            return
        }
        if (!canStartCarPlay(context, device.address)) return
        if (!claimAutomaticLaunch()) return

        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (
                CarPlayBackgroundSession.hasSession() ||
                ProjectionSessionCoordinator.hasCarLifeHost() ||
                CarPlayBackgroundSession.automaticSuppressed(device.address) ||
                !canStartCarPlay(context, device.address)
            ) {
                return@post
            }
            AirPlayPersistence.saveWirelessBluetoothAddress(context, device.address)
            AirPlayPersistence.saveWirelessBluetoothName(context, device.name)
            runCatching {
                context.startActivity(
                    Intent(context, CarPlayHostActivity::class.java)
                        .putExtra("automatic_device", device.address)
                        .addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP,
                        ),
                )
            }.onFailure { Log.w(TAG, "Automatic CarPlay launch failed", it) }
        }
    }

    private fun startCarLifeIfEligible(
        context: Context,
        connected: List<WirelessBluetoothDevice>,
        capabilities: HeadUnitCapabilities,
    ) {
        val trusted = AirPlayPersistence.loadWirelessCarLifeDevices(context)
        val device = WirelessCarLifeAutoConnectPolicy.select(trusted, connected) ?: return
        if (
            capabilities.gocFirmwareManagement &&
            E01GocFirmwareManager.blocksAutomaticConnection(context)
        ) {
            return
        }
        if (!canStartCarLife(context)) return
        if (!claimAutomaticLaunch()) return

        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (!canStartCarLife(context)) return@post
            AirPlayPersistence.saveWirelessCarLifeBluetoothAddress(context, device.address)
            AirPlayPersistence.saveWirelessCarLifeBluetoothName(context, device.name)
            runCatching {
                context.startActivity(
                    CarLifeHostActivity.wirelessDirectIntent(context)
                        .putExtra("automatic_device", device.address)
                        .addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP,
                        ),
                )
            }.onFailure { Log.w(TAG, "Automatic CarLife launch failed", it) }
        }
    }

    private fun canStartCarPlay(context: Context, bluetoothAddress: String): Boolean {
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
            hasCarPlaySession = CarPlayBackgroundSession.hasSession(),
            hasCarLifeHost = ProjectionSessionCoordinator.hasCarLifeHost(),
            wirelessEnabled = AirPlayPersistence.loadWirelessEnabled(context),
            wirelessProjectionMode =
                AirPlayPersistence.loadEffectiveWirelessProjectionMode(context),
            wiredEnabled = AirPlayPersistence.loadWiredEnabled(context),
            wiredIphoneAttached = usbIphoneAttached,
            wirelessConfigured = wirelessConfigured,
        )
    }

    private fun canStartCarLife(context: Context): Boolean =
        WirelessCarLifeAutoConnectPolicy.shouldStart(
            hasCarPlaySession = CarPlayBackgroundSession.hasSession(),
            hasCarLifeHost = ProjectionSessionCoordinator.hasCarLifeHost(),
            wirelessEnabled = AirPlayPersistence.loadWirelessEnabled(context),
            wirelessProjectionMode =
                AirPlayPersistence.loadEffectiveWirelessProjectionMode(context),
            networkMode = AirPlayPersistence.loadWirelessCarLifeNetworkMode(context),
            wiredProjectionAttached =
                AirPlayPersistence.loadWiredEnabled(context) &&
                    hasWiredProjectionAttached(context),
        )

    private fun hasWiredProjectionAttached(context: Context): Boolean {
        val mode = AirPlayPersistence.loadEffectiveWiredProjectionMode(context)
        val expectedAccessoryTarget = if (CarLifeUsbTransition.isExpected(context)) {
            UsbProjectionTarget.CARLIFE
        } else {
            UsbProjectionTarget.NONE
        }
        return (context.getSystemService(Context.USB_SERVICE) as? UsbManager)
            ?.deviceList
            ?.values
            ?.any { device ->
                UsbProjectionDeviceClassifier.classifyAttachment(
                    device = device,
                    routingMode = mode.routingMode(),
                    expectedAccessoryTarget = expectedAccessoryTarget,
                ) != UsbProjectionTarget.NONE
            } == true
    }

    private companion object {
        const val TAG = "geekplay-proj-auto"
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
    fun isDisconnect(context: Context, intent: Intent): Boolean = when (intent.action) {
        BluetoothDevice.ACTION_ACL_DISCONNECTED -> true
        EcarxBluetoothConnectionBroadcasts.HEADSET_CONNECTION_STATE_CHANGED,
        EcarxBluetoothConnectionBroadcasts.A2DP_CONNECTION_STATE_CHANGED ->
            EcarxBluetoothConnectionBroadcasts.isDisconnected(context, intent)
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

    fun isConnected(context: Context, intent: Intent): Boolean =
        isConnected(intent.action, state(context, intent))

    fun isDisconnected(context: Context, intent: Intent): Boolean =
        isDisconnected(intent.action, state(context, intent))

    fun isDisconnected(action: String?, state: Int): Boolean =
        isKnownAction(action) && state == BluetoothProfile.STATE_DISCONNECTED

    private fun state(context: Context, intent: Intent): Int {
        runCatching {
            val vendorContext = context.createPackageContext(
                SERVICE_PACKAGE,
                Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY,
            )
            intent.setExtrasClassLoader(vendorContext.classLoader)
        }
        return runCatching { intent.getIntExtra(EXTRA_STATE, -1) }.getOrDefault(-1)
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

internal object WirelessCarLifeDeviceRegistry {
    fun recordSuccessfulSession(
        context: Context,
        transport: CarLifeTransport,
        bluetoothAddressOverride: String? = null,
    ) {
        if (transport != CarLifeTransport.WIFI_DIRECT) return
        val address = bluetoothAddressOverride
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: AirPlayPersistence.loadWirelessCarLifeBluetoothAddress(context)
                .trim()
                .takeIf(String::isNotEmpty)
            ?: return
        AirPlayPersistence.rememberWirelessCarLifeDevice(
            context,
            WirelessCarLifeDevice(
                address = address,
                name = AirPlayPersistence.loadWirelessCarLifeBluetoothName(context),
            ),
        )
    }
}

internal object WirelessCarPlayAutoConnectPolicy {
    fun shouldStart(
        hasCarPlaySession: Boolean,
        hasCarLifeHost: Boolean,
        wirelessEnabled: Boolean,
        wirelessProjectionMode: WirelessProjectionMode,
        wiredEnabled: Boolean,
        wiredIphoneAttached: Boolean,
        wirelessConfigured: Boolean,
    ): Boolean =
        !hasCarPlaySession &&
            !hasCarLifeHost &&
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

internal object WirelessCarLifeAutoConnectPolicy {
    fun shouldStart(
        hasCarPlaySession: Boolean,
        hasCarLifeHost: Boolean,
        wirelessEnabled: Boolean,
        wirelessProjectionMode: WirelessProjectionMode,
        networkMode: WirelessHotspotMode,
        wiredProjectionAttached: Boolean,
    ): Boolean =
        !hasCarPlaySession &&
            !hasCarLifeHost &&
            wirelessEnabled &&
            wirelessProjectionMode == WirelessProjectionMode.CARLIFE &&
            networkMode == WirelessHotspotMode.WIFI_P2P &&
            !wiredProjectionAttached

    fun select(
        trustedDevices: List<WirelessCarLifeDevice>,
        connectedDevices: List<WirelessBluetoothDevice>,
    ): WirelessCarLifeDevice? {
        val connectedByAddress = connectedDevices
            .filter(WirelessBluetoothDevice::connected)
            .associateBy { it.address.uppercase(Locale.US) }
        return trustedDevices.firstNotNullOfOrNull { trusted ->
            val connected = connectedByAddress[trusted.address.uppercase(Locale.US)]
                ?: return@firstNotNullOfOrNull null
            WirelessCarLifeDevice(
                address = trusted.address,
                name = connected.name.ifBlank { trusted.name },
            )
        }
    }
}
