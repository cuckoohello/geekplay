package com.geekplay.platform.android.network

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadUnitNetworkTest {
    @Test
    fun credentialsAndEndpointNeverExposePassphraseInDiagnostics() {
        val credentials = HeadUnitWifiCredentials(
            ssid = "Test",
            passphrase = "supersecret",
            security = HeadUnitWifiSecurity.WPA2,
        )
        val endpoint = HeadUnitNetworkEndpoint(
            credentials = credentials,
            channel = 0,
            frequencyMHz = null,
            bssid = null,
            interfaceName = null,
            hostAddress = null,
            bandLabel = "Auto",
            backend = HeadUnitNetworkBackend.MANUAL_HOTSPOT,
        )

        assertFalse(credentials.toString().contains("supersecret"))
        assertFalse(endpoint.toString().contains("supersecret"))
        assertTrue(endpoint.toString().contains("<redacted>"))
    }

    @Test
    fun manualHotspotRequiresCredentials() {
        assertThrows(IllegalArgumentException::class.java) {
            HeadUnitNetworkRequest(mode = HeadUnitNetworkMode.MANUAL_HOTSPOT)
        }
    }

    @Test
    fun unknownChannelRemainsAuto() {
        val request = HeadUnitNetworkRequest(
            mode = HeadUnitNetworkMode.MANUAL_HOTSPOT,
            credentials = HeadUnitWifiCredentials(
                ssid = "Test",
                passphrase = "",
                security = HeadUnitWifiSecurity.OPEN,
            ),
            band = HeadUnitWifiBand.AUTO,
            channel = 0,
        )

        assertEquals(0, request.channel)
    }

    @Test
    fun androidLeaseClosesBackendExactlyOnce() {
        var closeCalls = 0
        val manager = object : WirelessHotspotManager {
            override fun start(timeoutMillis: Long): WirelessHotspotInfo =
                error("not used")

            override fun close() {
                closeCalls += 1
            }
        }
        val endpoint = HeadUnitNetworkEndpoint(
            credentials = HeadUnitWifiCredentials(
                ssid = "Test",
                passphrase = "",
                security = HeadUnitWifiSecurity.OPEN,
            ),
            channel = 0,
            frequencyMHz = null,
            bssid = null,
            interfaceName = null,
            hostAddress = null,
            bandLabel = "Auto",
            backend = HeadUnitNetworkBackend.MANUAL_HOTSPOT,
        )
        val lease = AndroidHeadUnitNetworkLease(manager, endpoint)

        val first = lease.close()
        val second = lease.close()

        assertSame(first, second)
        assertEquals(1, closeCalls)
        assertEquals(
            setOf(HeadUnitNetworkResource.NETWORK_BACKEND),
            first.releasedResources,
        )
        assertTrue(first.completed)
    }

    @Test
    fun androidLeaseDelegatesPeerChecksOnlyWhileOpen() {
        var peerChecks = 0
        val manager = object : WirelessHotspotManager {
            override fun start(timeoutMillis: Long): WirelessHotspotInfo =
                error("not used")

            override fun hasConnectedPeer(deadline: HeadUnitNetworkDeadline): Boolean {
                peerChecks += 1
                return true
            }

            override fun close() = Unit
        }
        val endpoint = HeadUnitNetworkEndpoint(
            credentials = HeadUnitWifiCredentials(
                ssid = "Test",
                passphrase = "",
                security = HeadUnitWifiSecurity.OPEN,
            ),
            channel = 0,
            frequencyMHz = null,
            bssid = null,
            interfaceName = null,
            hostAddress = null,
            bandLabel = "Auto",
            backend = HeadUnitNetworkBackend.WIFI_DIRECT,
        )
        val lease = AndroidHeadUnitNetworkLease(manager, endpoint)

        assertTrue(lease.hasConnectedPeer(HeadUnitNetworkDeadline.afterMillis(1_000)))
        lease.close()
        assertFalse(lease.hasConnectedPeer(HeadUnitNetworkDeadline.afterMillis(1_000)))
        assertEquals(1, peerChecks)
    }

    @Test
    fun networkPermissionsFollowModeAndApiLevel() {
        assertTrue(
            AndroidNetworkPermissions.required(
                HeadUnitNetworkMode.WIFI_DIRECT,
                sdkInt = 21,
            ).isEmpty(),
        )
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            AndroidNetworkPermissions.required(
                HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT,
                sdkInt = 23,
            ),
        )
        assertEquals(
            listOf(Manifest.permission.NEARBY_WIFI_DEVICES),
            AndroidNetworkPermissions.required(
                HeadUnitNetworkMode.WIFI_DIRECT,
                sdkInt = 33,
            ),
        )
        assertTrue(
            AndroidNetworkPermissions.required(
                HeadUnitNetworkMode.MANUAL_HOTSPOT,
                sdkInt = 33,
            ).isEmpty(),
        )
    }
}
