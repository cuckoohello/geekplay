package com.shilapi.xcertplay.carlife

import android.content.Context
import android.util.Log
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.network.AndroidWirelessBluetoothBackend
import com.shilapi.xcertplay.network.E01P2pBandOverride
import com.shilapi.xcertplay.network.E01SoftApBandOverride
import com.shilapi.xcertplay.network.EcarxConnectedIphoneLookup
import com.shilapi.xcertplay.network.GkuiLegacySoftApManager
import com.shilapi.xcertplay.network.ManualHotspotManager
import com.shilapi.xcertplay.network.WifiApConfigurationLookup
import com.shilapi.xcertplay.network.WifiP2pGroupBackend
import com.shilapi.xcertplay.network.WirelessBluetoothBackendResolver
import com.shilapi.xcertplay.network.WirelessHotspotInfo
import com.shilapi.xcertplay.network.WirelessHotspotManager
import com.shilapi.xcertplay.network.WirelessNetworkReadiness
import com.shilapi.xcertplay.network.normalizeWirelessBluetoothAddress
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import com.shilapi.xcertplay.transport.GocRfcommService
import com.shilapi.xcertplay.transport.GocSppTransport
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver
import java.io.IOException
import java.net.NetworkInterface
import java.util.Locale
import java.util.UUID

internal interface CarLifeWirelessNetworkSession : AutoCloseable {
    fun prepare(timeoutMillis: Long): WirelessHotspotInfo
    fun isReady(): Boolean
    fun isPeerConnected(): Boolean = isReady()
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
    private val capabilities = HeadUnitCapabilityResolver.read(context)
    private val legacySoftAp = capabilities.legacySoftAp
    private val bandOverride: E01SoftApBandOverride? =
        if (capabilities.isGkui &&
            AirPlayPersistence.loadWifiSoftApPreferFiveGhz(context)) {
            E01SoftApBandOverride(context) { Log.d(TAG, it) }
        } else {
            null
        }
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

    override fun prepare(timeoutMillis: Long): WirelessHotspotInfo {
        bandOverride?.let { override ->
            val result = override.applyFiveGhz(WifiApConfigurationLookup(context))
            Log.d(TAG, "softap-5g override result=$result")
        }
        return manager.start(timeoutMillis).also { activeInterfaceName = it.interfaceName }
    }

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
        bandOverride?.close()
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
    private val capabilities = HeadUnitCapabilityResolver.read(context)
    private val bandOverride: E01P2pBandOverride? =
        if (capabilities.isGkui &&
            AirPlayPersistence.loadWifiDirectPreferFiveGhz(context)) {
            E01P2pBandOverride(context) { Log.d(TAG, it) }
        } else {
            null
        }
    private val manager = WifiP2pGroupBackend(context)
    private var activeInterfaceName: String? = null

    override fun prepare(timeoutMillis: Long): WirelessHotspotInfo {
        bandOverride?.applyFiveGhz()
        val info = manager.start(timeoutMillis)
        activeInterfaceName = info.interfaceName
        return info
    }

    override fun isReady(): Boolean =
        WirelessNetworkReadiness.observe(context, WirelessHotspotMode.WIFI_P2P).ready == true &&
            activeInterfaceName?.let { name ->
                runCatching { NetworkInterface.getByName(name)?.isUp == true }.getOrDefault(false)
            } == true

    override fun isPeerConnected(): Boolean =
        isReady() && manager.hasConnectedClient(P2P_PEER_CHECK_TIMEOUT_MILLIS)

    override fun close() {
        manager.close()
        bandOverride?.close()
    }

    private companion object {
        const val P2P_PEER_CHECK_TIMEOUT_MILLIS = 500L
        const val TAG = "geekplay-carlife"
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
        val profiles = EcarxConnectedIphoneLookup(context.applicationContext).use { lookup ->
            lookup.connectedAudioProfiles(CONNECTED_PHONE_TIMEOUT_MILLIS)
        }
        val configuredAddress = AirPlayPersistence.loadWirelessCarLifeBluetoothAddress(context)
        val targetAddress = selectConnectedGocCarLifeAddress(
            configuredAddress = configuredAddress,
            mediaProfileAddresses = profiles.mediaAddresses,
            phoneProfileAddresses = profiles.phoneAddresses,
        )
            ?: throw CarLifeSppPreconditionException(
                if (profiles.mediaAddresses.isEmpty() && profiles.phoneAddresses.isEmpty()) {
                    "Vehicle Bluetooth did not report a connected audio profile"
                } else {
                    "The selected CarLife phone does not match the connected Bluetooth profiles"
                },
            )
        return GocSppTransport.connect(targetAddress, GocRfcommService.SERIAL_PORT)
    }

