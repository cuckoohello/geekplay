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

    private fun applicationInfo(flags: Int, enabled: Boolean = true) =
        ApplicationInfo().apply {
            this.flags = flags
            this.enabled = enabled
        }
}
