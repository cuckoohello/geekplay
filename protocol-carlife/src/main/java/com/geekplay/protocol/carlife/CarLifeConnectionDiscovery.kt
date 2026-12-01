package com.geekplay.protocol.carlife

import android.content.Context
import com.geekplay.application.ConnectionDiscoveryProvider
import com.geekplay.application.ConnectionDiscoveryFailure
import com.geekplay.application.ConnectionDiscoveryFailureKind
import com.geekplay.application.ConnectionDiscoveryOutcome
import com.geekplay.application.ConnectionDiscoverySnapshot
import com.geekplay.application.ConnectionDiscoveryTarget
import com.geekplay.application.ConnectionTargetOrigin
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.configuration.manualHotspotValidationError
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothDevice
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
import org.json.JSONArray
import org.json.JSONObject

val CARLIFE_PROTOCOL_ID = ProtocolId("carlife")

object CarLifeConnectionMethods {
    private val USB_ID = ConnectionMethodId("usb")
    private val WIFI_DIRECT_ID = ConnectionMethodId("wifi-direct")
    private val HOTSPOT_ID = ConnectionMethodId("hotspot")

    val USB = ConnectionMethodKey(
        CARLIFE_PROTOCOL_ID,
        USB_ID,
    )
    val WIFI_DIRECT = ConnectionMethodKey(
        CARLIFE_PROTOCOL_ID,
        WIFI_DIRECT_ID,
    )
    val HOTSPOT = ConnectionMethodKey(
        CARLIFE_PROTOCOL_ID,
        HOTSPOT_ID,
    )

    internal fun descriptorMethods(): List<ConnectionMethodDescriptor> =
        listOf(
            ConnectionMethodDescriptor(
                USB_ID,
                ConnectionMethodKind.USB,
                ConnectionInitiation.USB_ATTACH,
            ),
            ConnectionMethodDescriptor(
                WIFI_DIRECT_ID,
                ConnectionMethodKind.WIRELESS,
                ConnectionInitiation.SELECT_DEVICE,
            ),
            ConnectionMethodDescriptor(
                HOTSPOT_ID,
                ConnectionMethodKind.WIRELESS,
                ConnectionInitiation.WAIT_FOR_PHONE,
            ),
        )
}

object CarLifeIntegrationDescriptor {
    val descriptor = ProtocolDescriptor(
        CARLIFE_PROTOCOL_ID,
        CarLifeConnectionMethods.descriptorMethods(),
    )

    fun usbMethod(
        vendorId: Int,
        productId: Int,
        interfaces: List<CarLifeUsbInterfaceIdentity>,
    ): ConnectionMethodId? =
        CarLifeConnectionMethods.USB.method.takeIf {
            CarLifeWiredTransport.isPotentialPhone(
                vendorId = vendorId,
                productId = productId,
                interfaces = interfaces,
            )
        }

    fun networkModes(method: ConnectionMethodId): Set<WirelessHotspotMode> =
        when (method) {
            CarLifeConnectionMethods.WIFI_DIRECT.method ->
                setOf(WirelessHotspotMode.WIFI_P2P)
            CarLifeConnectionMethods.HOTSPOT.method ->
                setOf(
                    WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
                    WirelessHotspotMode.MANUAL,
                )
            else -> emptySet()
        }
}

data class CarLifeConnectionPreferences(
    val projection: ProjectionSettings,
    val network: ProjectionNetworkSettings,
)

fun selectCarLifeConnectionMethod(
    method: ConnectionMethodId,
    projection: ProjectionSettings,
    network: ProjectionNetworkSettings,
    availableHotspotModes: List<WirelessHotspotMode>,
): CarLifeConnectionPreferences? {
    val networkMode = when (method) {
        CarLifeConnectionMethods.WIFI_DIRECT.method ->
            WirelessHotspotMode.WIFI_P2P
        CarLifeConnectionMethods.HOTSPOT.method ->
            network.wirelessHotspotMode
                .takeIf {
                    it != WirelessHotspotMode.WIFI_P2P &&
                        it in availableHotspotModes &&
                        network.isUsableFor(it)
                }
                ?: availableHotspotModes.firstOrNull {
                    it != WirelessHotspotMode.WIFI_P2P &&
                        network.isUsableFor(it)
                }
                ?: return null
        else -> network.wirelessHotspotMode
    }
    return CarLifeConnectionPreferences(
        projection = projection.withMethod(
            ConnectionMethodKey(CARLIFE_PROTOCOL_ID, method),
        ),
        network = network.copy(wirelessHotspotMode = networkMode),
    )
}

