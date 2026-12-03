package com.geekplay

import com.geekplay.airplay.AirPlayIcon
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.HostAppearance
import com.geekplay.protocol.carplay.settings.CarPlaySettings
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
        assertEquals(30, defaults.performance.targetVideoFrameRate)
    }

    @Test
    fun standardAndroidUsesComposedProductIdentityDefaults() {
        val defaults = HostProtocolCatalog.registrations
            .freshInstallProtocolSettings(
                HeadUnitProfiles.STANDARD_ANDROID,
                identity,
            )
            .require(CarPlaySettings.KEY)

        assertEquals(identity.displayName, defaults.manufacturer)
        assertEquals(identity.displayName, defaults.model)
        assertEquals(identity.displayName, defaults.oemLabel)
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
                safeArea = null,
                icon = AirPlayIcon(1, 1, byteArrayOf(1)),
            ),
        )

        assertEquals(identity.displayName, plan.airPlayConfig.manufacturer)
        assertEquals(identity.displayName, plan.airPlayConfig.model)
        assertEquals("Vehicle", plan.airPlayConfig.oemLabel)
    }

    @Test
    fun profilePerformanceDefaultsReachSharedProjectionSettings() {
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
        assertEquals(45, defaults.performance.targetVideoFrameRate)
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
