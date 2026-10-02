package com.shilapi.xcertplay

import com.shilapi.xcertplay.network.WirelessBluetoothDevice
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayTransportPolicyTest {
    @Test
    fun supportsAllIndependentEnablementCombinations() {
        assertEquals(
            CarPlayLaunchMode.DISABLED,
            select(wired = false, wireless = false),
        )
        assertEquals(
            CarPlayLaunchMode.WIRED,
            select(wired = true, wireless = false),
        )
        assertEquals(
            CarPlayLaunchMode.WIRELESS,
            select(wired = false, wireless = true),
        )
        assertEquals(
            CarPlayLaunchMode.WIRELESS,
            select(wired = true, wireless = true),
        )
    }

    @Test
    fun givesAnAttachedWiredIphonePriorityWithoutDisablingWireless() {
        assertEquals(
            CarPlayLaunchMode.WIRED,
            select(wired = true, wireless = true, wiredAttached = true),
        )
    }

    @Test
    fun requiresWirelessConfigurationWhenItIsTheOnlyEnabledTransport() {
        assertEquals(
            CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED,
            select(wired = false, wireless = true, wirelessConfigured = false),
        )
    }

    @Test
    fun wifiDirectDoesNotRequireAStoredHotspotSsid() {
        assertTrue(
            CarPlayTransportPolicy.hasWirelessConfiguration(
                hotspotMode = WirelessHotspotMode.WIFI_P2P,
                bluetoothAddress = "00:11:22:33:44:55",
                hotspotSsid = "",
                hotspotPassphrase = "",
                hotspotSecurity = ManualHotspotSecurity.WPA2,
            ),
        )
        assertTrue(
            CarPlayTransportPolicy.hasWirelessConfiguration(
                hotspotMode = WirelessHotspotMode.GKUI_LEGACY_SOFT_AP,
                bluetoothAddress = "00:11:22:33:44:55",
                hotspotSsid = "",
                hotspotPassphrase = "",
                hotspotSecurity = ManualHotspotSecurity.WPA2,
            ),
        )
        assertFalse(
            CarPlayTransportPolicy.hasWirelessConfiguration(
                hotspotMode = WirelessHotspotMode.MANUAL,
                bluetoothAddress = "00:11:22:33:44:55",
                hotspotSsid = "",
                hotspotPassphrase = "",
                hotspotSecurity = ManualHotspotSecurity.WPA2,
            ),
        )
        assertFalse(
            CarPlayTransportPolicy.hasWirelessConfiguration(
                hotspotMode = WirelessHotspotMode.MANUAL,
                bluetoothAddress = "00:11:22:33:44:55",
                hotspotSsid = "E01",
                hotspotPassphrase = "",
                hotspotSecurity = ManualHotspotSecurity.WPA2,
            ),
        )
        assertTrue(
            CarPlayTransportPolicy.hasWirelessConfiguration(
                hotspotMode = WirelessHotspotMode.MANUAL,
                bluetoothAddress = "00:11:22:33:44:55",
                hotspotSsid = "E01",
                hotspotPassphrase = "12345678",
                hotspotSecurity = ManualHotspotSecurity.WPA2,
            ),
        )
    }

    private fun select(
        wired: Boolean,
        wireless: Boolean,
        wiredAttached: Boolean = false,
        wirelessConfigured: Boolean = true,
    ): CarPlayLaunchMode = CarPlayTransportPolicy.select(
        wiredEnabled = wired,
        wirelessEnabled = wireless,
        wiredIphoneAttached = wiredAttached,
        wirelessConfigured = wirelessConfigured,
    )

    @Test
    fun oneConnectedIphoneIsSelectedWithoutShowingAChoice() {
        val onlyDevice = WirelessBluetoothDevice("AA:BB:CC:DD:EE:01", "Driver iPhone")

        assertEquals(
            onlyDevice,
            CarPlayTransportPolicy.selectWirelessCandidate(
                connectedDevices = listOf(onlyDevice),
                selectedAddress = null,
                rememberedAddress = null,
            ),
        )
    }

    @Test
    fun multipleConnectedIphonesNeedAChoiceUnlessOneWasAlreadySelected() {
        val driver = WirelessBluetoothDevice("AA:BB:CC:DD:EE:01", "Driver iPhone")
        val passenger = WirelessBluetoothDevice("AA:BB:CC:DD:EE:02", "Passenger iPhone")
        val devices = listOf(driver, passenger)

        assertNull(
            CarPlayTransportPolicy.selectWirelessCandidate(
                connectedDevices = devices,
                selectedAddress = null,
                rememberedAddress = null,
            ),
        )
        assertEquals(
            passenger,
            CarPlayTransportPolicy.selectWirelessCandidate(
                connectedDevices = devices,
                selectedAddress = passenger.address.lowercase(),
                rememberedAddress = driver.address,
            ),
        )
        assertEquals(
            driver,
            CarPlayTransportPolicy.selectWirelessCandidate(
                connectedDevices = devices,
                selectedAddress = null,
                rememberedAddress = driver.address.lowercase(),
            ),
        )
    }
}
