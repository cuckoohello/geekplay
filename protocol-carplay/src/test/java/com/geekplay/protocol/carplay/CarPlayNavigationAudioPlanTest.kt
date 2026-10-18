package com.geekplay.protocol.carplay

import com.geekplay.airplay.AirPlayIcon
import com.geekplay.configuration.ProductIdentity
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import com.geekplay.vehicle.status.VehicleChargingConnector
import com.geekplay.vehicle.status.VehicleStatusProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class CarPlayNavigationAudioPlanTest {
    @Test
    fun sharedNavigationPolicyReachesTheEffectiveMediaPlan() {
        val plan = CarPlayPlanCompiler.compile(
            productIdentity = ProductIdentity("Test Product", "test-product"),
            settings = CarPlaySettings(),
            capabilities = CarPlayPlatformCapabilities(
                apiLevel = 29,
                microphoneAvailable = true,
                advancedAudioChannelMappingSupported = true,
            ),
            display = CarPlayDisplayFacts(
                displaySize = DisplaySize(1_280, 720),
                maximumWidthPixels = 1_280,
                maximumHeightPixels = 720,
                safeArea = null,
                icon = AirPlayIcon(1, 1, byteArrayOf(1)),
            ),
            navigationAudioPolicy = NavigationAudioPolicy.DUCK,
        )

        assertEquals(NavigationAudioPolicy.DUCK, plan.media.navigationAudioPolicy)
    }

    @Test
    fun vehicleFactsReachTheIap2EffectivePlan() {
        val vehicleStatus = VehicleStatusProfile(
            chargingConnectors = setOf(VehicleChargingConnector.GB_T),
        )
        val plan = CarPlayPlanCompiler.compile(
            productIdentity = ProductIdentity("Test Product", "test-product"),
            settings = CarPlaySettings(),
            capabilities = CarPlayPlatformCapabilities(
                apiLevel = 29,
                microphoneAvailable = true,
                advancedAudioChannelMappingSupported = true,
            ),
            display = CarPlayDisplayFacts(
                displaySize = DisplaySize(1_280, 720),
                maximumWidthPixels = 1_280,
                maximumHeightPixels = 720,
                safeArea = null,
                icon = AirPlayIcon(1, 1, byteArrayOf(1)),
            ),
            vehicleStatusProfile = vehicleStatus,
        )

        assertEquals(vehicleStatus, plan.runtimeConfig.identification.vehicleStatusProfile)
    }
}
