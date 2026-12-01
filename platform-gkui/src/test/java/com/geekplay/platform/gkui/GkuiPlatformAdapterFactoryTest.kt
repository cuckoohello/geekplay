package com.geekplay.platform.gkui

import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitRuntimeCapabilities
import com.geekplay.vehicle.HeadUnitRuntimeEvidence
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GkuiPlatformAdapterFactoryTest {
    @Test
    fun e01CanMaterializeOnlyTheEnabledSharedAdapters() {
        val resolved = ResolvedHeadUnitProfile(
            profile = GkuiHeadUnitProfiles.GEELY_E01,
            runtime = HeadUnitRuntimeCapabilities(
                evidence = HeadUnitRuntimeEvidence(
                    setOf(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH),
                ),
            ),
        )
        val adapters = GkuiPlatformAdapterFactory.create(
            context = RuntimeEnvironment.getApplication(),
            resolved = resolved,
            enabledCapabilities = setOf(
                HeadUnitCapability.OEM_VOICE_INPUT,
                HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
            ),
        )

        assertNotNull(adapters.wirelessBluetoothFactory)
        assertNull(adapters.networkFactory)
        assertNull(adapters.navigationAudioAdapter)
        assertNotNull(adapters.navigationGuidanceSink)
        assertNull(adapters.diagnosticsProvider)
        assertNull(adapters.vehicleStatusSourceFactory)
        assertNull(adapters.daytimeRunningLightController)
        assertNull(adapters.recoveryBackend)
        assertTrue(adapters.vehicleInputSources.single() is
            com.geekplay.platform.gkui.input.GeelyVoiceInputSource)
    }

    @Test
    fun e01ModelAdaptersRequireTheirEnabledCapabilities() {
        val resolved = ResolvedHeadUnitProfile(
            profile = GkuiHeadUnitProfiles.GEELY_E01,
        )
        val adapters = GkuiPlatformAdapterFactory.create(
            context = RuntimeEnvironment.getApplication(),
            resolved = resolved,
            enabledCapabilities = setOf(
                HeadUnitCapability.OEM_VOICE_INPUT,
                HeadUnitCapability.READ_ONLY_PLATFORM_DIAGNOSTICS,
                HeadUnitCapability.CENTER_CONSOLE_MEDIA_INPUT,
            ),
        )

        assertNotNull(adapters.navigationGuidanceSink)
        assertNotNull(adapters.diagnosticsProvider)
        assertNull(adapters.vehicleStatusProfile)
        assertNull(adapters.vehicleStatusSourceFactory)
        assertNull(adapters.daytimeRunningLightController)
        assertNull(adapters.recoveryBackend)
        assertTrue(adapters.vehicleInputSources.size == 2)
    }

    @Test
    fun everyDeclaredE01CapabilityMaterializesItsSemanticProvider() {
        val profile = GkuiHeadUnitProfiles.GEELY_E01
        val adapters = GkuiPlatformAdapterFactory.create(
            context = RuntimeEnvironment.getApplication(),
            resolved = ResolvedHeadUnitProfile(profile = profile),
            enabledCapabilities = profile.declaredCapabilities,
        )

        assertNotNull(adapters.wirelessBluetoothFactory)
        assertNotNull(adapters.networkFactory)
        assertNotNull(adapters.navigationAudioAdapter)
        assertNotNull(adapters.navigationGuidanceSink)
        assertNotNull(adapters.diagnosticsProvider)
        assertNotNull(adapters.vehicleStatusProfile)
        assertNotNull(adapters.vehicleStatusSourceFactory)
        assertNotNull(adapters.daytimeRunningLightController)
        assertNotNull(adapters.recoveryBackend)
        assertNotNull(adapters.projectionControllerMaintenanceBackend)
        assertTrue(
            adapters.vehicleInputSources.any {
                it is com.geekplay.platform.gkui.input.GeelyVoiceInputSource
            },
        )
        assertTrue(
            adapters.vehicleInputSources.any {
                it is com.geekplay.platform.gkui.input.E01CenterKeyInputSource
            },
        )
    }
}
