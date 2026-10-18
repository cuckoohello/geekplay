package com.geekplay.protocol.carplay

import com.geekplay.airplay.AirPlayIcon
import com.geekplay.airplay.AirPlayInfoPlist
import com.geekplay.protocol.carplay.settings.CarPlayDock
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.configuration.WirelessHotspotMode as SettingsWirelessHotspotMode
import com.geekplay.orchestration.CarPlayTransport
import com.geekplay.orchestration.WirelessHotspotMode
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayPlanCompilerTest {
    private val productIdentity = ProductIdentity("Test Product", "test-product")

    @Test
    fun api21UsesPublicHotspotFallbackAndDisablesSoftwareHevc() {
        val settings = baseCarPlaySettings().copy(
            hevcSoftwareDecoderEnabled = true,
            advancedAudioChannelMapping = true,
        )

        val plan = compile(
            settings,
            CarPlayPlatformCapabilities(
                apiLevel = 21,
                microphoneAvailable = true,
                advancedAudioChannelMappingSupported = true,
            ),
            ProjectionNetworkSettings(
                wirelessHotspotMode = SettingsWirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
            ),
        )

        assertEquals(
            WirelessHotspotMode.WIFI_P2P,
            plan.runtimeConfig.wirelessHotspotMode,
        )
        assertFalse(plan.media.preferSoftwareHevcDecoder)
        assertTrue(plan.media.advancedAudioChannelMapping)
        assertTrue(plan.media.microphoneEnabled)
    }

    @Test
    fun modernPlatformKeepsSupportedRuntimeChoices() {
        val settings = baseCarPlaySettings().copy(
            hevcSoftwareDecoderEnabled = true,
        )

        val plan = compile(
            settings,
            CarPlayPlatformCapabilities(
                apiLevel = 29,
                microphoneAvailable = false,
                advancedAudioChannelMappingSupported = false,
            ),
            ProjectionNetworkSettings(
                wirelessHotspotMode = SettingsWirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
            ),
            ConnectionMethodKey(ProtocolId("carplay"), ConnectionMethodId("usb")),
        )

        assertEquals(CarPlayTransport.WIRED, plan.runtimeConfig.transport)
        assertEquals(
            WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
            plan.runtimeConfig.wirelessHotspotMode,
        )
        assertTrue(plan.media.preferSoftwareHevcDecoder)
        assertFalse(plan.airPlayConfig.microphone)
    }

    @Test
    fun compiledAccessoryIdentityUsesTheComposedProductIdentity() {
        val plan = compile(baseCarPlaySettings())

        assertEquals(productIdentity.displayName, plan.runtimeConfig.label)
        assertEquals(productIdentity.hostName, plan.runtimeConfig.hostName)
        assertEquals(productIdentity.displayName, plan.runtimeConfig.identification.name)
        assertEquals(productIdentity.displayName, plan.airPlayConfig.deviceName)
        assertEquals(CarPlaySettings.DEFAULT_MANUFACTURER, plan.airPlayConfig.manufacturer)
        assertEquals(CarPlaySettings.DEFAULT_MODEL, plan.airPlayConfig.model)
        assertEquals(CarPlaySettings.DEFAULT_OEM_LABEL, plan.airPlayConfig.oemLabel)
    }

    @Test
    fun displayFactsCompileScalingPhysicalSizeAndSafeAreaOnce() {
        val settings = baseCarPlaySettings().copy(displayScaleTenths = 5)
        val display = CarPlayDisplayFacts(
            displaySize = DisplaySize(1_920, 720),
            maximumWidthPixels = 1_920,
            maximumHeightPixels = 720,
            safeArea = DisplayArea(120, 40, 1_800, 680),
            icon = icon(),
        )

        val plan = CarPlayPlanCompiler.compile(
            productIdentity = productIdentity,
            settings = settings,
            capabilities = CarPlayPlatformCapabilities(29, true, false),
            display = display,
        )

        assertEquals(960, plan.airPlayConfig.main.widthPixels)
        assertEquals(360, plan.airPlayConfig.main.heightPixels)
        assertEquals(60, plan.airPlayConfig.main.safeArea?.left)
        assertEquals(20, plan.airPlayConfig.main.safeArea?.top)
        assertEquals(60, plan.airPlayConfig.main.safeArea?.right)
        assertEquals(20, plan.airPlayConfig.main.safeArea?.bottom)
    }

    @Test
    fun fixedDockDeclaresBothLayoutsAndSelectsTheRequestedEdge() {
        val driver = compile(
            baseCarPlaySettings().copy(dock = CarPlayDock.DRIVER_SIDE),
        ).airPlayConfig.main
        val bottom = compile(
            baseCarPlaySettings().copy(dock = CarPlayDock.BOTTOM),
        ).airPlayConfig.main

        assertEquals(2, driver.viewAreas?.size)
        assertEquals(
            listOf(
                AirPlayInfoPlist.DOCK_EDGE_DRIVER_SIDE,
                AirPlayInfoPlist.DOCK_EDGE_BOTTOM,
            ),
            driver.viewAreas?.map { it.dockEdge },
        )
        assertEquals(0, driver.initialViewArea)
        assertEquals(1, bottom.initialViewArea)
    }

    @Test
    fun automaticDockLeavesTheChoiceToCarPlay() {
        val display = compile(
            baseCarPlaySettings().copy(dock = CarPlayDock.AUTOMATIC),
        ).airPlayConfig.main

        assertEquals(null, display.viewAreas)
        assertEquals(0, display.initialViewArea)
    }

    @Test
    fun supportedRotationUsesSquareCanvasAndOrientationViewAreas() {
        val rotation = CarPlayRotationLayout(
            canvasSide = 1_920,
            landscapeArea = DisplaySize(1_920, 1_008),
            portraitArea = DisplaySize(1_122, 1_920),
            initialViewArea = CarPlayRotationLayout.LANDSCAPE_INDEX,
        )
        val plan = CarPlayPlanCompiler.compile(
            productIdentity = productIdentity,
            settings = baseCarPlaySettings(),
            capabilities = CarPlayPlatformCapabilities(26, true, true),
            display = CarPlayDisplayFacts(
                displaySize = DisplaySize(1_920, 1_008),
                maximumWidthPixels = 1_920,
                maximumHeightPixels = 1_008,
                safeArea = null,
                icon = icon(),
                rotationLayout = rotation,
            ),
        )

        assertEquals(1_920, plan.airPlayConfig.main.widthPixels)
        assertEquals(1_920, plan.airPlayConfig.main.heightPixels)
        assertEquals(
            plan.airPlayConfig.main.widthPhysicalMm,
            plan.airPlayConfig.main.heightPhysicalMm,
        )
        assertEquals(
            listOf(DisplaySize(1_920, 1_008), DisplaySize(1_122, 1_920)),
            plan.airPlayConfig.main.viewAreas?.map { DisplaySize(it.width, it.height) },
        )
    }

    @Test
    fun customSafeAreaKeepsOrientationSpecificCanvas() {
        val plan = CarPlayPlanCompiler.compile(
            productIdentity = productIdentity,
            settings = baseCarPlaySettings(),
            capabilities = CarPlayPlatformCapabilities(26, true, true),
            display = CarPlayDisplayFacts(
                displaySize = DisplaySize(1_920, 1_008),
                maximumWidthPixels = 1_920,
                maximumHeightPixels = 1_008,
                safeArea = DisplayArea(10, 10, 1_900, 998),
                icon = icon(),
                rotationLayout = CarPlayRotationLayout(
                    canvasSide = 1_920,
                    landscapeArea = DisplaySize(1_920, 1_008),
                    portraitArea = DisplaySize(1_122, 1_920),
                    initialViewArea = 0,
                ),
            ),
        )

        assertEquals(1_920, plan.airPlayConfig.main.widthPixels)
        assertEquals(1_008, plan.airPlayConfig.main.heightPixels)
        assertEquals(null, plan.airPlayConfig.main.viewAreas)
    }

    @Test
    fun protocolCompilerAcceptsOnlyCarPlaySettings() {
        val settings = baseCarPlaySettings().copy(
            audioPacketCaptureEnabled = true,
        )

        val first = compile(settings)
        val second = compile(settings.copy())

        assertEquals(
            first.runtimeConfig.transport,
            second.runtimeConfig.transport,
        )
        assertEquals(
            first.airPlayConfig.copy(icons = emptyList()),
            second.airPlayConfig.copy(icons = emptyList()),
        )
        val firstIcon = first.airPlayConfig.icons.single()
        val secondIcon = second.airPlayConfig.icons.single()
        assertEquals(firstIcon.widthPixels, secondIcon.widthPixels)
        assertEquals(firstIcon.heightPixels, secondIcon.heightPixels)
        assertTrue(firstIcon.data.contentEquals(secondIcon.data))
        assertEquals(first.media, second.media)
        assertTrue(second.media.audioPacketCaptureEnabled)
    }

    @Test
    fun sharedPerformanceBufferReachesTheMediaPlan() {
        val plan = CarPlayPlanCompiler.compile(
            productIdentity = productIdentity,
            settings = baseCarPlaySettings(),
            capabilities = CarPlayPlatformCapabilities(29, true, true),
            display = CarPlayDisplayFacts(
                displaySize = DisplaySize(1_280, 720),
                maximumWidthPixels = 1_280,
                maximumHeightPixels = 720,
                safeArea = null,
                icon = icon(),
            ),
            mainMediaAudioBufferDurationMs = 400,
            targetVideoFrameRate = 45,
        )

        assertEquals(400, plan.media.mainMediaAudioBufferDurationMs)
        assertEquals(45, plan.airPlayConfig.main.fps)
    }

    private fun compile(
        settings: CarPlaySettings,
        capabilities: CarPlayPlatformCapabilities =
            CarPlayPlatformCapabilities(29, true, true),
        network: ProjectionNetworkSettings = ProjectionNetworkSettings(),
        connectionMethod: ConnectionMethodKey = ConnectionMethodKey(
            ProtocolId("carplay"),
            ConnectionMethodId("bluetooth-bootstrap"),
        ),
    ): CarPlayEffectivePlan = CarPlayPlanCompiler.compile(
        productIdentity = productIdentity,
        settings = settings,
        network = network,
        connectionMethod = connectionMethod,
        capabilities = capabilities,
        display = CarPlayDisplayFacts(
            displaySize = DisplaySize(1_280, 720),
            maximumWidthPixels = 1_280,
            maximumHeightPixels = 720,
            safeArea = null,
            icon = icon(),
        ),
    )

    private fun baseCarPlaySettings(): CarPlaySettings = CarPlaySettings()

    private fun icon(): AirPlayIcon = AirPlayIcon(1, 1, byteArrayOf(1))
}
