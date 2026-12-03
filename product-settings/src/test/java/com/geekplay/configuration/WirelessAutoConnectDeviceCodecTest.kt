package com.geekplay.configuration

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessAutoConnectDeviceCodecTest {
    private val method = ConnectionMethodKey(ProtocolId("carplay"), ConnectionMethodId("bluetooth-bootstrap"))
    private val device = WirelessAutoConnectDevice("AA:BB:CC:DD:EE:01", "My iPhone", method)

    @Test fun documentRoundTripIncludesSuccessfulDevicesInTheSharedSchema() {
        val defaults = SettingsDocument(testProductSettings(), ProtocolSettingsSnapshot.EMPTY)
        val codec = SettingsDocumentCodec(defaults, emptyList())
        val document = defaults.copy(wirelessAutoConnectDevices = listOf(device))
        val encoded = codec.encode(document)
        assertTrue(codec.schema.accepts(encoded))
        assertEquals(SettingsDocumentCodec.CURRENT_VERSION, encoded["schemaVersion"])
        assertEquals(document, codec.decode(encoded).document)
    }

    @Test fun previousDocumentDoesNotConvertPairingOrSelectionIntoSuccessfulDevices() {
        val defaults = SettingsDocument(testProductSettings(), ProtocolSettingsSnapshot.EMPTY)
        val codec = SettingsDocumentCodec(defaults, emptyList())
        assertTrue(codec.decode(mapOf("schemaVersion" to 8, "product" to emptyMap<String, Any>(),
            "protocols" to emptyMap<String, Any>())).document.wirelessAutoConnectDevices.isEmpty())
    }

    @Test fun invalidAddressesAndIncompleteRecordsAreNotEnrollment() {
        val encoded = WirelessAutoConnectDeviceCodec.encode(listOf(device))
        assertFalse(WirelessAutoConnectDeviceCodec.schema.accepts(mapOf("not-a-bluetooth-address" to encoded.getValue(device.bluetoothAddress))))
        assertTrue(WirelessAutoConnectDeviceCodec.decode(mapOf(device.bluetoothAddress to mapOf("name" to "Paired only"))).isEmpty())
        assertEquals(listOf(device), WirelessAutoConnectDeviceCodec.decode(encoded))
    }
}
