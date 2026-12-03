package com.geekplay.configuration

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import com.geekplay.vehicle.input.VehicleInputCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductSettingsCodecTest {
    @Test
    fun audioChannelsRoundTripEveryAllowedValueWithoutChangingOldDefaults() {
        val defaults = testProductSettings()
        for (channel in 1..20) {
            val channels = com.geekplay.vehicle.audio.AudioOutputChannels(channel, channel, channel, channel)
            val settings = defaults.copy(audio = defaults.audio.copy(channels = channels))
            assertTrue(ProductSettingsCodec.schema.accepts(ProductSettingsCodec.encode(settings)))
            assertEquals(settings, ProductSettingsCodec.decode(ProductSettingsCodec.encode(settings), defaults))
        }
        val codec = SettingsDocumentCodec(SettingsDocument(defaults, com.geekplay.projection.ProtocolSettingsSnapshot.EMPTY), emptyList())
        val previous = codec.decode(mapOf("schemaVersion" to 7, "product" to mapOf("display_fps" to 45)))
        assertEquals(45, previous.document.product.performance.targetVideoFrameRate)
        assertEquals(com.geekplay.vehicle.audio.AudioOutputChannels(), previous.document.product.audio.channels)
        assertTrue(previous.discardedPaths.isEmpty())
        assertEquals(10, codec.encode(previous.document)["schemaVersion"])
        for (invalid in listOf(0, 21, -1)) {
            assertFalse(ProductSettingsCodec.schema.accepts(mapOf("audio_channel.media" to invalid)))
            assertNull(ProductSettingsCodec.decode(mapOf("audio_channel.media" to invalid), defaults).audio.channels.media)
        }
    }
    @Test
    fun returnMethodDefaultsToButtonAndRoundTripsBothChoices() {
        val defaults = testProductSettings()
        assertEquals(ProjectionReturnMethod.SCREEN_BUTTON, ProductSettingsCodec.decode(emptyMap<String, Any>(), defaults).host.returnMethod)
        for (method in ProjectionReturnMethod.entries) {
            val value = defaults.copy(host = defaults.host.copy(returnMethod = method))
            val encoded = ProductSettingsCodec.encode(value)
            assertEquals(method.name, encoded["projection_return_method"])
            assertEquals(value, ProductSettingsCodec.decode(encoded, defaults))
        }
    }

    @Test
    fun frameRateDefaultsTo30AndRoundTripsTheExpandedRange() {
        val defaults = testProductSettings()
        assertEquals(30, ProductSettingsCodec.decode(emptyMap<String, Any>(), defaults).performance.targetVideoFrameRate)
        for (fps in 15..60 step 5) {
            val settings = defaults.copy(performance = defaults.performance.copy(targetVideoFrameRate = fps))
            val encoded = ProductSettingsCodec.encode(settings)
            assertTrue(ProductSettingsCodec.schema.accepts(encoded))
            assertEquals(fps, ProductSettingsCodec.decode(encoded, defaults).performance.targetVideoFrameRate)
        }
        assertEquals(15, defaults.performance.copy(targetVideoFrameRate = 1).normalized().targetVideoFrameRate)
        assertEquals(20, defaults.performance.copy(targetVideoFrameRate = 18).normalized().targetVideoFrameRate)
        assertEquals(60, defaults.performance.copy(targetVideoFrameRate = 100).normalized().targetVideoFrameRate)
    }

    @Test
    fun previousSchemaKeepsAnExplicitFrameRateRatherThanReplacingItWithTheNewDefault() {
        val defaults = SettingsDocument(testProductSettings(), com.geekplay.projection.ProtocolSettingsSnapshot.EMPTY)
        val codec = SettingsDocumentCodec(defaults, emptyList())
        val read = codec.decode(mapOf(
            "schemaVersion" to 5,
            "product" to mapOf("display_fps" to 60),
        ))
        assertEquals(60, read.document.product.performance.targetVideoFrameRate)
        assertTrue(read.discardedPaths.isEmpty())
        assertEquals(10, codec.encode(read.document)["schemaVersion"])
    }

    @Test
    fun voiceKeyTakeoverIsOnePublicSettingAndMissingValuesPreserveTheEnabledDefault() {
        val defaults = testProductSettings()
        assertEquals(true, ProductSettingsCodec.encode(defaults)["voice_key_takeover_enabled"])
        val disabled = defaults.copy(host = defaults.host.copy(voiceKeyTakeoverEnabled = false))
        val encoded = ProductSettingsCodec.encode(disabled)
        assertEquals(false, encoded["voice_key_takeover_enabled"])
        assertEquals(disabled, ProductSettingsCodec.decode(encoded, defaults))
        assertEquals(true, ProductSettingsCodec.decode(encoded - "voice_key_takeover_enabled", defaults).host.voiceKeyTakeoverEnabled)
    }

    @Test
    fun emptyStorageProducesCurrentFreshInstallDefaults() {
        val defaults = testProductSettings()
        val decoded = ProductSettingsCodec.decode(emptyMap<String, Any>(), defaults)

        val settings = decoded
        assertEquals(defaults, settings)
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
                appearance = HostAppearance.DARK,
                debugLogsEnabled = true,
                mediaMetricsEnabled = true,
                returnMethod = ProjectionReturnMethod.THREE_FINGER_SWIPE,
                autoStartOnBoot = true,
                hideTopBar = false,
                hideBottomBar = false,
            ),
            audio = ProjectionAudioSettings(NavigationAudioPolicy.DUCK),
            location = ProjectionLocationSettings(reportingEnabled = true),
            steeringWheel = SteeringWheelSettings(
                listOf(
                    SteeringWheelBinding(321, VehicleInputCommand.MEDIA_NEXT),
                    SteeringWheelBinding(654, VehicleInputCommand.VOICE_ASSISTANT),
                ),
            ),
            performance = ProjectionPerformanceSettings(
                mainMediaAudioBufferDurationMs = 600,
                targetVideoFrameRate = 55,
            ),
            networkModesByMethod = mapOf(
                ConnectionMethodKey(ProtocolId("carplay"), ConnectionMethodId("bluetooth-bootstrap")) to
                    WirelessHotspotMode.WIFI_P2P,
                ConnectionMethodKey(ProtocolId("carlife"), ConnectionMethodId("wifi-direct")) to
                    WirelessHotspotMode.WIFI_P2P,
                ConnectionMethodKey(ProtocolId("carlife"), ConnectionMethodId("hotspot")) to
                    WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
                ConnectionMethodKey(future, ConnectionMethodId("wifi-aware")) to
                    WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            ),
            manualHotspot = ManualHotspotSettings(
                ssid = "Head Unit",
                passphrase = "password",
                band = ManualHotspotBand.GHZ_5,
                channel = 149,
                security = ManualHotspotSecurity.WPA2,
            ),
        )

        val encoded = ProductSettingsCodec.encode(settings)
        val decoded = ProductSettingsCodec.decode(encoded, testProductSettings())

        assertEquals(
            settings.normalized(),
            decoded,
        )
        assertTrue(encoded["location_reporting_enabled"] == true)
        assertEquals("MEDIA_NEXT", encoded["steering_wheel_mapping.321"])
        assertEquals("VOICE_ASSISTANT", encoded["steering_wheel_mapping.654"])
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
            "HEAD_UNIT_HOTSPOT",
            encoded["method_network.android-auto.wifi-aware.mode"],
        )
        assertEquals(
            "Head Unit",
            encoded["manual_hotspot.ssid"],
        )
        assertFalse(encoded.keys.any { it.startsWith("method_network.") && it.endsWith(".ssid") })
        assertEquals("Head Unit", decoded.networkFor(
            ConnectionMethodKey(ProtocolId("carlife"), ConnectionMethodId("hotspot")),
        ).manualHotspotSsid)
        assertFalse(encoded.keys.any { it == "wireless_hotspot_mode" })
        assertFalse(encoded.keys.any { it == "manual_hotspot_ssid" })
        assertFalse(encoded.keys.any { "transport" in it })
        assertFalse(encoded.keys.any { "alias" in it })
    }

    @Test
    fun anExplicitlyEmptySteeringMappingRoundTrips() {
        val settings = testProductSettings(
            steeringWheel = SteeringWheelSettings(emptyList()),
        )

        val decoded = ProductSettingsCodec.decode(
            ProductSettingsCodec.encode(settings),
            testProductSettings(),
        )

        assertTrue(decoded.steeringWheel.keyMappings.isEmpty())
    }

    @Test
    fun incompatibleFieldsFallBackWithoutDiscardingValidSettings() {
        val defaults = testProductSettings()
        val decoded = ProductSettingsCodec.decode(
            mapOf(
                ProductSettingsCodec.KEY_SELECTED_PROTOCOL to "INVALID PROTOCOL",
                "selected_method.carplay" to "usb",
                "host_appearance" to "DARK",
                "display_fps" to 48,
                "location_reporting_enabled" to true,
            ),
            defaults,
        )
        assertEquals(HostAppearance.DARK, decoded.host.appearance)
        assertEquals(defaults.performance, decoded.performance)
        assertEquals(defaults.projection.selectedProtocol, decoded.projection.selectedProtocol)
        assertEquals(ConnectionMethodId("usb"), decoded.projection.methodFor(ProtocolId("carplay")))
        assertTrue(decoded.location.reportingEnabled)
    }

    @Test
    fun currentSettingsPreserveDefaultsForProtocolsAddedByThisInstall() {
        val defaults = testProductSettings()
        val decoded = ProductSettingsCodec.decode(
            mapOf(
                ProductSettingsCodec.KEY_SELECTED_PROTOCOL to "carplay",
                "selected_method.carplay" to "usb",
            ),
            defaults,
        )

        assertEquals(
            ConnectionMethodId("usb"),
            decoded.projection.methodFor(ProtocolId("carplay")),
        )
        assertEquals(
            ConnectionMethodId("wifi-direct"),
            decoded.projection.methodFor(ProtocolId("carlife")),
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
        )
        assertFalse(decoded.projection.isProtocolEnabled(protocol))

        val enabled = disabled.withProtocolEnabled(protocol, true)
        assertTrue(enabled.isProtocolEnabled(protocol))
        assertTrue(enabled.protocolEnabledOverrides.isEmpty())
    }

}