    private const val CONNECTED_PHONE_TIMEOUT_MILLIS = 5_000L
}

internal fun selectConnectedGocCarLifeAddress(
    configuredAddress: String?,
    mediaProfileAddresses: Set<String>,
    phoneProfileAddresses: Set<String>,
): String? {
    val configured = configuredAddress?.let(::normalizeWirelessBluetoothAddress) ?: return null
    val connectedProfiles = (mediaProfileAddresses + phoneProfileAddresses)
        .mapNotNullTo(linkedSetOf(), ::normalizeWirelessBluetoothAddress)
    return configured.takeIf(connectedProfiles::contains)
}

internal class PlatformCarLifeSppStreamFactory(
    private val useGocBackend: (Context) -> Boolean = {
        HeadUnitCapabilityResolver.read(it).gocBluetooth
    },
    private val gocFactory: CarLifeSppStreamFactory = GocCarLifeSppStreamFactory,
    private val androidFactory: CarLifeSppStreamFactory = AndroidCarLifeSppStreamFactory,
) : CarLifeSppStreamFactory {
    override fun connect(
        context: Context,
        bluetoothAddressOverride: String?,
    ): BlockingDuplexByteStream = selectCarLifeSppFactory(
        useGocBackend = useGocBackend(context),
        gocFactory = gocFactory,
        androidFactory = androidFactory,
    ).connect(context, bluetoothAddressOverride)
}

internal fun selectCarLifeSppFactory(
    useGocBackend: Boolean,
    gocFactory: CarLifeSppStreamFactory,
    androidFactory: CarLifeSppStreamFactory,
): CarLifeSppStreamFactory = if (useGocBackend) gocFactory else androidFactory

internal object AndroidCarLifeSppStreamFactory : CarLifeSppStreamFactory {
    override fun connect(
        context: Context,
        bluetoothAddressOverride: String?,
    ): BlockingDuplexByteStream {
        val backend = WirelessBluetoothBackendResolver.resolve(context)
        try {
            val androidBackend = backend as? AndroidWirelessBluetoothBackend
                ?: throw CarLifeSppPreconditionException(
                    "Standard Android Bluetooth RFCOMM is unavailable",
                )
            val configuredAddress = bluetoothAddressOverride
                ?.let(::normalizeWirelessBluetoothAddress)
                ?: normalizeWirelessBluetoothAddress(
                    AirPlayPersistence.loadWirelessCarLifeBluetoothAddress(context),
                )
            val devices = androidBackend.devices(CONNECTED_PHONE_TIMEOUT_MILLIS)
            val profiles = androidBackend.audioProfiles(CONNECTED_PHONE_TIMEOUT_MILLIS)
            val targetAddress = selectConnectedCarLifeAddress(
                configuredAddress = configuredAddress,
                connectedDeviceAddresses = devices
                    .filter { it.connected }
                    .mapTo(linkedSetOf()) { it.address },
                mediaProfileAddresses = profiles.mediaAddresses,
                phoneProfileAddresses = profiles.phoneAddresses,
            )
                ?: throw CarLifeSppPreconditionException(
                    "Select one connected Android phone before starting CarLife",
                )
            return androidBackend.connectRfcomm(
                bluetoothAddress = targetAddress,
                serviceUuid = SERIAL_PORT_UUID,
                serviceName = "CarLife SPP",
            )
        } finally {
            backend.close()
        }
    }

    private const val CONNECTED_PHONE_TIMEOUT_MILLIS = 5_000L
    internal val SERIAL_PORT_UUID: UUID =
        UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
}

internal fun selectConnectedCarLifeAddress(
    configuredAddress: String?,
    connectedDeviceAddresses: Set<String>,
    mediaProfileAddresses: Set<String>,
    phoneProfileAddresses: Set<String>,
): String? {
    val configured = configuredAddress?.let(::normalizeWirelessBluetoothAddress)
    val connectedDevices = connectedDeviceAddresses
        .mapNotNullTo(linkedSetOf(), ::normalizeWirelessBluetoothAddress)
    val profileConnected = mediaProfileAddresses
        .mapNotNullTo(linkedSetOf(), ::normalizeWirelessBluetoothAddress)
        .intersect(
            phoneProfileAddresses.mapNotNullTo(
                linkedSetOf(),
                ::normalizeWirelessBluetoothAddress,
            ),
        )
    val candidates = profileConnected.ifEmpty { connectedDevices }
    return if (configured != null) configured.takeIf(candidates::contains)
    else candidates.singleOrNull()
}

internal class CarLifeSppPreconditionException(
    message: String,
) : IOException(message)