fun ProjectionNetworkSettings.hasUsableCarLifeHotspot(
    availableModes: List<WirelessHotspotMode>,
): Boolean =
    availableModes.any { mode ->
        mode != WirelessHotspotMode.WIFI_P2P && isUsableFor(mode)
    }

fun carLifeNetworkModesForApiLevel(apiLevel: Int): List<WirelessHotspotMode> =
    buildList {
        add(WirelessHotspotMode.WIFI_P2P)
        if (apiLevel >= 26) add(WirelessHotspotMode.LOCAL_ONLY_HOTSPOT)
        add(WirelessHotspotMode.MANUAL)
    }

fun canAutoStartCarLife(
    records: List<CarLifeWirelessDeviceRecord>,
    connectedDevices: List<WirelessBluetoothDevice>,
): Boolean {
    val remembered = records
        .asSequence()
        .filter { it.rememberedFromWifi }
        .mapNotNull(CarLifeWirelessDeviceRecord::bluetoothAddress)
        .map(String::uppercase)
        .toSet()
    return connectedDevices.any { it.address.uppercase() in remembered }
}

private fun ProjectionNetworkSettings.isUsableFor(
    mode: WirelessHotspotMode,
): Boolean =
    when (mode) {
        WirelessHotspotMode.WIFI_P2P -> true
        WirelessHotspotMode.LOCAL_ONLY_HOTSPOT -> true
        WirelessHotspotMode.MANUAL -> manualHotspotIsUsable()
    }

private fun ProjectionNetworkSettings.manualHotspotIsUsable(): Boolean =
    manualHotspotValidationError() == null

data class CarLifeWirelessDeviceRecord(
    val id: String,
    val name: String,
    val bluetoothAddress: String?,
    val lastKnownIp: String?,
    val lastSeenAtMillis: Long,
    val rememberedFromWifi: Boolean,
)

