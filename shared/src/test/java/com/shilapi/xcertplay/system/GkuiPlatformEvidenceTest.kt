package com.shilapi.xcertplay.system

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GkuiPlatformEvidenceTest {
    private val generic = GkuiPlatformEvidence("Phone", "generic", "", "", "", false)

    @Test
    fun recognizesExplicitBuildTokens() {
        listOf(
            generic.copy(product = "GKUI"),
            generic.copy(display = "GKUI19_20260930"),
            generic.copy(fingerprint = "geely/gkui/car:9/release"),
        ).forEach { assertTrue(it.toString(), it.isGkui) }
        listOf("NotGKUI", "gkuiish", "GEELY", "alps", "").forEach {
            assertFalse(it, generic.copy(product = it).isGkui)
        }
    }

    @Test
    fun legacyE01RequiresTheDocumentedDeviceAndSystemBluetoothService() {
        val e01 = generic.copy(model = "E01", device = "GE13QJ", systemEcarxBluetooth = true)
        assertTrue(e01.isGkui)
        assertFalse(e01.copy(systemEcarxBluetooth = false).isGkui)
        assertFalse(e01.copy(device = "generic").isGkui)
        assertFalse(e01.copy(model = "Phone").isGkui)
        assertFalse(generic.copy(systemEcarxBluetooth = true).isGkui)
    }
}
