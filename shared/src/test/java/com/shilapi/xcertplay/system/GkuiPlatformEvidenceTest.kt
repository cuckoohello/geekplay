package com.shilapi.xcertplay.system

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GkuiPlatformEvidenceTest {
    @Test
    fun platformIdentityEqualsSystemEcarxBluetoothEvidence() {
        assertTrue(GkuiPlatformEvidence(systemEcarxBluetooth = true).isGkui)
        assertFalse(GkuiPlatformEvidence(systemEcarxBluetooth = false).isGkui)
    }

    @Test
    fun onlySystemAndUpdatedSystemApplicationFlagsQualify() {
        assertTrue(
            GkuiPlatform.isSystemApplication(
                applicationInfo(ApplicationInfo.FLAG_SYSTEM),
            ),
        )
        assertTrue(
            GkuiPlatform.isSystemApplication(
                applicationInfo(ApplicationInfo.FLAG_UPDATED_SYSTEM_APP),
            ),
        )
        assertTrue(
            GkuiPlatform.isSystemApplication(
                applicationInfo(
                    ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP,
                    enabled = false,
                ),
            ),
        )
        assertFalse(GkuiPlatform.isSystemApplication(applicationInfo(0)))
    }

    @Test
    fun capabilityProfileEnablesOemFeaturesOnlyForGkui() {
        val gkui = HeadUnitCapabilityResolver.fromGkui(true)
        assertTrue(gkui.isGkui)
        assertTrue(gkui.gocBluetooth)
        assertTrue(gkui.gocFirmwareManagement)
        assertTrue(gkui.e01NavigationAudioPolicy)
        assertTrue(gkui.geelyVoiceKey)
        assertTrue(gkui.legacySoftAp)
        assertTrue(gkui.e01Diagnostics)
        assertTrue(gkui.e01VehicleStatus)

        val standard = HeadUnitCapabilityResolver.fromGkui(false)
        assertFalse(standard.isGkui)
        assertFalse(standard.gocBluetooth)
        assertFalse(standard.gocFirmwareManagement)
        assertFalse(standard.e01NavigationAudioPolicy)
        assertFalse(standard.geelyVoiceKey)
        assertFalse(standard.legacySoftAp)
        assertFalse(standard.e01Diagnostics)
        assertFalse(standard.e01VehicleStatus)
    }

    private fun applicationInfo(flags: Int, enabled: Boolean = true) =
        ApplicationInfo().apply {
            this.flags = flags
            this.enabled = enabled
        }
}
