package com.shilapi.xcertplay.network

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class WifiP2pRadioTransitionTest {
    @Test
    fun advertisedDeviceNamePreservesOwnerValueExactly() {
        assertEquals(
            " Android_1234 ",
            resolveWifiP2pAdvertisedDeviceName(
                ownerDeviceName = " Android_1234 ",
                persistedDeviceName = "PersistedName",
                androidId = "abcdef",
            ),
        )
    }

    @Test
    fun advertisedDeviceNameUsesPersistedFrameworkValueWhenOwnerIsBlank() {
        assertEquals(
            "Persisted Name",
            resolveWifiP2pAdvertisedDeviceName(
                ownerDeviceName = " ",
                persistedDeviceName = "Persisted Name",
                androidId = "abcdef",
            ),
        )
    }

    @Test
    fun advertisedDeviceNameUsesGe13AndroidIdDefaultWhenSettingIsAbsent() {
        assertEquals(
            "Android_abcd",
            resolveWifiP2pAdvertisedDeviceName(
                ownerDeviceName = null,
                persistedDeviceName = null,
                androidId = "abcdef0123456789",
            ),
        )
        assertEquals(
            "Android_abc",
            resolveWifiP2pAdvertisedDeviceName(
                ownerDeviceName = null,
                persistedDeviceName = null,
                androidId = "abc",
            ),
        )
    }

    @Test
    fun advertisedDeviceNameDoesNotInventValueForBlankPersistedSetting() {
        assertNull(
            resolveWifiP2pAdvertisedDeviceName(
                ownerDeviceName = null,
                persistedDeviceName = " ",
                androidId = "abcdef0123456789",
            ),
        )
    }

    @Test
    fun advertisedDeviceNameIsMissingWithoutAnyFrameworkSource() {
        assertNull(
            resolveWifiP2pAdvertisedDeviceName(
                ownerDeviceName = null,
                persistedDeviceName = null,
                androidId = " ",
            ),
        )
    }

    @Test
    fun activeLegacySoftApIsDisabledBeforeWifiIsEnabled() {
        val operations = mutableListOf<String>()
        val remaining = ArrayDeque(listOf(12_000L, 9_000L))

        prepareWifiP2pRadio(
            legacySoftApEnabled = true,
            remainingTimeoutMillis = { remaining.removeFirst() },
            disableLegacySoftAp = { timeoutMillis ->
                operations += "disable-ap:$timeoutMillis"
                true
            },
            enableWifi = { timeoutMillis ->
                operations += "enable-wifi:$timeoutMillis"
            },
        )

        assertEquals(listOf("disable-ap:12000", "enable-wifi:9000"), operations)
    }

    @Test
    fun inactiveLegacySoftApDoesNotGetTouched() {
        val operations = mutableListOf<String>()

        prepareWifiP2pRadio(
            legacySoftApEnabled = false,
            remainingTimeoutMillis = { 12_000L },
            disableLegacySoftAp = {
                operations += "disable-ap"
                true
            },
            enableWifi = {
                operations += "enable-wifi"
            },
        )

        assertEquals(listOf("enable-wifi"), operations)
    }

    @Test
    fun failedLegacySoftApShutdownStopsBeforeWifiEnable() {
        var wifiEnableCalls = 0

        val error = assertThrows(WirelessNetworkException::class.java) {
            prepareWifiP2pRadio(
                legacySoftApEnabled = true,
                remainingTimeoutMillis = { 12_000L },
                disableLegacySoftAp = { false },
                enableWifi = { wifiEnableCalls += 1 },
            )
        }

        assertEquals(WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE, error.blocker)
        assertEquals(0, wifiEnableCalls)
    }

    @Test
    fun exhaustedDeadlineAfterSoftApShutdownStopsBeforeWifiEnable() {
        var wifiEnableCalls = 0
        val remaining = ArrayDeque(listOf(12_000L, 0L))

        assertThrows(IOException::class.java) {
            prepareWifiP2pRadio(
                legacySoftApEnabled = true,
                remainingTimeoutMillis = { remaining.removeFirst() },
                disableLegacySoftAp = { true },
                enableWifi = { wifiEnableCalls += 1 },
            )
        }

        assertEquals(0, wifiEnableCalls)
    }

    @Test
    fun originalLegacySoftApIsRestoredAfterWifiDirect() {
        val operations = mutableListOf<String>()

        restoreWifiP2pRadio(
            restoreLegacySoftAp = true,
            disableWifi = {
                operations += "disable-wifi"
                true
            },
            enableLegacySoftAp = {
                operations += "enable-ap"
                true
            },
        )

        assertEquals(listOf("disable-wifi", "enable-ap"), operations)
    }

    @Test
    fun restoreIsSkippedWhenLegacySoftApWasInitiallyDisabled() {
        val operations = mutableListOf<String>()

        restoreWifiP2pRadio(
            restoreLegacySoftAp = false,
            disableWifi = {
                operations += "disable-wifi"
                true
            },
            enableLegacySoftAp = {
                operations += "enable-ap"
                true
            },
        )

        assertEquals(emptyList<String>(), operations)
    }

    @Test
    fun failedWifiShutdownPreventsSoftApRestoreAttempt() {
        var softApEnableCalls = 0

        assertThrows(IOException::class.java) {
            restoreWifiP2pRadio(
                restoreLegacySoftAp = true,
                disableWifi = { false },
                enableLegacySoftAp = {
                    softApEnableCalls += 1
                    true
                },
            )
        }

        assertEquals(0, softApEnableCalls)
    }

    @Test
    fun failedSoftApRestoreIsReported() {
        val error = assertThrows(IOException::class.java) {
            restoreWifiP2pRadio(
                restoreLegacySoftAp = true,
                disableWifi = { true },
                enableLegacySoftAp = { false },
            )
        }

        assertEquals("GKUI SoftAP could not be restored after Wi-Fi Direct", error.message)
    }
}
