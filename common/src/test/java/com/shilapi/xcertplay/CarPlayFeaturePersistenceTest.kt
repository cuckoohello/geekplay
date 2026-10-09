package com.shilapi.xcertplay

import com.shilapi.xcertplay.airplay.AudioTransportMode
import com.shilapi.xcertplay.carlife.CarLifeTransport
import com.shilapi.xcertplay.media.AudioOutputRoute
import com.shilapi.xcertplay.orchestration.ManualHotspotBand
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class CarPlayFeaturePersistenceTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = context.getSharedPreferences("xcertplay_airplay", 0)

    @Before
    @After
    fun resetPreferences() {
        removeGkuiSystemApp(context)
        preferences.edit()
            .remove("projection_protocol_mode")
            .remove("wired_enabled")
            .remove("wired_projection_mode")
            .remove("wireless_enabled")
            .remove("wireless_projection_mode")
            .remove("wireless_carlife_network_mode")
            .remove("hud_enabled")
            .remove("steering_wheel_siri_enabled")
            .remove("wireless_bluetooth_address")
            .remove("wireless_bluetooth_name")
            .remove("wireless_carlife_bluetooth_address")
            .remove("wireless_carlife_bluetooth_name")
            .remove("wireless_carplay_devices")
            .remove("wireless_carlife_devices")
            .remove("wireless_hotspot_mode")
            .remove("wireless_hotspot_mode_schema")
            .remove("manual_hotspot_ssid")
            .remove("manual_hotspot_passphrase")
            .remove("manual_hotspot_band")
            .remove("manual_hotspot_channel")
            .remove("manual_hotspot_security")
            .remove("manufacturer")
            .remove("model")
            .remove("oem_label")
            .remove("carplay_vehicle_name")
            .remove("media_metrics_enabled")
            .remove("audio_diagnostics_enabled")
            .remove("media_audio_channel")
            .remove("media_audio_stream_type")
            .remove("phone_audio_stream_type")
            .remove("assistant_audio_stream_type")
            .remove("media_audio_transport")
            .remove("phone_audio_transport")
            .remove("main_media_audio_buffer_duration_ms")
            .commit()
    }

    @Test
    fun mainMediaBufferDefaultRangeAndPersistedStepAreConsistent() {
        assertEquals(100, AirPlayPersistence.loadMainMediaAudioBufferDurationMs(context))
        for (value in 100..1000 step 100) {
            AirPlayPersistence.saveMainMediaAudioBufferDurationMs(context, value)
            assertEquals(value, AirPlayPersistence.loadMainMediaAudioBufferDurationMs(context))
            assertEquals(value, preferences.getInt("main_media_audio_buffer_duration_ms", 0))
        }
        AirPlayPersistence.saveMainMediaAudioBufferDurationMs(context, -1)
        assertEquals(100, AirPlayPersistence.loadMainMediaAudioBufferDurationMs(context))
        AirPlayPersistence.saveMainMediaAudioBufferDurationMs(context, 150)
        assertEquals(200, AirPlayPersistence.loadMainMediaAudioBufferDurationMs(context))
        preferences.edit().putInt("main_media_audio_buffer_duration_ms", 5000).commit()
        assertEquals(1000, AirPlayPersistence.loadMainMediaAudioBufferDurationMs(context))
    }

    @Test
    fun audioRouteDefaultsBoundariesAndPersistenceAreIndependent() {
        assertEquals(3, AirPlayPersistence.loadMediaAudioStreamType(context))
        assertEquals(6, AirPlayPersistence.loadPhoneAudioStreamType(context))
        assertEquals(9, AirPlayPersistence.loadAssistantAudioStreamType(context))
        for (streamType in AudioOutputRoute.selectableStreamTypes) {
            AirPlayPersistence.saveMediaAudioStreamType(context, streamType)
            AirPlayPersistence.savePhoneAudioStreamType(context, streamType)
            AirPlayPersistence.saveAssistantAudioStreamType(context, streamType)
            assertEquals(streamType, AirPlayPersistence.loadMediaAudioStreamType(context))
            assertEquals(streamType, AirPlayPersistence.loadPhoneAudioStreamType(context))
            assertEquals(streamType, AirPlayPersistence.loadAssistantAudioStreamType(context))
        }
        for (streamType in listOf(-1, 19, Int.MAX_VALUE)) {
            AirPlayPersistence.saveMediaAudioStreamType(context, streamType)
            AirPlayPersistence.savePhoneAudioStreamType(context, streamType)
            AirPlayPersistence.saveAssistantAudioStreamType(context, streamType)
            assertEquals(3, AirPlayPersistence.loadMediaAudioStreamType(context))
            assertEquals(6, AirPlayPersistence.loadPhoneAudioStreamType(context))
            assertEquals(9, AirPlayPersistence.loadAssistantAudioStreamType(context))
        }
        assertEquals(3, AirPlayPersistence.loadMediaAudioStreamType(context))
    }

    @Test
    fun mediaAndPhoneAudioTransportsDefaultToCarPlayAndPersistIndependently() {
        assertEquals(
            AudioTransportMode.CARPLAY,
            AirPlayPersistence.loadMediaAudioTransport(context),
        )
        assertEquals(
            AudioTransportMode.CARPLAY,
            AirPlayPersistence.loadPhoneAudioTransport(context),
        )

        AirPlayPersistence.saveMediaAudioTransport(context, AudioTransportMode.BLUETOOTH)
        assertEquals(
            AudioTransportMode.BLUETOOTH,
            AirPlayPersistence.loadMediaAudioTransport(context),
        )
        assertEquals(
            AudioTransportMode.CARPLAY,
            AirPlayPersistence.loadPhoneAudioTransport(context),
        )

        AirPlayPersistence.savePhoneAudioTransport(context, AudioTransportMode.BLUETOOTH)
        assertEquals(
            AudioTransportMode.BLUETOOTH,
            AirPlayPersistence.loadMediaAudioTransport(context),
        )
        assertEquals(
            AudioTransportMode.BLUETOOTH,
            AirPlayPersistence.loadPhoneAudioTransport(context),
        )
    }

    @Test
    fun rememberedWirelessCarLifeDevicesAreNormalizedUpdatedAndForgettable() {
        AirPlayPersistence.rememberWirelessCarLifeDevice(
            context,
            WirelessCarLifeDevice("aa-bb-cc-dd-ee-01", "First Android"),
        )
        AirPlayPersistence.rememberWirelessCarLifeDevice(
            context,
            WirelessCarLifeDevice("AA:BB:CC:DD:EE:02", "Second Android"),
        )
        AirPlayPersistence.rememberWirelessCarLifeDevice(
            context,
            WirelessCarLifeDevice("AA:BB:CC:DD:EE:01", "Renamed Android"),
        )
        AirPlayPersistence.saveWirelessCarLifeBluetoothAddress(
            context,
            "AA:BB:CC:DD:EE:01",
        )
        AirPlayPersistence.saveWirelessCarLifeBluetoothName(context, "Renamed Android")

        assertEquals(
            listOf(
                WirelessCarLifeDevice("AA:BB:CC:DD:EE:01", "Renamed Android"),
                WirelessCarLifeDevice("AA:BB:CC:DD:EE:02", "Second Android"),
            ),
            AirPlayPersistence.loadWirelessCarLifeDevices(context),
        )

        AirPlayPersistence.forgetWirelessCarLifeDevice(context, "aa-bb-cc-dd-ee-01")

        assertEquals(
            listOf(WirelessCarLifeDevice("AA:BB:CC:DD:EE:02", "Second Android")),
            AirPlayPersistence.loadWirelessCarLifeDevices(context),
        )
        assertEquals("", AirPlayPersistence.loadWirelessCarLifeBluetoothAddress(context))
        assertEquals("", AirPlayPersistence.loadWirelessCarLifeBluetoothName(context))
    }

    @Test
    fun carLifeDeviceIsRememberedOnlyAfterSuccessfulWifiDirectSession() {
        AirPlayPersistence.saveWirelessCarLifeBluetoothAddress(
            context,
            "AA:BB:CC:DD:EE:02",
        )
        AirPlayPersistence.saveWirelessCarLifeBluetoothName(context, "Honor")

        WirelessCarLifeDeviceRegistry.recordSuccessfulSession(
            context,
            CarLifeTransport.USB_AOA,
        )
        WirelessCarLifeDeviceRegistry.recordSuccessfulSession(
            context,
            CarLifeTransport.WIFI_HOTSPOT,
        )
        assertTrue(AirPlayPersistence.loadWirelessCarLifeDevices(context).isEmpty())

        WirelessCarLifeDeviceRegistry.recordSuccessfulSession(
            context,
            CarLifeTransport.WIFI_DIRECT,
        )
        assertEquals(
            listOf(WirelessCarLifeDevice("AA:BB:CC:DD:EE:02", "Honor")),
            AirPlayPersistence.loadWirelessCarLifeDevices(context),
        )
    }

    @Test
    fun obsoleteMediaRouteIsIgnored() {
        preferences.edit().putInt("media_audio_channel", 8).commit()

        assertEquals(3, AirPlayPersistence.loadMediaAudioStreamType(context))
        assertFalse(preferences.contains("media_audio_stream_type"))
    }

    @Test
    fun mediaDiagnosticsDefaultOffAndPersistIndependently() {
        assertFalse(AirPlayPersistence.loadMediaMetricsEnabled(context))
        assertFalse(AirPlayPersistence.loadAudioDiagnosticsEnabled(context))
        AirPlayPersistence.saveMediaMetricsEnabled(context, true)
        assertTrue(AirPlayPersistence.loadMediaMetricsEnabled(context))
        assertFalse(AirPlayPersistence.loadAudioDiagnosticsEnabled(context))
        AirPlayPersistence.saveAudioDiagnosticsEnabled(context, true)
        AirPlayPersistence.saveMediaMetricsEnabled(context, false)
        assertFalse(AirPlayPersistence.loadMediaMetricsEnabled(context))
        assertTrue(AirPlayPersistence.loadAudioDiagnosticsEnabled(context))
    }

    @Test
    fun defaultsPreserveExistingWiredHudAndSiriBehavior() {
        assertEquals(
            ProjectionProtocolMode.BOTH,
            AirPlayPersistence.loadProjectionProtocolMode(context),
        )
        assertTrue(AirPlayPersistence.loadWiredEnabled(context))
        assertEquals(WiredProjectionMode.BOTH, AirPlayPersistence.loadWiredProjectionMode(context))
        assertFalse(AirPlayPersistence.loadWirelessEnabled(context))
        assertEquals(
            WirelessProjectionMode.CARPLAY,
            AirPlayPersistence.loadWirelessProjectionMode(context),
        )
        assertTrue(AirPlayPersistence.loadHudEnabled(context))
        assertTrue(AirPlayPersistence.loadSteeringWheelSiriEnabled(context))
    }

    @Test
    fun featureSwitchesRoundTripIndependently() {
        installGkuiSystemApp(context)
        AirPlayPersistence.saveProjectionProtocolMode(
            context,
            ProjectionProtocolMode.CARLIFE_ONLY,
        )
        AirPlayPersistence.saveWiredEnabled(context, false)
        AirPlayPersistence.saveWiredProjectionMode(context, WiredProjectionMode.CARPLAY_ONLY)
        AirPlayPersistence.saveWirelessEnabled(context, true)
        AirPlayPersistence.saveWirelessProjectionMode(
            context,
            WirelessProjectionMode.CARLIFE,
        )
        AirPlayPersistence.saveHudEnabled(context, false)
        AirPlayPersistence.saveSteeringWheelSiriEnabled(context, false)

        assertEquals(
            ProjectionProtocolMode.CARLIFE_ONLY,
            AirPlayPersistence.loadProjectionProtocolMode(context),
        )
        assertFalse(AirPlayPersistence.loadWiredEnabled(context))
        assertEquals(
            WiredProjectionMode.CARPLAY_ONLY,
            AirPlayPersistence.loadWiredProjectionMode(context),
        )
        assertTrue(AirPlayPersistence.loadWirelessEnabled(context))
        assertEquals(
            WirelessProjectionMode.CARLIFE,
            AirPlayPersistence.loadWirelessProjectionMode(context),
        )
        assertFalse(AirPlayPersistence.loadHudEnabled(context))
        assertFalse(AirPlayPersistence.loadSteeringWheelSiriEnabled(context))
    }

    @Test
    fun globalProtocolModeConstrainsRoutesWithoutDiscardingTransportPreferences() {
        AirPlayPersistence.saveWiredProjectionMode(context, WiredProjectionMode.CARPLAY_ONLY)
        AirPlayPersistence.saveWirelessProjectionMode(context, WirelessProjectionMode.CARPLAY)

        AirPlayPersistence.saveProjectionProtocolMode(
            context,
            ProjectionProtocolMode.CARLIFE_ONLY,
        )

        assertEquals(
            WiredProjectionMode.CARPLAY_ONLY,
            AirPlayPersistence.loadWiredProjectionMode(context),
        )
        assertEquals(
            WirelessProjectionMode.CARPLAY,
            AirPlayPersistence.loadWirelessProjectionMode(context),
        )
        assertEquals(
            WiredProjectionMode.CARLIFE_ONLY,
            AirPlayPersistence.loadEffectiveWiredProjectionMode(context),
        )
        assertEquals(
            WirelessProjectionMode.CARLIFE,
            AirPlayPersistence.loadEffectiveWirelessProjectionMode(context),
        )

        AirPlayPersistence.saveProjectionProtocolMode(context, ProjectionProtocolMode.BOTH)

        assertEquals(
            WiredProjectionMode.CARPLAY_ONLY,
            AirPlayPersistence.loadEffectiveWiredProjectionMode(context),
        )
        assertEquals(
            WirelessProjectionMode.CARPLAY,
            AirPlayPersistence.loadEffectiveWirelessProjectionMode(context),
        )
    }

    @Test
    fun invalidProjectionProtocolModeFallsBackToBoth() {
        preferences.edit().putString("projection_protocol_mode", "UNKNOWN").commit()

        assertEquals(
            ProjectionProtocolMode.BOTH,
            AirPlayPersistence.loadProjectionProtocolMode(context),
        )
    }

    @Test
    fun invalidWiredProjectionModeFallsBackToBoth() {
        preferences.edit().putString("wired_projection_mode", "UNKNOWN").commit()

        assertEquals(WiredProjectionMode.BOTH, AirPlayPersistence.loadWiredProjectionMode(context))
    }

    @Test
    fun carLifeOnlyWiredModeRoundTripsWithoutChangingLegacyDefault() {
        AirPlayPersistence.saveWiredProjectionMode(context, WiredProjectionMode.CARLIFE_ONLY)

        assertEquals(
            WiredProjectionMode.CARLIFE_ONLY,
            AirPlayPersistence.loadWiredProjectionMode(context),
        )
    }

    @Test
    fun wirelessPreferenceIsNotDiscardedOnNonGkuiSystems() {
        AirPlayPersistence.saveWirelessEnabled(context, true)

        assertTrue(AirPlayPersistence.loadWirelessEnabled(context))
    }

    @Test
    fun invalidWirelessProjectionModeFallsBackToCarPlay() {
        preferences.edit().putString("wireless_projection_mode", "AUTO").commit()

        assertEquals(
            WirelessProjectionMode.CARPLAY,
            AirPlayPersistence.loadWirelessProjectionMode(context),
        )
    }

    @Test
    fun carLifeNetworkModeAndPhoneRemainIndependentFromCarPlay() {
        assertEquals(
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            AirPlayPersistence.loadWirelessCarLifeNetworkMode(context),
        )

        AirPlayPersistence.saveWirelessHotspotMode(
            context,
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
        )
        AirPlayPersistence.saveWirelessCarLifeNetworkMode(
            context,
            WirelessHotspotMode.WIFI_P2P,
        )
        AirPlayPersistence.saveWirelessBluetoothAddress(context, "AA:BB:CC:DD:EE:01")
        AirPlayPersistence.saveWirelessCarLifeBluetoothAddress(
            context,
            "AA:BB:CC:DD:EE:02",
        )

        assertEquals(
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            AirPlayPersistence.loadWirelessHotspotMode(context),
        )
        assertEquals(
            WirelessHotspotMode.WIFI_P2P,
            AirPlayPersistence.loadWirelessCarLifeNetworkMode(context),
        )
        assertEquals(
            "AA:BB:CC:DD:EE:01",
            AirPlayPersistence.loadWirelessBluetoothAddress(context),
        )
        assertEquals(
            "AA:BB:CC:DD:EE:02",
            AirPlayPersistence.loadWirelessCarLifeBluetoothAddress(context),
        )
    }

    @Test
    fun savingManualCarLifeHotspotDoesNotChangeCarPlayNetworkMode() {
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.WIFI_P2P)
        AirPlayPersistence.saveWirelessCarLifeNetworkMode(
            context,
            WirelessHotspotMode.WIFI_P2P,
        )

        AirPlayPersistence.saveAndSelectManualCarLifeHotspot(
            context,
            ssid = "Vehicle Wi-Fi",
            passphrase = "password123",
        )

        assertEquals(
            WirelessHotspotMode.WIFI_P2P,
            AirPlayPersistence.loadWirelessHotspotMode(context),
        )
        assertEquals(
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            AirPlayPersistence.loadWirelessCarLifeNetworkMode(context),
        )
        assertEquals("Vehicle Wi-Fi", AirPlayPersistence.loadManualHotspotSsid(context))
        assertEquals("password123", AirPlayPersistence.loadManualHotspotPassphrase(context))
    }

    @Test
    fun hotspotDefaultsIgnoreObsoleteModesAndCurrentModesRoundTrip() {
        assertEquals(
            WirelessHotspotMode.WIFI_P2P,
            AirPlayPersistence.loadWirelessHotspotMode(context),
        )

        listOf("MANUAL", "GKUI_LEGACY_SOFT_AP", "LOCAL_ONLY_HOTSPOT").forEach { obsoleteMode ->
            preferences.edit().putString("wireless_hotspot_mode", obsoleteMode).commit()
            assertEquals(
                WirelessHotspotMode.WIFI_P2P,
                AirPlayPersistence.loadWirelessHotspotMode(context),
            )
        }

        preferences.edit().remove("wireless_hotspot_mode").commit()
        installGkuiSystemApp(context)
        assertEquals(
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            AirPlayPersistence.loadWirelessHotspotMode(context),
        )

        AirPlayPersistence.saveWirelessHotspotMode(
            context,
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
        )
        assertEquals(
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            AirPlayPersistence.loadWirelessHotspotMode(context),
        )
        assertFalse(preferences.contains("wireless_hotspot_mode_schema"))
    }

    @Test
    fun savingManualHeadUnitHotspotSelectsItWithAutomaticRadioSettings() {
        AirPlayPersistence.saveManualHotspotBand(context, ManualHotspotBand.GHZ_2_4)
        AirPlayPersistence.saveManualHotspotChannel(context, 6)
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.WIFI_P2P)

        AirPlayPersistence.saveAndSelectManualHeadUnitHotspot(
            context,
            ssid = "Vehicle Wi-Fi",
            passphrase = "password123",
        )

        assertEquals("Vehicle Wi-Fi", AirPlayPersistence.loadManualHotspotSsid(context))
        assertEquals("password123", AirPlayPersistence.loadManualHotspotPassphrase(context))
        assertEquals(ManualHotspotSecurity.WPA2, AirPlayPersistence.loadManualHotspotSecurity(context))
        assertEquals(ManualHotspotBand.AUTO, AirPlayPersistence.loadManualHotspotBand(context))
        assertEquals(0, AirPlayPersistence.loadManualHotspotChannel(context))
        assertEquals(
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            AirPlayPersistence.loadWirelessHotspotMode(context),
        )
    }

    @Test
    fun advertisedIdentityFixesBrandAndIgnoresObsoleteIdentityFields() {
        assertAdvertisedIdentity("GeekPlay")

        installGkuiSystemApp(context)
        assertAdvertisedIdentity("GEELY")

        preferences.edit()
            .putString("manufacturer", "Saved Manufacturer")
            .putString("model", "Saved Model")
            .putString("oem_label", "Custom Vehicle")
            .commit()
        removeGkuiSystemApp(context)
        assertAdvertisedIdentity("GeekPlay")
        assertFalse(preferences.contains("carplay_vehicle_name"))
        assertEquals("Saved Manufacturer", preferences.getString("manufacturer", null))
        assertEquals("Saved Model", preferences.getString("model", null))
        assertEquals("Custom Vehicle", preferences.getString("oem_label", null))

        AirPlayPersistence.saveCarPlayVehicleName(context, "  ")
        assertEquals("GeekPlay", AirPlayPersistence.loadCarPlayVehicleName(context))
        installGkuiSystemApp(context)
        assertEquals("GEELY", AirPlayPersistence.loadCarPlayVehicleName(context))

        AirPlayPersistence.saveCarPlayVehicleName(context, "  Family Car  ")
        assertAdvertisedIdentity("Family Car")
    }

    private fun assertAdvertisedIdentity(vehicleName: String) {
        val identity = AirPlayPersistence.loadCarPlayAdvertisedIdentity(context)
        assertEquals(vehicleName, identity.vehicleName)
        assertEquals("GeekPlay", identity.manufacturer)
        assertEquals("GeekPlay", identity.modelIdentifier)
        assertEquals(vehicleName, identity.oemIconLabel)
    }

    @Test
    fun rememberedWirelessDevicesAreNormalizedUpdatedAndOrderedByRecentSuccess() {
        AirPlayPersistence.rememberWirelessCarPlayDevice(
            context,
            WirelessCarPlayDevice("aa-bb-cc-dd-ee-01", "First iPhone"),
        )
        AirPlayPersistence.rememberWirelessCarPlayDevice(
            context,
            WirelessCarPlayDevice("AA:BB:CC:DD:EE:02", "Second iPhone"),
        )
        AirPlayPersistence.rememberWirelessCarPlayDevice(
            context,
            WirelessCarPlayDevice("AA:BB:CC:DD:EE:01", "Renamed iPhone"),
        )

        assertEquals(
            listOf(
                WirelessCarPlayDevice("AA:BB:CC:DD:EE:01", "Renamed iPhone"),
                WirelessCarPlayDevice("AA:BB:CC:DD:EE:02", "Second iPhone"),
            ),
            AirPlayPersistence.loadWirelessCarPlayDevices(context),
        )
    }

    @Test
    fun forgettingWirelessDeviceAlsoClearsItAsTheCurrentTarget() {
        val device = WirelessCarPlayDevice("AA:BB:CC:DD:EE:01", "Road iPhone")
        AirPlayPersistence.rememberWirelessCarPlayDevice(context, device)
        AirPlayPersistence.saveWirelessBluetoothAddress(context, device.address)
        AirPlayPersistence.saveWirelessBluetoothName(context, device.name)

        AirPlayPersistence.forgetWirelessCarPlayDevice(context, device.address)

        assertTrue(AirPlayPersistence.loadWirelessCarPlayDevices(context).isEmpty())
        assertEquals("", AirPlayPersistence.loadWirelessBluetoothAddress(context))
        assertEquals("", AirPlayPersistence.loadWirelessBluetoothName(context))
    }

    @Test
    fun deviceIsRememberedOnlyAfterASuccessfulWirelessSession() {
        AirPlayPersistence.saveWirelessBluetoothAddress(context, "AA:BB:CC:DD:EE:01")
        AirPlayPersistence.saveWirelessBluetoothName(context, "Road iPhone")

        WirelessCarPlayDeviceRegistry.recordSuccessfulSession(
            context,
            CarPlayLaunchMode.WIRED,
        )
        assertTrue(AirPlayPersistence.loadWirelessCarPlayDevices(context).isEmpty())

        WirelessCarPlayDeviceRegistry.recordSuccessfulSession(
            context,
            CarPlayLaunchMode.WIRELESS,
        )
        assertEquals(
            listOf(WirelessCarPlayDevice("AA:BB:CC:DD:EE:01", "Road iPhone")),
            AirPlayPersistence.loadWirelessCarPlayDevices(context),
        )
    }
}
