package com.geekplay

import android.graphics.Bitmap
import com.geekplay.airplay.AirPlayInfoPlist
import com.geekplay.configuration.ProductIdentity
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.protocol.carplay.settings.WirelessMicrophoneEncoding
import com.geekplay.vehicle.DisplaySize
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPlayLaunchRequestFactoryTest {
    @Test
    fun e01DefaultsToPcmMicrophoneButUserCanRestoreAutomaticNegotiation() {
        val profile = requireNotNull(com.geekplay.vehicle.profiles.ShippedHeadUnitProfiles.profileFor(
            com.geekplay.platform.host.HeadUnitBuildIdentity("alps", "NEUSOFT", "E01", "ge13", "GE13QJ", "NEUSOFT/ge13/GE13QJ:5.1/build", "test", 22),
        ))
        val defaults = HostProtocolCatalog.registrations.freshInstallProtocolSettings(profile, productIdentity)
            .require(CarPlaySettings.KEY)
        assertEquals(WirelessMicrophoneEncoding.PCM_ONLY, defaults.wirelessMicrophoneEncoding)
        for (method in listOf(CarPlayConnectionMethods.USB, CarPlayConnectionMethods.WIRELESS)) {
            for (encoding in listOf(defaults.wirelessMicrophoneEncoding, WirelessMicrophoneEncoding.AUTOMATIC)) {
                val request = requireNotNull(factory.create(DisplaySize(1920, 720), facts(method, "carplay:AA:BB:CC:DD:EE:FF")
                    .copy(settings = defaults.copy(wirelessMicrophoneEncoding = encoding))))
                val plan = com.geekplay.protocol.carplay.CarPlayPlanCompiler.compile(productIdentity, request.settings,
                    capabilities = request.capabilities, display = request.display, connectionMethod = method)
                // The controller adds the transport flag when attaching the AirPlay listener.
                val config = plan.airPlayConfig.copy(wirelessAudio = method == CarPlayConnectionMethods.WIRELESS)
                val formats = (AirPlayInfoPlist.build(config)["audioFormats"] as List<*>)
                    .map { it as Map<*, *> }
                val inputs = formats.mapNotNull { it["audioInputFormats"] as? Int }
                assertTrue(inputs.isNotEmpty())
                assertEquals(method == CarPlayConnectionMethods.WIRELESS && encoding == WirelessMicrophoneEncoding.AUTOMATIC,
                    inputs.any { it and 0x70000000 != 0 })
                assertTrue(inputs.all { it and 0x70000000.inv() != 0 })
            }
        }
    }

    @Test
    fun exactE01DefaultsHevcOnButUserChoicesStillReachBothTransportPlans() {
        val profile = requireNotNull(com.geekplay.vehicle.profiles.ShippedHeadUnitProfiles.profileFor(
            com.geekplay.platform.host.HeadUnitBuildIdentity("alps", "NEUSOFT", "E01", "ge13", "GE13QJ", "NEUSOFT/ge13/GE13QJ:5.1/build", "test", 22),
        ))
        val defaults = HostProtocolCatalog.registrations.freshInstallProtocolSettings(profile, productIdentity).require(CarPlaySettings.KEY)
        assertEquals(true, defaults.hevcEnabled)
        val factory = CarPlayLaunchRequestFactory(context, iconProvider, apiLevel = 29)
        for (method in listOf(CarPlayConnectionMethods.USB, CarPlayConnectionMethods.WIRELESS)) {
            for (enabled in listOf(defaults.hevcEnabled, false)) {
                val request = requireNotNull(factory.create(DisplaySize(1920, 720), facts(method, "carplay:AA:BB:CC:DD:EE:FF")
                    .copy(settings = defaults.copy(hevcEnabled = enabled, hevcSoftwareDecoderEnabled = true))))
                val plan = com.geekplay.protocol.carplay.CarPlayPlanCompiler.compile(productIdentity, request.settings,
                    capabilities = request.capabilities, display = request.display, connectionMethod = method)
                assertEquals(enabled, plan.airPlayConfig.hevc)
                assertEquals(enabled, plan.media.preferSoftwareHevcDecoder)
            }
        }
    }

    private val context = RuntimeEnvironment.getApplication().applicationContext
    private val productIdentity = ProductIdentity("Test Product", "test-product")
    private val iconProvider = CarPlayAirPlayIconProvider(
        context = context,
        packagedBytes = { png(32) },
    )
    private val factory = CarPlayLaunchRequestFactory(
        context = context,
        iconProvider = iconProvider,
        apiLevel = 28,
    )

    @Test
    fun wiredRequestDoesNotRequireASelectedWirelessDevice() {
        val request = factory.create(
            displaySize = DisplaySize(1_280, 720),
            facts = facts(
                method = CarPlayConnectionMethods.USB,
                selectedCandidateId = null,
            ),
        )

        assertEquals(CarPlayConnectionMethods.USB, request?.connectionMethod)
        assertNull(request?.preferredWirelessDeviceAddress)
    }

    @Test
    fun wirelessRequestRequiresAndNormalizesCurrentSelection() {
        val absent = factory.create(
            displaySize = DisplaySize(1_280, 720),
            facts = facts(
                method = CarPlayConnectionMethods.WIRELESS,
                selectedCandidateId = null,
            ),
        )
        val selected = factory.create(
            displaySize = DisplaySize(1_280, 720),
            facts = facts(
                method = CarPlayConnectionMethods.WIRELESS,
                selectedCandidateId = "carplay:aa:bb:cc:dd:ee:ff",
            ),
        )

        assertNull(absent)
        assertEquals(
            "AA:BB:CC:DD:EE:FF",
            selected?.preferredWirelessDeviceAddress,
        )
    }

    @Test
    fun maximumDisplayAndCapabilitiesComeFromTypedHostFacts() {
        val request = requireNotNull(
            factory.create(
                displaySize = DisplaySize(1_280, 720),
                facts = facts(
                    method = CarPlayConnectionMethods.USB,
                    selectedCandidateId = null,
                ).copy(
                    microphoneAvailable = false,
                    advancedAudioChannelMappingSupported = true,
                    maximumDisplaySize = DisplaySize(1_920, 1_280),
                ),
            ),
        )

        assertEquals(28, request.capabilities.apiLevel)
        assertEquals(false, request.capabilities.microphoneAvailable)
        assertEquals(true, request.capabilities.advancedAudioChannelMappingSupported)
        assertEquals(1_920, request.display.maximumWidthPixels)
        assertEquals(1_280, request.display.maximumHeightPixels)
    }

    private fun facts(
        method: com.geekplay.projection.ConnectionMethodKey,
        selectedCandidateId: String?,
    ): CarPlayLaunchRequestFacts =
        CarPlayLaunchRequestFacts(
            productIdentity = productIdentity,
            productSettings = testProductSettings(),
            settings = CarPlaySettings(),
            connectionMethod = method,
            selectedCandidateId = selectedCandidateId,
            microphoneAvailable = true,
            advancedAudioChannelMappingSupported = false,
            maximumDisplaySize = null,
        )

    private fun png(side: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        return try {
            ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }
}
