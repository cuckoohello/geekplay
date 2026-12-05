package com.geekplay.configuration

import com.geekplay.projection.ProtocolSettingsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageStatisticsSettingsTest {
    @Test
    fun defaultsToOnAndPersistsTheOffSwitchWithoutRestartingProjection() {
        val defaults = SettingsDocument(testProductSettings(), ProtocolSettingsSnapshot.EMPTY)
        val codec = SettingsDocumentCodec(defaults, emptyList())
        val old = codec.decode(mapOf("schemaVersion" to 15, "product" to mapOf("debug_logs_enabled" to true)))
        assertTrue(old.document.product.host.usageStatisticsEnabled)
        assertTrue(old.document.product.host.debugLogsEnabled)

        val off = defaults.copy(product = defaults.product.copy(host = defaults.product.host.copy(usageStatisticsEnabled = false)))
        val saved = codec.encode(off)
        assertEquals(false, (saved["product"] as Map<*, *>)["usage_statistics_enabled"])
        assertEquals(off, codec.decode(saved).document)
        assertFalse(evaluateSettingsChange(defaults.product, off.product).restartProjection)
    }
}
