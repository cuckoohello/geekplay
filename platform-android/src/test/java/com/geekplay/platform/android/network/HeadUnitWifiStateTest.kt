package com.geekplay.platform.android.network

import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 33])
class HeadUnitWifiStateTest {
    @Test
    fun wifiSignalIsOnlyDeliveredWhileWaitingAndOnlyDirectRequiresWifiOn() {
        val app = RuntimeEnvironment.getApplication()
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val adapter = AndroidHeadUnitNetworkAdapter(app, hasManualHotspot = { true }, locationEnabled = { true })
        shadowOf(wifi).setWifiState(WifiManager.WIFI_STATE_DISABLED)
        assertEquals(HeadUnitNetworkReadiness.WIFI_DISABLED, adapter.readiness(HeadUnitNetworkMode.WIFI_DIRECT))
        assertEquals(HeadUnitNetworkReadiness.READY, adapter.readiness(HeadUnitNetworkMode.MANUAL_HOTSPOT))
        assertEquals(HeadUnitNetworkReadiness.READY, adapter.readiness(HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT))

        val states = mutableListOf<HeadUnitNetworkReadiness>()
        val observation = observeHeadUnitWifiState(app) { states += adapter.readiness(HeadUnitNetworkMode.WIFI_DIRECT) }
        shadowOf(wifi).setWifiState(WifiManager.WIFI_STATE_ENABLED)
        app.sendBroadcast(Intent(WifiManager.WIFI_STATE_CHANGED_ACTION))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(HeadUnitNetworkReadiness.READY), states)

        observation.close()
        app.sendBroadcast(Intent(WifiManager.WIFI_STATE_CHANGED_ACTION))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(HeadUnitNetworkReadiness.READY), states)
    }

    @Test
    fun localOnlyHotspotChecksSystemLocationBeforeAndroid33() {
        val app = RuntimeEnvironment.getApplication()
        var location = false
        val adapter = AndroidHeadUnitNetworkAdapter(app, hasManualHotspot = { true }, locationEnabled = { location })
        val expected = if (Build.VERSION.SDK_INT < 33) HeadUnitNetworkReadiness.LOCATION_DISABLED else HeadUnitNetworkReadiness.READY
        assertEquals(expected, adapter.readiness(HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT))
        assertEquals(HeadUnitNetworkReadiness.READY, adapter.readiness(HeadUnitNetworkMode.MANUAL_HOTSPOT))
        location = true
        assertEquals(HeadUnitNetworkReadiness.READY, adapter.readiness(HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT))
    }

    @Test
    fun manualHotspotReadinessFollowsTheHotspotNotStationWifi() {
        val app = RuntimeEnvironment.getApplication()
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
        var hotspot = false
        val adapter = AndroidHeadUnitNetworkAdapter(app, hasManualHotspot = { hotspot })

        shadowOf(wifi).setWifiState(WifiManager.WIFI_STATE_ENABLED)
        assertEquals(HeadUnitNetworkReadiness.MANUAL_HOTSPOT_NOT_READY, adapter.readiness(HeadUnitNetworkMode.MANUAL_HOTSPOT))

        hotspot = true
        shadowOf(wifi).setWifiState(WifiManager.WIFI_STATE_DISABLED)
        assertEquals(HeadUnitNetworkReadiness.READY, adapter.readiness(HeadUnitNetworkMode.MANUAL_HOTSPOT))
        assertEquals(HeadUnitNetworkReadiness.WIFI_DISABLED, adapter.readiness(HeadUnitNetworkMode.WIFI_DIRECT))
    }
}
