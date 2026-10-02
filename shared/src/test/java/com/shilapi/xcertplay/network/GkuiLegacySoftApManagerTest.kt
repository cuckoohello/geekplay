package com.shilapi.xcertplay.network

import com.shilapi.xcertplay.orchestration.ManualHotspotBand
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.system.GkuiPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GkuiLegacySoftApManagerTest {
    @Before
    fun removeGkuiPackage() {
        shadowOf(RuntimeEnvironment.getApplication().packageManager)
            .removePackage(GkuiPlatform.ECARX_BLUETOOTH_PACKAGE)
    }

    @Test
    fun standardAndroidIsRejectedBeforeAnyLegacySoftApCall() {
        val manager = GkuiLegacySoftApManager(
            context = RuntimeEnvironment.getApplication(),
            fallbackSsid = "Test",
            fallbackPassphrase = "12345678",
            fallbackBand = ManualHotspotBand.AUTO,
            fallbackChannel = 0,
            fallbackSecurity = ManualHotspotSecurity.WPA2,
        )

        val error = assertThrows(WirelessNetworkException::class.java) {
            manager.start(timeoutMillis = 1)
        }

        assertEquals(WirelessNetworkBlocker.UNSUPPORTED, error.blocker)
        assertEquals("GKUI legacy SoftAP is unavailable", error.message)
    }
}