class CarLifeWirelessDeviceStore(
    context: Context,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun records(): List<CarLifeWirelessDeviceRecord> =
        decode(preferences.getString(KEY_RECORDS, null))
            .sortedWith(
                compareByDescending<CarLifeWirelessDeviceRecord> {
                    it.rememberedFromWifi
                }.thenByDescending(CarLifeWirelessDeviceRecord::lastSeenAtMillis)
                    .thenBy { it.name.lowercase() },
            )

    fun selectedId(): String? = preferences.getString(KEY_SELECTED_ID, null)

    fun select(id: String?) {
        val persisted = preferences.edit().apply {
            if (id == null) remove(KEY_SELECTED_ID) else putString(KEY_SELECTED_ID, id)
        }.commit()
        check(persisted) { "Could not persist wireless CarLife device selection" }
    }

    fun rememberWifiSession(
        name: String?,
        bluetoothAddress: String?,
        phoneAddress: String,
    ): CarLifeWirelessDeviceRecord {
        val normalizedBluetooth = bluetoothAddress
            ?.let(::normalizeWirelessBluetoothAddress)
        val existing = records().firstOrNull { record ->
            normalizedBluetooth != null &&
                record.bluetoothAddress == normalizedBluetooth ||
                record.lastKnownIp == phoneAddress
        }
        val id = existing?.id
            ?: normalizedBluetooth?.let { "bt:$it" }
            ?: "wifi:$phoneAddress"
        val record = CarLifeWirelessDeviceRecord(
            id = id,
            name = name?.trim()?.takeIf(String::isNotEmpty)
                ?: existing?.name
                ?: phoneAddress,
            bluetoothAddress = normalizedBluetooth ?: existing?.bluetoothAddress,
            lastKnownIp = phoneAddress,
            lastSeenAtMillis = nowMillis(),
            rememberedFromWifi = true,
        )
        val next = (records().filterNot { it.id == id } + record)
            .sortedByDescending(CarLifeWirelessDeviceRecord::lastSeenAtMillis)
            .take(MAX_RECORDS)
        preferences.edit()
            .putString(KEY_RECORDS, encode(next))
            .putString(KEY_SELECTED_ID, record.id)
            .apply()
        return record
    }

    fun candidates(
        pairedDevices: List<WirelessBluetoothDevice>,
    ): List<CarLifeWirelessDeviceRecord> =
        mergeCarLifeWirelessCandidates(records(), pairedDevices)

    fun wifiDirectCandidates(): List<CarLifeWirelessDeviceRecord> =
        records().filter { it.bluetoothAddress != null }

    private fun encode(records: List<CarLifeWirelessDeviceRecord>): String =
        JSONArray().apply {
            records.forEach { record ->
                put(
                    JSONObject()
                        .put(JSON_ID, record.id)
                        .put(JSON_NAME, record.name)
                        .put(JSON_BLUETOOTH_ADDRESS, record.bluetoothAddress)
                        .put(JSON_PHONE_ADDRESS, record.lastKnownIp)
                        .put(JSON_LAST_SEEN, record.lastSeenAtMillis)
                        .put(JSON_REMEMBERED_FROM_WIFI, record.rememberedFromWifi),
                )
            }
        }.toString()

    private fun decode(serialized: String?): List<CarLifeWirelessDeviceRecord> {
        if (serialized.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(serialized)
            buildList {
                for (index in 0 until array.length()) {
                    val value = array.optJSONObject(index) ?: continue
                    val id = value.optString(JSON_ID).takeIf(String::isNotBlank) ?: continue
                    add(
                        CarLifeWirelessDeviceRecord(
                            id = id,
                            name = value.optString(JSON_NAME).ifBlank { id },
                            bluetoothAddress = value.optNullableString(
                                JSON_BLUETOOTH_ADDRESS,
                            )?.let(::normalizeWirelessBluetoothAddress),
                            lastKnownIp = value.optNullableString(JSON_PHONE_ADDRESS),
                            lastSeenAtMillis = value.optLong(JSON_LAST_SEEN, 0L),
                            rememberedFromWifi =
                                value.optBoolean(JSON_REMEMBERED_FROM_WIFI, true),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun JSONObject.optNullableString(key: String): String? =
        optString(key).takeIf { it.isNotBlank() && it != "null" }

    private companion object {
        const val PREFERENCES_NAME = "geekplay_v1_carlife_wireless_devices"
        const val KEY_RECORDS = "records"
        const val KEY_SELECTED_ID = "selected_id"
        const val JSON_ID = "id"
        const val JSON_NAME = "name"
        const val JSON_BLUETOOTH_ADDRESS = "bluetooth_address"
        const val JSON_PHONE_ADDRESS = "phone_address"
        const val JSON_LAST_SEEN = "last_seen_at"
        const val JSON_REMEMBERED_FROM_WIFI = "remembered_from_wifi"
        const val MAX_RECORDS = 12
    }
}

fun mergeCarLifeWirelessCandidates(
    remembered: List<CarLifeWirelessDeviceRecord>,
    pairedDevices: List<WirelessBluetoothDevice>,
): List<CarLifeWirelessDeviceRecord> {
    val byId = LinkedHashMap<String, CarLifeWirelessDeviceRecord>()
    remembered
        .filter { it.bluetoothAddress != null }
        .forEach { record -> byId[record.id] = record }
    pairedDevices.forEach { device ->
        val address = normalizeWirelessBluetoothAddress(device.address) ?: return@forEach
        val existing = remembered.firstOrNull { it.bluetoothAddress == address }
        val id = existing?.id ?: "bt:$address"
        byId[id] = CarLifeWirelessDeviceRecord(
            id = id,
            name = existing?.name?.takeIf(String::isNotBlank)
                ?: device.name.takeIf(String::isNotBlank)
                ?: address,
            bluetoothAddress = address,
            lastKnownIp = existing?.lastKnownIp,
            lastSeenAtMillis = existing?.lastSeenAtMillis ?: 0L,
            rememberedFromWifi = existing?.rememberedFromWifi == true,
        )
    }
    return byId.values.sortedWith(
        compareByDescending<CarLifeWirelessDeviceRecord> {
            it.rememberedFromWifi
        }.thenByDescending(CarLifeWirelessDeviceRecord::lastSeenAtMillis)
            .thenBy { it.name.lowercase() },
    )
}

class AndroidCarLifeConnectionDiscoveryProvider(
    context: Context,
    private val bluetoothFactory: WirelessBluetoothAdapterFactory,
    private val store: CarLifeWirelessDeviceStore,
) : ConnectionDiscoveryProvider {
    private val appContext = context.applicationContext

    override val method: ConnectionMethodKey = CarLifeConnectionMethods.WIFI_DIRECT

    override fun cachedTargets(): List<ConnectionDiscoveryTarget> =
        store.wifiDirectCandidates().map(CarLifeWirelessDeviceRecord::toDiscoveryTarget)

    override fun selectedTarget(): ConnectionTargetId? =
        store.selectedId()?.let(::ConnectionTargetId)

    override fun discover(
        isCancelled: () -> Boolean,
    ): ConnectionDiscoveryOutcome {
        if (isCancelled()) return ConnectionDiscoveryOutcome.Cancelled
        val outcome = bluetoothFactory.create(appContext).use { adapter ->
            val readiness = adapter.readiness()
            val devices =
                if (readiness == WirelessBluetoothReadiness.READY) {
                    adapter.devices(
                        DEVICE_LOOKUP_TIMEOUT_MILLIS,
                        WirelessBluetoothServiceEndpoints.SERIAL_PORT,
                    )
                } else {
                    emptyList()
                }
            carLifeBluetoothDiscoveryOutcome(
                readiness = readiness,
                records = store.candidates(devices)
                    .map(CarLifeWirelessDeviceRecord::toDiscoveryTarget),
            )
        }
        if (isCancelled()) return ConnectionDiscoveryOutcome.Cancelled
        return outcome
    }

    override fun persistSelection(target: ConnectionTargetId?) {
        store.select(target?.value)
    }

    private companion object {
        const val DEVICE_LOOKUP_TIMEOUT_MILLIS = 5_000L
    }
}

internal fun carLifeBluetoothDiscoveryOutcome(
    readiness: WirelessBluetoothReadiness,
    records: List<ConnectionDiscoveryTarget>,
): ConnectionDiscoveryOutcome =
    when (readiness) {
        WirelessBluetoothReadiness.READY ->
            ConnectionDiscoveryOutcome.Completed(records)
        WirelessBluetoothReadiness.DISABLED ->
            ConnectionDiscoveryOutcome.Failed(
                ConnectionDiscoveryFailure(
                    kind = ConnectionDiscoveryFailureKind.SETUP_REQUIRED,
                    code = "bluetooth-disabled",
                ),
            )
        WirelessBluetoothReadiness.UNAVAILABLE ->
            ConnectionDiscoveryOutcome.Failed(
                ConnectionDiscoveryFailure(
                    kind = ConnectionDiscoveryFailureKind.UNAVAILABLE,
                    code = "bluetooth-unavailable",
                ),
            )
    }

private fun CarLifeWirelessDeviceRecord.toDiscoveryTarget(): ConnectionDiscoveryTarget =
    ConnectionDiscoveryTarget(
        id = ConnectionTargetId(id),
        deviceName = name,
        origin =
            if (rememberedFromWifi) {
                ConnectionTargetOrigin.REMEMBERED_NETWORK
            } else {
                ConnectionTargetOrigin.PAIRED_BLUETOOTH
            },
        endpointHint = lastKnownIp,
    )

fun ConnectionDiscoverySnapshot.toCarLifeWirelessRecords(
    remembered: List<CarLifeWirelessDeviceRecord>,
): List<CarLifeWirelessDeviceRecord> {
    val rememberedById = remembered.associateBy(CarLifeWirelessDeviceRecord::id)
    return targets.map { target ->
        rememberedById[target.id.value] ?: CarLifeWirelessDeviceRecord(
            id = target.id.value,
            name = target.deviceName,
            bluetoothAddress = target.id.value
                .removePrefix("bt:")
                .let(::normalizeWirelessBluetoothAddress),
            lastKnownIp = target.endpointHint,
            lastSeenAtMillis = 0,
            rememberedFromWifi =
                target.origin == ConnectionTargetOrigin.REMEMBERED_NETWORK,
        )
    }
}
