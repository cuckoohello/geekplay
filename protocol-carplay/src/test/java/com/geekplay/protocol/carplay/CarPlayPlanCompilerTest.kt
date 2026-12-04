package com.geekplay.protocol.carplay

import com.geekplay.airplay.AirPlayIcon
import com.geekplay.airplay.AirPlayInfoPlist
import com.geekplay.protocol.carplay.settings.CarPlayDock
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.protocol.carplay.settings.WirelessMicrophoneEncoding
import com.geekplay.configuration.ProductIdentity
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.orchestration.CarPlayTransport
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.geekplay.vehicle.audio.AudioOutputRoute
import org.junit.Test

class CarPlayPlanCompilerTest {
    @Test
    fun wirelessMicrophoneChoiceReachesAirPlayWithoutChangingTheMediaPlan() {
        for (method in listOf(CarPlayConnectionMethods.USB, CarPlayConnectionMethods.WIRELESS)) {
            val automatic = compile(CarPlaySettings(), connectionMethod = method)
            val pcm = compile(CarPlaySettings(wirelessMicrophoneEncoding = WirelessMicrophoneEncoding.PCM_ONLY),
                connectionMethod = method)
            assertTrue(automatic.airPlayConfig.microphoneOpusEnabled)
            assertFalse(pcm.airPlayConfig.microphoneOpusEnabled)
            assertEquals(automatic.media, pcm.media)
            assertEquals(automatic.runtimeConfig.transport, pcm.runtimeConfig.transport)
            assertEquals(automatic.runtimeConfig.networkRequest, pcm.runtimeConfig.networkRequest)
        }
    }

    @Test
    fun explicitUserChoiceControlsHevcAndSoftwareDecoderPlans() {
        for (method in listOf(CarPlayConnectionMethods.USB, CarPlayConnectionMethods.WIRELESS)) {
            for (enabled in listOf(false, true)) {
                val plan = compile(CarPlaySettings(hevcEnabled = enabled, hevcSoftwareDecoderEnabled = true), connectionMethod = method)
                assertEquals(enabled, plan.airPlayConfig.hevc)
                assertEquals(enabled, plan.media.preferSoftwareHevcDecoder)
            }
        }
    }

    private val productIdentity = ProductIdentity("Test Product", "test-product")

    @Test
    fun userChannelsReachTheMediaPlanAndAreUnusedInBluetoothMode() {
        val channels = com.geekplay.vehicle.audio.AudioOutputSettings(4, AudioOutputRoute(10, true), AudioOutputRoute(9, true), AudioOutputRoute(6, true))
        for (bluetooth in listOf(false, true)) {
            val plan = CarPlayPlanCompiler.compile(
                productIdentity = productIdentity,
                settings = baseCarPlaySettings().copy(carBluetoothAudioEnabled = bluetooth),
                capabilities = CarPlayPlatformCapabilities(22, true, false),
                display = CarPlayDisplayFacts(DisplaySize(1920, 720), 1920, 720, null, icon()),
                audioOutputs = channels,
            )
            assertEquals(if (bluetooth) com.geekplay.vehicle.audio.AudioOutputSettings() else channels, plan.media.audioOutputs)
        }
    }

    @Test
    fun productListenerUses7749ForBothTransports() {
        for (method in listOf(CarPlayConnectionMethods.USB, CarPlayConnectionMethods.WIRELESS)) {
            val plan = CarPlayPlanCompiler.compile(
                productIdentity = productIdentity,
                settings = baseCarPlaySettings(),
                connectionMethod = method,
                capabilities = CarPlayPlatformCapabilities(22, true, false),
                display = CarPlayDisplayFacts(DisplaySize(1920, 720), 1920, 720, null, icon()),
            )
            assertEquals(7749, plan.airPlayConfig.port)
        }
    }

