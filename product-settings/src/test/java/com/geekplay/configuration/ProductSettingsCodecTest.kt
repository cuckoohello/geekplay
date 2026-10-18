package com.geekplay.configuration

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductSettingsCodecTest {
    @Test
    fun emptyStorageProducesCurrentFreshInstallDefaults() {
        val defaults = testProductSettings()
        val decoded = ProductSettingsCodec.decode(emptyMap<String, Any>(), defaults)

        assertTrue(decoded is ProductSettingsDecodeResult.Reset)
        val settings = (decoded as ProductSettingsDecodeResult.Reset).settings
        assertEquals(defaults, settings)
        assertEquals(HostUiId("geekplay"), settings.host.uiMode)
        assertEquals(
            ConnectionMethodId("bluetooth-bootstrap"),
            settings.projection.methodFor(ProtocolId("carplay")),
        )
        assertEquals(
            ConnectionMethodId("wifi-direct"),
            settings.projection.methodFor(ProtocolId("carlife")),
        )
    }

    @Test
    fun currentSchemaRoundTripsEveryCurrentNamespace() {
        val future = ProtocolId("android-auto")
        val disabled = ConnectionMethodKey(ProtocolId("carlife"), ConnectionMethodId("usb"))
        val disabledProtocol = ProtocolId("carplay")
        val settings = testProductSettings(
            projection = ProjectionSettings(
                selectedProtocol = future,
                selectedMethodByProtocol = mapOf(
                    ProtocolId("carplay") to ConnectionMethodId("bluetooth-bootstrap"),
                    future to ConnectionMethodId("wifi-aware"),
                    ProtocolId("carlife") to ConnectionMethodId("hotspot"),
                ),
                methodEnabledOverrides = mapOf(disabled to false),
                protocolEnabledOverrides = mapOf(disabledProtocol to false),
            ),
            host = HostSettings(
                uiMode = HostUiId("third-dashboard"),
                appearance = HostAppearance.DARK,
                debugLogsEnabled = true,
                mediaMetricsEnabled = true,
                moreGesturesToSettings = true,
                autoStartOnBoot = true,
                hideTopBar = false,
                hideBottomBar = false,
            ),
            audio = ProjectionAudioSettings(NavigationAudioPolicy.DUCK),
            performance = ProjectionPerformanceSettings(
                mainMediaAudioBufferDurationMs = 600,
                targetVideoFrameRate = 55,
            ),
            networkSettingsByMethod = mapOf(
                ConnectionMethodKey(
                    ProtocolId("carplay"),
                    ConnectionMethodId("bluetooth-bootstrap"),
                ) to ProjectionNetworkSettings(),
                ConnectionMethodKey(
                    ProtocolId("carlife"),
                    ConnectionMethodId("wifi-direct"),
                ) to ProjectionNetworkSettings(),
                ConnectionMethodKey(
                    ProtocolId("carlife"),
                    ConnectionMethodId("hotspot"),
                ) to ProjectionNetworkSettings(
                    wirelessHotspotMode = WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
                ),
                ConnectionMethodKey(future, ConnectionMethodId("wifi-aware")) to
                    ProjectionNetworkSettings(
                        wirelessHotspotMode = WirelessHotspotMode.MANUAL,
                        manualHotspotSsid = "Head Unit",
                        manualHotspotPassphrase = "password",
                        manualHotspotBand = ManualHotspotBand.GHZ_5,
                        manualHotspotChannel = 149,
                        manualHotspotSecurity = ManualHotspotSecurity.WPA2,
                    ),
            ),
        )

        val encoded = ProductSettingsCodec.encode(settings)
        val decoded = ProductSettingsCodec.decode(encoded, testProductSettings())

        assertTrue(decoded is ProductSettingsDecodeResult.Current)
        assertEquals(
            settings.normalized(),
            (decoded as ProductSettingsDecodeResult.Current).settings,
        )
        assertEquals(
            "wifi-aware",
            encoded["selected_method.android-auto"],
        )
        assertEquals(
            true,
            encoded["disabled_method.carlife.usb"],
        )
        assertEquals(
            true,
            encoded["disabled_protocol.carplay"],
        )
        assertTrue(encoded.keys.none { it.startsWith("protocol_settings.") })
        assertEquals(
            "MANUAL",
            encoded["method_network.android-auto.wifi-aware.mode"],
        )
        assertEquals(
            "Head Unit",
            encoded["method_network.android-auto.wifi-aware.ssid"],
        )
        assertFalse(encoded.keys.any { it == "wireless_hotspot_mode" })
        assertFalse(encoded.keys.any { it == "manual_hotspot_ssid" })
        assertFalse(encoded.keys.any { "transport" in it })
        assertFalse(encoded.keys.any { "alias" in it })
    }

    @Test
    fun differentSchemaIsDiscardedAsAWhole() {
        val defaults = testProductSettings(
            host = HostSettings(uiMode = HostUiId("xcertplay")),
        )
        val decoded = ProductSettingsCodec.decode(
            mapOf(
                ProductSettingsCodec.KEY_SCHEMA_VERSION to 99,
                ProductSettingsCodec.KEY_UI_ID to "malicious-dashboard",
                ProductSettingsCodec.KEY_SELECTED_PROTOCOL to "hicar",
                "selected_method.hicar" to "wifi-direct",
            ),
            defaults,
        )

        assertTrue(decoded is ProductSettingsDecodeResult.Reset)
        assertEquals(
            defaults.normalized(),
            (decoded as ProductSettingsDecodeResult.Reset).settings,
        )
    }

    @Test
    fun malformedPersistedIdentityResetsTheCurrentInstallAtomically() {
        val defaults = testProductSettings()
        val decoded = ProductSettingsCodec.decode(
            mapOf(
                ProductSettingsCodec.KEY_SCHEMA_VERSION to
                    ProductSettings.CURRENT_SCHEMA_VERSION,
                ProductSettingsCodec.KEY_UI_ID to "INVALID UI",
                ProductSettingsCodec.KEY_SELECTED_PROTOCOL to "INVALID PROTOCOL",
                "selected_method.carplay" to "INVALID METHOD",
                "host_appearance" to "missing",
                "wireless_hotspot_mode" to "missing",
                "manual_hotspot_channel" to -1,
                "display_fps" to 48,
            ),
            defaults,
        )

        assertTrue(decoded is ProductSettingsDecodeResult.Reset)
        assertEquals(
            defaults.normalized(),
            (decoded as ProductSettingsDecodeResult.Reset).settings,
        )
    }

    @Test
    fun currentSettingsPreserveDefaultsForProtocolsAddedByThisInstall() {
        val defaults = testProductSettings()
        val decoded = ProductSettingsCodec.decode(
            mapOf(
                ProductSettingsCodec.KEY_SCHEMA_VERSION to
                    ProductSettings.CURRENT_SCHEMA_VERSION,
                ProductSettingsCodec.KEY_UI_ID to "geekplay",
                ProductSettingsCodec.KEY_SELECTED_PROTOCOL to "carplay",
                "selected_method.carplay" to "usb",
            ),
            defaults,
        ) as ProductSettingsDecodeResult.Current

        assertEquals(
            ConnectionMethodId("usb"),
            decoded.settings.projection.methodFor(ProtocolId("carplay")),
        )
        assertEquals(
            ConnectionMethodId("wifi-direct"),
            decoded.settings.projection.methodFor(ProtocolId("carlife")),
        )
    }

    @Test
    fun projectionSettingsDefensivelyCopyMethodMaps() {
        val protocol = ProtocolId("iccoa")
        val selected = mutableMapOf(
            protocol to ConnectionMethodId("wifi-direct"),
        )
        val disabledMethod = ConnectionMethodKey(protocol, ConnectionMethodId("usb"))
        val enabled = mutableMapOf(disabledMethod to false)
        val settings = ProjectionSettings(
            selectedProtocol = protocol,
            selectedMethodByProtocol = selected,
            methodEnabledOverrides = enabled,
        )

        selected[protocol] = ConnectionMethodId("hotspot")
        enabled.clear()

        assertEquals(ConnectionMethodId("wifi-direct"), settings.methodFor(protocol))
        assertFalse(settings.isMethodEnabled(disabledMethod))
    }

    @Test
    fun enablingMethodRemovesRedundantOverride() {
        val method = ConnectionMethodKey(ProtocolId("carlife"), ConnectionMethodId("usb"))
        val disabled = testProjectionSettings().withMethodEnabled(method, false)
        val enabled = disabled.withMethodEnabled(method, true)

        assertFalse(disabled.isMethodEnabled(method))
        assertTrue(enabled.isMethodEnabled(method))
        assertTrue(enabled.methodEnabledOverrides.isEmpty())
    }

    @Test
    fun protocolEnablementGatesEveryMethodAndRoundTripsWithoutRedundantTrueValues() {
        val protocol = ProtocolId("carlife")
        val wifiDirect = ConnectionMethodKey(protocol, ConnectionMethodId("wifi-direct"))
        val usb = ConnectionMethodKey(protocol, ConnectionMethodId("usb"))
        val disabled = testProjectionSettings().withProtocolEnabled(protocol, false)

        assertFalse(disabled.isProtocolEnabled(protocol))
        assertFalse(disabled.isMethodEnabled(wifiDirect))
        assertFalse(disabled.isMethodEnabled(usb))

        val encoded = ProductSettingsCodec.encode(
            testProductSettings(projection = disabled),
        )
        val decoded = ProductSettingsCodec.decode(
            encoded,
            testProductSettings(),
        ) as ProductSettingsDecodeResult.Current
        assertFalse(decoded.settings.projection.isProtocolEnabled(protocol))

        val enabled = disabled.withProtocolEnabled(protocol, true)
        assertTrue(enabled.isProtocolEnabled(protocol))
        assertTrue(enabled.protocolEnabledOverrides.isEmpty())
    }

}
