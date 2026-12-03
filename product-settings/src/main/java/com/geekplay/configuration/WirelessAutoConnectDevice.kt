package com.geekplay.configuration

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId

/** Enrollment is granted by an established wireless session, never by pairing or discovery. */
data class WirelessAutoConnectDevice(
    val bluetoothAddress: String,
    val name: String,
    val method: ConnectionMethodKey,
) {
    init {
        require(Regex(WirelessAutoConnectDeviceCodec.ADDRESS_PATTERN).matches(bluetoothAddress))
        require(name.isNotBlank() && name.length <= 256)
    }
}

object WirelessAutoConnectDeviceCodec {
    const val ADDRESS_PATTERN = "^([0-9A-F]{2}:){5}[0-9A-F]{2}$"
    val schema = SettingsSchema.ObjectValue(
        properties = emptyMap(),
        patterns = mapOf(ADDRESS_PATTERN to SettingsSchema.ObjectValue(mapOf(
            "name" to SettingsSchema.StringValue(maxLength = 256),
            "protocol" to SettingsSchema.StringValue(pattern = "^[a-z][a-z0-9-]*$", maxLength = 64),
            "method" to SettingsSchema.StringValue(pattern = "^[a-z][a-z0-9-]*$", maxLength = 64),
        ))),
    )

    fun encode(devices: List<WirelessAutoConnectDevice>): Map<String, Any> =
        devices.associate { device ->
            device.bluetoothAddress to mapOf(
                "name" to device.name,
                "protocol" to device.method.protocol.value,
                "method" to device.method.method.value,
            )
        }

    fun decode(values: Map<String, *>): List<WirelessAutoConnectDevice> =
        schema.compatibleValues(values).mapNotNull { (address, value) ->
            val record = value as? Map<*, *> ?: return@mapNotNull null
            val name = (record["name"] as? String)?.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val protocol = record["protocol"] as? String ?: return@mapNotNull null
            val method = record["method"] as? String ?: return@mapNotNull null
            WirelessAutoConnectDevice(address, name, ConnectionMethodKey(ProtocolId(protocol), ConnectionMethodId(method)))
        }
}
