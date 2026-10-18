package com.geekplay.platform.android.network

import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessHotspotManagerTest {
    @Test
    fun convertsWifiP2pFrequencyToIap2Channel() {
        assertEquals(1, wifiFrequencyMhzToChannel(2412))
        assertEquals(6, wifiFrequencyMhzToChannel(2437))
        assertEquals(14, wifiFrequencyMhzToChannel(2484))
        assertEquals(36, wifiFrequencyMhzToChannel(5180))
        assertEquals(149, wifiFrequencyMhzToChannel(5745))
        assertEquals(177, wifiFrequencyMhzToChannel(5885))
        assertEquals(1, wifiFrequencyMhzToChannel(5955))
    }

    @Test
    fun rejectsUnsupportedOrInvalidFrequencies() {
        assertNull(wifiFrequencyMhzToChannel(0))
        assertNull(wifiFrequencyMhzToChannel(2413))
        assertNull(wifiFrequencyMhzToChannel(6001))
    }

    @Test
    fun convertsKnownChannelAndBandToFrequency() {
        assertEquals(2412, wifiChannelToFrequencyMhz(1, band = 1))
        assertEquals(5180, wifiChannelToFrequencyMhz(36, band = 2))
        assertEquals(5955, wifiChannelToFrequencyMhz(1, band = 3))
        assertNull(wifiChannelToFrequencyMhz(0, band = 2))
        assertNull(wifiChannelToFrequencyMhz(36, band = null))
    }

    @Test
    fun doesNotReportDesiredChannelWhenAndroidDoesNotExposeOne() {
        assertEquals(
            0,
            observedManualHotspotChannel(
                apChannel = 0,
                connectionFrequencyMHz = null,
                scanFrequencyMHz = null,
                apFrequencyMHz = null,
            ),
        )
    }

    @Test
    fun reportsOnlyAnObservedActiveChannel() {
        assertEquals(
            36,
            observedManualHotspotChannel(
                apChannel = 36,
                connectionFrequencyMHz = null,
                scanFrequencyMHz = null,
                apFrequencyMHz = null,
            ),
        )
        assertEquals(
            44,
            observedManualHotspotChannel(
                apChannel = 0,
                connectionFrequencyMHz = 5220,
                scanFrequencyMHz = null,
                apFrequencyMHz = null,
            ),
        )
    }

    @Test
    fun reusesAnExistingSystemManagedGroupOnApi21To28() {
        assertTrue(
            shouldReuseSystemManagedWifiP2pGroup(
                apiLevel = Build.VERSION_CODES.O,
                groupExists = true,
                isGroupOwner = true,
            ),
        )
        assertFalse(
            shouldReuseSystemManagedWifiP2pGroup(
                apiLevel = Build.VERSION_CODES.O,
                groupExists = true,
                isGroupOwner = false,
            ),
        )
        assertFalse(
            shouldReuseSystemManagedWifiP2pGroup(
                apiLevel = Build.VERSION_CODES.O,
                groupExists = false,
                isGroupOwner = false,
            ),
        )
    }

    @Test
    fun doesNotReuseAGroupWhenConfiguredCredentialsAreSupported() {
        assertFalse(
            shouldReuseSystemManagedWifiP2pGroup(
                apiLevel = Build.VERSION_CODES.Q,
                groupExists = true,
                isGroupOwner = true,
            ),
        )
    }

    @Test
    fun createsAConfiguredGroupWhenNoGroupExists() {
        assertEquals(
            ExistingWifiP2pGroupDecision.CREATE,
            configuredWifiP2pGroupDecision(
                groupExists = false,
                isGroupOwner = false,
                networkName = null,
                passphrase = null,
                frequencyMHz = 0,
                requestedCredentials = configuredCredentials(),
            ),
        )
    }

    @Test
    fun reusesMatchingConfiguredGroupAfterProcessRestart() {
        assertEquals(
            ExistingWifiP2pGroupDecision.REUSE,
            configuredWifiP2pGroupDecision(
                groupExists = true,
                isGroupOwner = true,
                networkName = "DIRECT-geekplay1234",
                passphrase = "12345678",
                frequencyMHz = 5765,
                requestedCredentials = configuredCredentials(),
            ),
        )
    }

    @Test
    fun replacesOwnedConfiguredGroupWhenItsRuntimeStateIsStale() {
        assertEquals(
            ExistingWifiP2pGroupDecision.REPLACE,
            configuredWifiP2pGroupDecision(
                groupExists = true,
                isGroupOwner = true,
                networkName = "DIRECT-geekplay1234",
                passphrase = "stale123",
                frequencyMHz = 5765,
                requestedCredentials = configuredCredentials(),
            ),
        )
        assertEquals(
            ExistingWifiP2pGroupDecision.REPLACE,
            configuredWifiP2pGroupDecision(
                groupExists = true,
                isGroupOwner = false,
                networkName = "DIRECT-geekplay1234",
                passphrase = "12345678",
                frequencyMHz = 5765,
                requestedCredentials = configuredCredentials(),
            ),
        )
        assertEquals(
            ExistingWifiP2pGroupDecision.REPLACE,
            configuredWifiP2pGroupDecision(
                groupExists = true,
                isGroupOwner = true,
                networkName = "DIRECT-geekplay1234",
                passphrase = "12345678",
                frequencyMHz = 2437,
                requestedCredentials = configuredCredentials(),
            ),
        )
    }

    @Test
    fun preservesUnrelatedActiveWifiP2pGroup() {
        assertEquals(
            ExistingWifiP2pGroupDecision.CONFLICT,
            configuredWifiP2pGroupDecision(
                groupExists = true,
                isGroupOwner = true,
                networkName = "DIRECT-other",
                passphrase = "12345678",
                frequencyMHz = 5765,
                requestedCredentials = configuredCredentials(),
            ),
        )
    }

    @Test
    fun resolvesWifiP2pAdvertisedNameBySourcePriority() {
        assertEquals(
            "Group owner",
            resolveWifiP2pAdvertisedDeviceName(
                ownerDeviceName = "Group owner",
                persistedDeviceName = "Persisted name",
                androidId = "12345678",
            ),
        )
        assertEquals(
            "Persisted name",
            resolveWifiP2pAdvertisedDeviceName(
                ownerDeviceName = " ",
                persistedDeviceName = "Persisted name",
                androidId = "12345678",
            ),
        )
        assertEquals(
            "Android_1234",
            resolveWifiP2pAdvertisedDeviceName(
                ownerDeviceName = null,
                persistedDeviceName = " ",
                androidId = "12345678",
            ),
        )
    }

    @Test
    fun resolvesWifiP2pAdvertisedNameForShortOrMissingAndroidId() {
        assertEquals(
            "Android_ab",
            resolveWifiP2pAdvertisedDeviceName(
                ownerDeviceName = null,
                persistedDeviceName = null,
                androidId = "ab",
            ),
        )
        assertNull(
            resolveWifiP2pAdvertisedDeviceName(
                ownerDeviceName = "",
                persistedDeviceName = " ",
                androidId = "",
            ),
        )
    }

    private fun configuredCredentials(): HeadUnitWifiCredentials =
        HeadUnitWifiCredentials(
            ssid = "DIRECT-geekplay1234",
            passphrase = "12345678",
            security = HeadUnitWifiSecurity.WPA2,
        )
}
