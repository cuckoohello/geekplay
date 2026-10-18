package com.geekplay.protocol.carplay

import com.geekplay.airplay.AirPlayIcon
import com.geekplay.configuration.ProductIdentity
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayDiagnosticLoggingPlanTest {
    @Test
    fun diagnosticLoggingIsDisabledByDefaultAndPropagatesWhenRequested() {
        assertFalse(compile().runtimeConfig.diagnosticLoggingEnabled)
        assertFalse(compile().airPlayConfig.diagnosticLoggingEnabled)

        val diagnostic = compile(diagnosticLoggingEnabled = true)
        assertTrue(diagnostic.runtimeConfig.diagnosticLoggingEnabled)
        assertTrue(diagnostic.airPlayConfig.diagnosticLoggingEnabled)
    }

    private fun compile(diagnosticLoggingEnabled: Boolean = false): CarPlayEffectivePlan =
        CarPlayPlanCompiler.compile(
            productIdentity = ProductIdentity("Test Product", "test-product"),
            settings = CarPlaySettings(),
            capabilities = CarPlayPlatformCapabilities(
                apiLevel = 26,
                microphoneAvailable = true,
                advancedAudioChannelMappingSupported = true,
            ),
            display = CarPlayDisplayFacts(
                displaySize = DisplaySize(1080, 1792),
                maximumWidthPixels = 1920,
                maximumHeightPixels = 1920,
                safeArea = null,
                icon = AirPlayIcon(1, 1, byteArrayOf(1)),
            ),
            diagnosticLoggingEnabled = diagnosticLoggingEnabled,
        )
}
