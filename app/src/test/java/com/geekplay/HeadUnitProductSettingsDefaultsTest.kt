package com.geekplay

import com.geekplay.airplay.AirPlayIcon
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.HostAppearance
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.protocol.carlife.settings.CarLifeSettings
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ProtocolId
import com.geekplay.protocol.carplay.CarPlayDisplayFacts
import com.geekplay.protocol.carplay.CarPlayPlanCompiler
import com.geekplay.protocol.carplay.CarPlayPlatformCapabilities
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.HeadUnitPerformanceProfile
import com.geekplay.vehicle.HeadUnitPresentationProfile
import com.geekplay.vehicle.HeadUnitProfiles
import org.junit.Assert.assertEquals
import org.junit.Test

class HeadUnitProductSettingsDefaultsTest {
    private val identity = ProductIdentity("Test Product", "test-product")

    @Test
    fun standardAndroidUsesStableWirelessAudioBufferDefault() {
        val defaults = compileHeadUnitProductSettingsDefaults(
            profile = HeadUnitProfiles.STANDARD_ANDROID,
            projection = testProjectionSettings(),

        )

        assertEquals(
            com.geekplay.configuration.ProjectionPerformanceSettings
                .DEFAULT_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS,
            defaults.performance.mainMediaAudioBufferDurationMs,
        )
    }

    @Test
    fun standardAndroidUsesComposedProductIdentityDefaults() {
        val defaults = HostProtocolCatalog.registrations
            .freshInstallProtocolSettings(
                HeadUnitProfiles.STANDARD_ANDROID,
                identity,
            )
            .require(CarPlaySettings.KEY)

        assertEquals(identity.displayName, defaults.oemLabel)
    }

    @Test
    fun profileResolutionStepsReachBothProtocolDefaults() {
        val profile = HeadUnitProfiles.STANDARD_ANDROID.copy(
            video = com.geekplay.vehicle.HeadUnitVideoProfile(
                carPlayResolutionStep = 8,
                carLifeResolutionStep = 7,
            ),
        )

        val protocolDefaults = HostProtocolCatalog.registrations
            .freshInstallProtocolSettings(profile, identity)

        assertEquals(8, protocolDefaults.require(CarPlaySettings.KEY).displayScaleStep)
        assertEquals(7, protocolDefaults.require(CarLifeSettings.KEY).videoScaleStep)
    }

    @Test
    fun profileVehicleNameReachesTheCompiledCarPlayPlan() {
        val profile = HeadUnitProfiles.STANDARD_ANDROID.copy(
            presentation = HeadUnitPresentationProfile("Vehicle"),
        )
        val settings = HostProtocolCatalog.registrations
            .freshInstallProtocolSettings(profile, identity)
            .require(CarPlaySettings.KEY)

        val plan = CarPlayPlanCompiler.compile(
            productIdentity = identity,
            settings = settings,
            capabilities = CarPlayPlatformCapabilities(
                apiLevel = 21,
                microphoneAvailable = true,
                advancedAudioChannelMappingSupported = false,
            ),
            display = CarPlayDisplayFacts(
                displaySize = DisplaySize(1_920, 720),
                maximumWidthPixels = 1_920,
                maximumHeightPixels = 720,
                icon = AirPlayIcon(1, 1, byteArrayOf(1)),
            ),
        )

        assertEquals(identity.displayName, plan.airPlayConfig.manufacturer)
        assertEquals(identity.displayName, plan.airPlayConfig.model)
        assertEquals("Vehicle", plan.airPlayConfig.oemLabel)
    }

    @Test
    fun profileAudioBufferReachesSharedSettings() {
        val profile = HeadUnitProfiles.STANDARD_ANDROID.copy(
            performance = HeadUnitPerformanceProfile(
                mainMediaAudioBufferDurationMs = 400,
                targetVideoFrameRate = 45,
            ),
        )

        val defaults = compileHeadUnitProductSettingsDefaults(
            profile = profile,
            projection = testProjectionSettings(),

        )

        assertEquals(
            400,
            defaults.performance.mainMediaAudioBufferDurationMs,
        )
        assertEquals(
            ConnectionMethodId("bluetooth-bootstrap"),
            defaults.projection.methodFor(ProtocolId("carplay")),
        )
        assertEquals(
            ConnectionMethodId("wifi-direct"),
            defaults.projection.methodFor(ProtocolId("carlife")),
        )
    }

    @Test
    fun profileFrameRateReachesBothProtocolDefaults() {
        val profile = HeadUnitProfiles.STANDARD_ANDROID.copy(
            performance = HeadUnitPerformanceProfile(targetVideoFrameRate = 45),
        )

        val protocolDefaults = HostProtocolCatalog.registrations
            .freshInstallProtocolSettings(profile, identity)

        assertEquals(45, protocolDefaults.require(CarPlaySettings.KEY).targetVideoFrameRate)
        assertEquals(45, protocolDefaults.require(CarLifeSettings.KEY).targetVideoFrameRate)
    }

    @Test
    fun profileCanSelectTheDarkWideScreenDefaultWithoutBindingAUiImplementation() {
        val profile = HeadUnitProfiles.STANDARD_ANDROID.copy(
            presentation = HeadUnitPresentationProfile(
                defaultVehicleName = "Vehicle",
                defaultDarkAppearance = true,
            ),
        )

        val defaults = compileHeadUnitProductSettingsDefaults(
            profile = profile,
            projection = testProjectionSettings(),

        )

        assertEquals(HostAppearance.DARK, defaults.host.appearance)
    }
}