    @Test
    fun bluetoothModeKeepsDisplayButOffersNoAudioOnWiredAndWirelessCarPlay() {
        for (method in listOf(CarPlayConnectionMethods.USB, CarPlayConnectionMethods.WIRELESS)) {
            val settings = baseCarPlaySettings().copy(
                carBluetoothAudioEnabled = true,
                advancedAudioChannelMapping = true,
                audioPacketCaptureEnabled = true,
            )
            val plan = CarPlayPlanCompiler.compile(
                productIdentity = productIdentity,
                settings = settings,
                connectionMethod = method,
                capabilities = CarPlayPlatformCapabilities(22, true, true),
                display = CarPlayDisplayFacts(DisplaySize(1920, 720), 1920, 720, null, icon()),
            )
            val info = AirPlayInfoPlist.build(plan.airPlayConfig)
            assertTrue(plan.airPlayConfig.disableAudioOutput)
            assertFalse(plan.airPlayConfig.microphone)
            assertFalse(plan.media.microphoneEnabled)
            assertFalse(plan.media.advancedAudioChannelMapping)
            assertFalse(plan.media.audioPacketCaptureEnabled)
            assertFalse(info.containsKey("audioFormats"))
            assertFalse(info.containsKey("audioLatencies"))
            val display = (info["displays"] as List<*>).single() as Map<*, *>
            assertEquals(1920, display["widthPixels"])
            assertEquals(720, display["heightPixels"])
            assertEquals(4, (info["hidDevices"] as List<*>).size)
            val restored = CarPlayPlanCompiler.compile(
                productIdentity = productIdentity,
                settings = settings.copy(carBluetoothAudioEnabled = false),
                connectionMethod = method,
                capabilities = CarPlayPlatformCapabilities(22, true, true),
                display = CarPlayDisplayFacts(DisplaySize(1920, 720), 1920, 720, null, icon()),
            )
            assertTrue(restored.media.microphoneEnabled)
            assertTrue(restored.media.advancedAudioChannelMapping)
            assertTrue(restored.media.audioPacketCaptureEnabled)
            assertTrue(AirPlayInfoPlist.build(restored.airPlayConfig).containsKey("audioFormats"))
        }
    }

    @Test
    fun api21DisablesSoftwareHevcWithoutChangingAResolvedNetwork() {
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
            HeadUnitNetworkRequest(HeadUnitNetworkMode.WIFI_DIRECT),
        )

        assertEquals(
            HeadUnitNetworkMode.WIFI_DIRECT,
            plan.runtimeConfig.networkRequest.mode,
        )
        assertFalse(plan.media.preferSoftwareHevcDecoder)
        assertTrue(plan.media.advancedAudioChannelMapping)
        assertTrue(plan.media.microphoneEnabled)
    }

    @Test
    fun systemHotspotCompilesWithoutEnteringManualCredentialValidation() {
        val plan = compile(
            baseCarPlaySettings(),
            CarPlayPlatformCapabilities(22, true, false),
            HeadUnitNetworkRequest(HeadUnitNetworkMode.SYSTEM_HOTSPOT),
        )
        assertEquals(HeadUnitNetworkMode.SYSTEM_HOTSPOT, plan.runtimeConfig.networkRequest.mode)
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
            HeadUnitNetworkRequest(HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT),
            ConnectionMethodKey(ProtocolId("carplay"), ConnectionMethodId("usb")),
        )

        assertEquals(CarPlayTransport.WIRED, plan.runtimeConfig.transport)
        assertEquals(
            HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT,
            plan.runtimeConfig.networkRequest.mode,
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
    fun displayNegotiationAlwaysUsesTheCurrentRectangularWindow() {
        val plan = CarPlayPlanCompiler.compile(
            productIdentity = productIdentity,
            settings = baseCarPlaySettings(),
            capabilities = CarPlayPlatformCapabilities(26, true, true),
            display = CarPlayDisplayFacts(
                displaySize = DisplaySize(1_920, 1_008),
                maximumWidthPixels = 1_920,
                maximumHeightPixels = 1_920,
                safeArea = null,
                icon = icon(),
            ),
        )

        assertEquals(1_920, plan.airPlayConfig.main.widthPixels)
        assertEquals(1_008, plan.airPlayConfig.main.heightPixels)
        assertEquals(null, plan.airPlayConfig.main.viewAreas)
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
        network: HeadUnitNetworkRequest = HeadUnitNetworkRequest(HeadUnitNetworkMode.WIFI_DIRECT),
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
