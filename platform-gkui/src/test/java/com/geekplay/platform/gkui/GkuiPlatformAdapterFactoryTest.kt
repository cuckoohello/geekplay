package com.geekplay.platform.gkui

import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitRuntimeCapabilities
import com.geekplay.vehicle.HeadUnitRuntimeEvidence
import com.geekplay.vehicle.HeadUnitVariantId
import com.geekplay.platform.host.compileHeadUnitPlatformPlan
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import org.junit.Assert.assertNotNull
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
class GkuiPlatformAdapterFactoryTest {
    @Test
    fun declaredCompatibleE01VariantReusesTheCompletePlatformComposition() {
        val profile = e01Profile.copy(
            identity = e01Profile.identity.copy(variant = HeadUnitVariantId("compatible-firmware")),
        )
        val resolved = ResolvedHeadUnitProfile(
            profile,
            HeadUnitRuntimeCapabilities(
                GkuiRuntimeVerifier.runtimeEvidence(
                    profile,
                    GkuiHeadUnitEvidence(
                        softApReflectionAvailable = true,
                        systemSettingsWritable = true,
                        rpcServiceAvailable = true,
                        extraUtilsServiceAvailable = true,
                    ),
                ),
            ),
        )
        val plan = compileHeadUnitPlatformPlan(resolved, GkuiHeadUnitPlatformRegistration)
        assertEquals(profile.declaredCapabilities, plan.enabledCapabilities)
        val platform = GkuiHeadUnitPlatformRegistration.materialize(
            RuntimeEnvironment.getApplication(),
            plan,
            com.geekplay.recovery.ProjectionRecoveryProtocolSupportCatalog.EMPTY,
        )
        assertNotNull(platform.vehicle.statusSourceFactory)
        assertNotNull(platform.vehicle.daytimeRunningLightController)
        assertNotNull(platform.projection.controllerMaintenanceBackend)
        assertNotNull(platform.projection.navigationGuidanceSink)
        assertEquals(9, platform.projection.speechAudioRoutes.assistant)
        assertEquals(6, platform.projection.speechAudioRoutes.phone)
        assertEquals(2, platform.vehicle.inputSources.size)
    }

    @Test
    fun e01CanMaterializeOnlyTheEnabledSharedAdapters() {
        val resolved = ResolvedHeadUnitProfile(
            profile = e01Profile,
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
                HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE,
                HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
            ),
        )

        assertNotNull(adapters.wirelessBluetoothFactory)
        assertNull(adapters.networkFactory)
        assertNull(adapters.navigationAudioAdapter)
        assertNull(adapters.navigationGuidanceSink)
        assertNull(adapters.vehicleStatusSourceFactory)
        assertNull(adapters.daytimeRunningLightController)
        assertNull(adapters.recoveryBackend)
        assertTrue(adapters.vehicleInputSources.single() is
            com.geekplay.platform.gkui.input.GeelyVoiceInputSource)
    }

    @Test
    fun e01ModelAdaptersRequireTheirEnabledCapabilities() {
        val resolved = ResolvedHeadUnitProfile(
            profile = e01Profile,
        )
        val adapters = GkuiPlatformAdapterFactory.create(
            context = RuntimeEnvironment.getApplication(),
            resolved = resolved,
            enabledCapabilities = setOf(
                HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE,
                HeadUnitCapability.PLATFORM_MEDIA_INPUT_SOURCE,
                HeadUnitCapability.HUD_NAVIGATION,
            ),
        )

        assertNotNull(adapters.navigationGuidanceSink)
        assertNull(adapters.vehicleProfile)
        assertNull(adapters.vehicleStatusSourceFactory)
        assertNull(adapters.daytimeRunningLightController)
        assertNull(adapters.recoveryBackend)
        assertTrue(adapters.vehicleInputSources.size == 2)
    }

    @Test
    fun everyDeclaredE01CapabilityMaterializesItsSemanticProvider() {
        val profile = e01Profile
        val adapters = GkuiPlatformAdapterFactory.create(
            context = RuntimeEnvironment.getApplication(),
            resolved = ResolvedHeadUnitProfile(profile = profile),
            enabledCapabilities = profile.declaredCapabilities,
        )

        assertNotNull(adapters.wirelessBluetoothFactory)
        assertNotNull(adapters.networkFactory)
        assertNotNull(adapters.navigationAudioAdapter)
        assertNotNull(adapters.navigationGuidanceSink)
        assertNotNull(adapters.vehicleProfile)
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
