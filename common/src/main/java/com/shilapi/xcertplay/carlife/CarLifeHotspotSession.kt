package com.shilapi.xcertplay.carlife

import android.content.Context
import android.util.Log
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.network.EcarxConnectedIphoneLookup
import com.shilapi.xcertplay.network.GkuiLegacySoftApManager
import com.shilapi.xcertplay.network.ManualHotspotManager
import com.shilapi.xcertplay.network.WifiApConfigurationLookup
import com.shilapi.xcertplay.network.WifiP2pGroupBackend
import com.shilapi.xcertplay.network.WirelessHotspotInfo
import com.shilapi.xcertplay.network.WirelessHotspotManager
import com.shilapi.xcertplay.network.WirelessNetworkReadiness
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import com.shilapi.xcertplay.transport.GocRfcommService
import com.shilapi.xcertplay.transport.GocSppTransport
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver
import java.io.IOException
import java.net.NetworkInterface
import java.util.Locale

internal interface CarLifeWirelessNetworkSession : AutoCloseable {
    fun prepare(timeoutMillis: Long): WirelessHotspotInfo
    fun isReady(): Boolean
}

internal fun interface CarLifeWirelessNetworkSessionFactory {
    fun create(context: Context): CarLifeWirelessNetworkSession
}

internal object HotspotCarLifeNetworkSessionFactory :
    CarLifeWirelessNetworkSessionFactory {
    override fun create(context: Context): CarLifeWirelessNetworkSession =
        HotspotCarLifeNetworkSession(context.applicationContext)
}

private class HotspotCarLifeNetworkSession(
    private val context: Context,
) : CarLifeWirelessNetworkSession {
    private val legacySoftAp = HeadUnitCapabilityResolver.read(context).legacySoftAp
    private val manager: WirelessHotspotManager =
        if (legacySoftAp) {
            GkuiLegacySoftApManager(
                context = context,
                fallbackSsid = AirPlayPersistence.loadManualHotspotSsid(context),
                fallbackPassphrase =
                    AirPlayPersistence.loadManualHotspotPassphrase(context),
                fallbackBand = AirPlayPersistence.loadManualHotspotBand(context),
                fallbackChannel = AirPlayPersistence.loadManualHotspotChannel(context),
                fallbackSecurity =
                    AirPlayPersistence.loadManualHotspotSecurity(context),
                onDiagnostic = { Log.d(TAG, it) },
            )
        } else {
            ManualHotspotManager(
                context = context,
                ssid = AirPlayPersistence.loadManualHotspotSsid(context),
                passphrase = AirPlayPersistence.loadManualHotspotPassphrase(context),
                band = AirPlayPersistence.loadManualHotspotBand(context),
                channel = AirPlayPersistence.loadManualHotspotChannel(context),
                security = AirPlayPersistence.loadManualHotspotSecurity(context),
                onDiagnostic = { Log.d(TAG, it) },
            )
        }
    private var activeInterfaceName: String? = null

    override fun prepare(timeoutMillis: Long): WirelessHotspotInfo =
        manager.start(timeoutMillis).also { activeInterfaceName = it.interfaceName }

    override fun isReady(): Boolean =
        (!legacySoftAp || WifiApConfigurationLookup(context).isEnabled()) &&
            WirelessNetworkReadiness.observe(
                context,
                WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            ).ready == true &&
            activeInterfaceName?.let { name ->
                runCatching { NetworkInterface.getByName(name)?.isUp == true }
                    .getOrDefault(false)
            } == true

    override fun close() {
        manager.close()
    }

    private companion object {
        const val TAG = "geekplay-carlife"
    }
}

internal object WifiDirectCarLifeNetworkSessionFactory :
    CarLifeWirelessNetworkSessionFactory {
    override fun create(context: Context): CarLifeWirelessNetworkSession =
        WifiDirectCarLifeNetworkSession(context.applicationContext)
}

private class WifiDirectCarLifeNetworkSession(
    private val context: Context,
) : CarLifeWirelessNetworkSession {
    private val manager = WifiP2pGroupBackend(context)
    private var activeInterfaceName: String? = null

    override fun prepare(timeoutMillis: Long): WirelessHotspotInfo {
        val info = manager.start(timeoutMillis)
        activeInterfaceName = info.interfaceName
        return info
    }

    override fun isReady(): Boolean =
        WirelessNetworkReadiness.observe(context, WirelessHotspotMode.WIFI_P2P).ready == true &&
            activeInterfaceName?.let { name ->
                runCatching { NetworkInterface.getByName(name)?.isUp == true }.getOrDefault(false)
            } == true

    override fun close() {
        manager.close()
    }
}

internal fun interface CarLifeSppStreamFactory {
    fun connect(
        context: Context,
        bluetoothAddressOverride: String?,
    ): BlockingDuplexByteStream
}

internal object GocCarLifeSppStreamFactory : CarLifeSppStreamFactory {
    override fun connect(
        context: Context,
        bluetoothAddressOverride: String?,
    ): BlockingDuplexByteStream {
        val repairAddress = bluetoothAddressOverride
            ?.trim()
            ?.uppercase(Locale.US)
            ?.takeIf(String::isNotEmpty)
        if (repairAddress != null) {
            return GocSppTransport.connect(
                repairAddress,
                GocRfcommService.SERIAL_PORT,
            )
        }
        val devices = EcarxConnectedIphoneLookup(context.applicationContext).use { lookup ->
            lookup.connectedDevices(CONNECTED_PHONE_TIMEOUT_MILLIS)
        }
        val configuredAddress = AirPlayPersistence.loadWirelessCarLifeBluetoothAddress(context)
            .trim()
            .uppercase(Locale.US)
        val target = devices.firstOrNull { it.address == configuredAddress }
            ?: throw CarLifeSppPreconditionException(
                if (devices.isEmpty()) {
                    "No phone is connected to both vehicle Bluetooth audio profiles"
                } else {
                    "The selected CarLife phone is not connected to both Bluetooth audio profiles"
                },
            )
        return GocSppTransport.connect(target.address, GocRfcommService.SERIAL_PORT)
    }

    private const val CONNECTED_PHONE_TIMEOUT_MILLIS = 5_000L
}

internal class CarLifeSppPreconditionException(
    message: String,
) : IOException(message)
