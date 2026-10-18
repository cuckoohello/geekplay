package com.geekplay.protocol.carplay

import android.content.Context
import com.geekplay.application.ConnectionDiscoveryProvider
import com.geekplay.application.ConnectionDiscoveryTarget
import com.geekplay.application.ConnectionTargetOrigin
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothReadiness
import com.geekplay.network.WirelessBluetoothServiceEndpoints
import com.geekplay.network.normalizeWirelessBluetoothAddress
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionMethodDescriptor
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ConnectionTargetId
import com.geekplay.projection.ProtocolDescriptor
import com.geekplay.projection.ProtocolId

val CARPLAY_PROTOCOL_ID = ProtocolId("carplay")

object CarPlayConnectionMethods {
    private val USB_ID = ConnectionMethodId("usb")
    private val WIRELESS_ID = ConnectionMethodId("bluetooth-bootstrap")

    val USB = ConnectionMethodKey(
        CARPLAY_PROTOCOL_ID,
        USB_ID,
    )
    val WIRELESS = ConnectionMethodKey(
        CARPLAY_PROTOCOL_ID,
        WIRELESS_ID,
    )

    internal fun descriptorMethods(): List<ConnectionMethodDescriptor> =
        listOf(
            ConnectionMethodDescriptor(
                USB_ID,
                ConnectionMethodKind.USB,
                ConnectionInitiation.USB_ATTACH,
            ),
            ConnectionMethodDescriptor(
                WIRELESS_ID,
                ConnectionMethodKind.WIRELESS,
                ConnectionInitiation.SELECT_DEVICE,
            ),
        )
}

object CarPlayIntegrationDescriptor {
    val descriptor = ProtocolDescriptor(
        CARPLAY_PROTOCOL_ID,
        CarPlayConnectionMethods.descriptorMethods(),
    )

    fun usbMethod(vendorId: Int): ConnectionMethodId? =
        CarPlayConnectionMethods.USB.method.takeIf { vendorId == APPLE_VENDOR_ID }

    private const val APPLE_VENDOR_ID = 0x05ac
}

class CarPlayWirelessDeviceStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun selectedAddress(): String? =
        preferences.getString(KEY_SELECTED_ADDRESS, null)
            ?.let(::normalizeWirelessBluetoothAddress)

    fun select(candidateId: String) {
        val address = candidateId.removePrefix(CANDIDATE_ID_PREFIX)
            .let(::normalizeWirelessBluetoothAddress)
            ?: throw IllegalArgumentException("Invalid wireless CarPlay candidate ID")
        check(preferences.edit().putString(KEY_SELECTED_ADDRESS, address).commit()) {
            "Could not persist wireless CarPlay device selection"
        }
    }

    fun clearSelection() {
        check(preferences.edit().remove(KEY_SELECTED_ADDRESS).commit()) {
            "Could not clear wireless CarPlay device selection"
        }
    }

    fun selectedCandidateId(): String? =
        selectedAddress()?.let { CANDIDATE_ID_PREFIX + it }

    companion object {
        const val CANDIDATE_ID_PREFIX = "carplay:"
        private const val PREFERENCES_NAME = "geekplay_v1_carplay_wireless_device"
        private const val KEY_SELECTED_ADDRESS = "selected_address"
    }
}

class AndroidCarPlayConnectionDiscoveryProvider(
    context: Context,
    private val bluetoothFactory: WirelessBluetoothAdapterFactory,
    private val store: CarPlayWirelessDeviceStore,
) : ConnectionDiscoveryProvider {
    private val appContext = context.applicationContext

    override val method: ConnectionMethodKey = CarPlayConnectionMethods.WIRELESS

    override fun cachedTargets(): List<ConnectionDiscoveryTarget> = emptyList()

    override fun selectedTarget(): ConnectionTargetId? =
        store.selectedCandidateId()?.let(::ConnectionTargetId)

    override fun discover(
        isCancelled: () -> Boolean,
    ): List<ConnectionDiscoveryTarget> {
        if (isCancelled()) return emptyList()
        return bluetoothFactory.create(appContext).use { adapter ->
            if (adapter.readiness() != WirelessBluetoothReadiness.READY) {
                return@use emptyList()
            }
            adapter.devices(
                DEVICE_LOOKUP_TIMEOUT_MILLIS,
                WirelessBluetoothServiceEndpoints.ACCESSORY_CONTROL,
            ).takeUnless { isCancelled() }.orEmpty().map { device ->
                ConnectionDiscoveryTarget(
                    id = ConnectionTargetId(
                        CarPlayWirelessDeviceStore.CANDIDATE_ID_PREFIX + device.address,
                    ),
                    deviceName = device.name.ifBlank { device.address },
                    origin = ConnectionTargetOrigin.PAIRED_BLUETOOTH,
                )
            }
        }
    }

    override fun persistSelection(target: ConnectionTargetId?) {
        if (target == null) {
            store.clearSelection()
        } else {
            store.select(target.value)
        }
    }

    private companion object {
        const val DEVICE_LOOKUP_TIMEOUT_MILLIS = 5_000L
    }
}
