package com.shilapi.xcertplay.carlife

import android.content.Context
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.network.EcarxConnectedIphoneLookup
import com.shilapi.xcertplay.network.WifiP2pGroupBackend
import com.shilapi.xcertplay.network.WirelessHotspotInfo
import com.shilapi.xcertplay.network.WirelessNetworkReadiness
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import com.shilapi.xcertplay.transport.GocRfcommService
import com.shilapi.xcertplay.transport.GocSppTransport
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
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
    fun connect(context: Context): BlockingDuplexByteStream
}

internal object GocCarLifeSppStreamFactory : CarLifeSppStreamFactory {
    override fun connect(context: Context): BlockingDuplexByteStream {
        val devices = EcarxConnectedIphoneLookup(context.applicationContext).use { lookup ->
            lookup.connectedDevices(CONNECTED_PHONE_TIMEOUT_MILLIS)
        }
        val configuredAddress = AirPlayPersistence.loadWirelessBluetoothAddress(context)
            .trim()
            .uppercase(Locale.US)
        val target = devices.firstOrNull { it.address == configuredAddress }
            ?: devices.singleOrNull()
            ?: throw IOException(
                if (devices.isEmpty()) {
                    "No phone is connected to both vehicle Bluetooth audio profiles"
                } else {
                    "Multiple Bluetooth phones are connected; disconnect the phone not using CarLife"
                },
            )
        return GocSppTransport.connect(target.address, GocRfcommService.SERIAL_PORT)
    }

    private const val CONNECTED_PHONE_TIMEOUT_MILLIS = 5_000L
}
