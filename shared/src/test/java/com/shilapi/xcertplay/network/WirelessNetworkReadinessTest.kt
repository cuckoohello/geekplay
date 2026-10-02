package com.shilapi.xcertplay.network

import android.Manifest
import android.content.Context
import android.net.wifi.WifiManager
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class WirelessNetworkReadinessTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun requiredPermissionFollowsSdkAndHotspotMode() {
        assertTrue(
            WirelessNetworkPermissions.required(
                WirelessHotspotMode.WIFI_P2P,
                sdkInt = 22,
            ).isEmpty(),
        )
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            WirelessNetworkPermissions.required(
                WirelessHotspotMode.WIFI_P2P,
                sdkInt = 23,
            ),
        )
        assertEquals(
            listOf(Manifest.permission.NEARBY_WIFI_DEVICES),
            WirelessNetworkPermissions.required(
                WirelessHotspotMode.WIFI_P2P,
                sdkInt = 33,
            ),
        )
        assertTrue(
            WirelessNetworkPermissions.required(
                WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                sdkInt = 33,
            ).isEmpty(),
        )
    }

    @Test
    fun wifiDirectObservationPreservesEnabledDisabledAndTransitionalStates() {
        val wifi = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val shadow = shadowOf(wifi)

        shadow.setWifiState(WifiManager.WIFI_STATE_DISABLED)
        assertEquals(
            WirelessNetworkObservation(false, "wifi:${WifiManager.WIFI_STATE_DISABLED}"),
            WirelessNetworkReadiness.observe(context, WirelessHotspotMode.WIFI_P2P),
        )

        shadow.setWifiState(WifiManager.WIFI_STATE_ENABLED)
        assertEquals(
            WirelessNetworkObservation(true, "wifi:${WifiManager.WIFI_STATE_ENABLED}"),
            WirelessNetworkReadiness.observe(context, WirelessHotspotMode.WIFI_P2P),
        )

        shadow.setWifiState(WifiManager.WIFI_STATE_ENABLING)
        val transitional =
            WirelessNetworkReadiness.observe(context, WirelessHotspotMode.WIFI_P2P)
        assertNull(transitional.ready)
        assertEquals("wifi:${WifiManager.WIFI_STATE_ENABLING}", transitional.evidence)
    }
}
