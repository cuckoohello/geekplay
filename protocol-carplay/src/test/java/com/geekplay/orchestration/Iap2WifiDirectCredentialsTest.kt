package com.geekplay.orchestration

import com.geekplay.platform.android.network.HeadUnitWifiSecurity
import org.junit.Assert.assertEquals
import org.junit.Test

class Iap2WifiDirectCredentialsTest {
    @Test
    fun preservesCertificateDerivedWifiDirectCredentials() {
        val credentials = iap2WifiDirectCredentials(byteArrayOf(1, 2, 3))

        assertEquals("DIRECT-geekplay7037", credentials.ssid)
        assertEquals("a84fdfcf", credentials.passphrase)
        assertEquals(HeadUnitWifiSecurity.WPA2, credentials.security)
    }
}
