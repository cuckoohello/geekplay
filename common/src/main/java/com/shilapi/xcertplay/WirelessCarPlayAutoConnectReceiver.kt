package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.util.Log
import com.shilapi.xcertplay.network.EcarxConnectedDevice
import com.shilapi.xcertplay.network.EcarxConnectedIphoneLookup
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import java.util.Locale

class WirelessCarPlayAutoConnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!AirPlayPersistence.loadWirelessEnabled(context)) return
        if (!EcarxBluetoothConnectionBroadcasts.isConnected(context, intent)) return
        if (AirPlayPersistence.loadWirelessCarPlayDevices(context).isEmpty()) return
        if (CarPlayBackgroundSession.hasSession()) return
        if (E01GocFirmwareManager.repairProgress(context).reconnectPending) return
        if (E01GocFirmwareManager.blocksAutomaticConnection()) return

        val pendingResult = goAsync()
        Thread(
            {
                try {
                    val connected = runCatching {
                        EcarxConnectedIphoneLookup(context).use { it.connectedDevices() }
                    }.getOrDefault(emptyList())
                    val trusted = AirPlayPersistence.loadWirelessCarPlayDevices(context)
                    val device = WirelessCarPlayAutoConnectPolicy.select(trusted, connected)
                        ?: return@Thread
                    if (E01GocFirmwareManager.blocksAutomaticConnection()) return@Thread
                    if (!canStartWireless(context, device.address)) return@Thread
                    if (!claimAutomaticLaunch()) return@Thread

                    AirPlayPersistence.saveWirelessBluetoothAddress(context, device.address)
                    AirPlayPersistence.saveWirelessBluetoothName(context, device.name)
                    context.startActivity(
                        Intent(context, CarPlayHostActivity::class.java).addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP,
                        ),
                    )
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
        val usbIphoneAttached = (
            context.getSystemService(Context.USB_SERVICE) as? UsbManager
            )?.deviceList
            ?.values
            ?.any {
                it.vendorId ==
                    com.shilapi.xcertplay.orchestration.CarPlayRuntimeConfig.APPLE_VENDOR_ID
            } == true
        val wirelessConfigured = CarPlayTransportPolicy.hasWirelessConfiguration(
            hotspotMode = AirPlayPersistence.loadWirelessHotspotMode(context),
            bluetoothAddress = bluetoothAddress,
            hotspotSsid = AirPlayPersistence.loadManualHotspotSsid(context),
            hotspotPassphrase = AirPlayPersistence.loadManualHotspotPassphrase(context),
            hotspotSecurity = AirPlayPersistence.loadManualHotspotSecurity(context),
        )
        return WirelessCarPlayAutoConnectPolicy.shouldStart(
            hasSession = CarPlayBackgroundSession.hasSession(),
            wirelessEnabled = AirPlayPersistence.loadWirelessEnabled(context),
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

internal object EcarxBluetoothConnectionBroadcasts {
    const val HEADSET_CONNECTION_STATE_CHANGED =
        "ecarx.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED"
    const val A2DP_CONNECTION_STATE_CHANGED =
        "ecarx.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED"
    private const val EXTRA_STATE = "ecarx.bluetooth.profile.extra.STATE"
    private const val STATE_CONNECTED = 2
    private const val SERVICE_PACKAGE = "ecarx.bluetooth.service"

    fun intentFilter(): IntentFilter = IntentFilter().apply {
        addAction(HEADSET_CONNECTION_STATE_CHANGED)
        addAction(A2DP_CONNECTION_STATE_CHANGED)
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
        (
            action == HEADSET_CONNECTION_STATE_CHANGED ||
                action == A2DP_CONNECTION_STATE_CHANGED
            ) &&
            state == STATE_CONNECTED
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
        wiredEnabled: Boolean,
        wiredIphoneAttached: Boolean,
        wirelessConfigured: Boolean,
    ): Boolean =
        !hasSession &&
            wirelessEnabled &&
            wirelessConfigured &&
            !(wiredEnabled && wiredIphoneAttached)

    fun select(
        trustedDevices: List<WirelessCarPlayDevice>,
        connectedDevices: List<EcarxConnectedDevice>,
    ): WirelessCarPlayDevice? {
        val connectedByAddress = connectedDevices.associateBy {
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
