package com.geekplay.configuration

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsSnapshot
import org.junit.Assert.*
import org.junit.Test

class AutomaticUpdateCheckSettingsTest {
    private val defaults = ProductSettings(host = HostSettings(), projection = ProjectionSettings(ProtocolId("carplay"),
        mapOf(ProtocolId("carplay") to ConnectionMethodId("wireless"))))

    @Test
    fun automaticCheckDefaultsToEnabledAndRoundTripsTheDisabledSetting() {
        assertTrue(defaults.host.automaticUpdateCheckEnabled)
        val next = defaults.copy(host = defaults.host.copy(automaticUpdateCheckEnabled = false))
        assertEquals(next, ProductSettingsCodec.decode(ProductSettingsCodec.encode(next), defaults))
        assertFalse(evaluateSettingsChange(defaults, next).restartProjection)
    }

    @Test
    fun oldDocumentsRetainCompatibleSettingsAndUseTheDefaultForTheNewField() {
        val codec = SettingsDocumentCodec(SettingsDocument(defaults, ProtocolSettingsSnapshot.EMPTY), emptyList())
        val old = codec.decode(mapOf("schemaVersion" to 9, "product" to mapOf("debug_logs_enabled" to true)))
        assertTrue(old.document.product.host.automaticUpdateCheckEnabled)
        assertTrue(old.document.product.host.debugLogsEnabled)
        assertEquals(SettingsDocumentCodec.CURRENT_VERSION, codec.encode(old.document)["schemaVersion"])
        assertEquals(true, (codec.jsonSchema()["default"] as Map<*, *>)["product"].let { (it as Map<*, *>)["automatic_update_check_enabled"] })
    }
}
