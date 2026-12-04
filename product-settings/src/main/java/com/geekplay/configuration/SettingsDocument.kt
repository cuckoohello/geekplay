package com.geekplay.configuration

import com.geekplay.projection.ProtocolSettingsSnapshot

data class SettingsDocument(
    val product: ProductSettings,
    val protocol: ProtocolSettingsSnapshot,
    val wirelessAutoConnectDevices: List<WirelessAutoConnectDevice> = emptyList(),
)

data class SettingsDocumentRead(val document: SettingsDocument, val discardedPaths: List<String>)

/** One document and schema; protocol registrations contribute fields, not persistence policies. */
class SettingsDocumentCodec(
    private val defaults: SettingsDocument,
    private val registrations: List<ProtocolSettingsRegistration<*>>,
) {
    val schema = SettingsSchema.ObjectValue(mapOf(
        "schemaVersion" to SettingsSchema.IntegerValue(1, Int.MAX_VALUE),
        "product" to ProductSettingsCodec.schema,
        "protocols" to SettingsSchema.ObjectValue(
            registrations.associate { it.protocolId.value to it.schema },
        ),
        "wirelessAutoConnectDevices" to WirelessAutoConnectDeviceCodec.schema,
    ))

    fun decode(values: Map<String, *>): SettingsDocumentRead {
        val discarded = mutableListOf<String>()
        val accepted = schema.compatibleValues(values, discarded::add)
        val product = ProductSettingsCodec.decode(accepted.objectValue("product"), defaults.product)
        var protocol = defaults.protocol
        val protocols = accepted.objectValue("protocols")
        registrations.forEach { registration ->
            protocol = registration.decodeInto(protocols.objectValue(registration.protocolId.value), protocol).settings
        }
        val devices = WirelessAutoConnectDeviceCodec.decode(accepted.objectValue("wirelessAutoConnectDevices"))
        return SettingsDocumentRead(SettingsDocument(product, protocol, devices), discarded)
    }

    fun encode(value: SettingsDocument): Map<String, Any> = mapOf(
        "schemaVersion" to CURRENT_VERSION,
        "product" to ProductSettingsCodec.encode(value.product),
        "protocols" to registrations.associate { it.protocolId.value to it.encodeFrom(value.protocol) },
        "wirelessAutoConnectDevices" to WirelessAutoConnectDeviceCodec.encode(value.wirelessAutoConnectDevices),
    )

    fun jsonSchema(): Map<String, Any> = schema.jsonSchema() + mapOf(
        "\$schema" to "https://json-schema.org/draft/2020-12/schema",
        "title" to "GeekPlay settings",
        "default" to encode(defaults),
    )

    companion object { const val CURRENT_VERSION = 13 }
}

private fun Map<String, *>.objectValue(key: String): Map<String, *> =
    (this[key] as? Map<*, *>)?.entries?.filter { it.key is String }
        ?.associate { it.key as String to it.value }.orEmpty()
