package com.geekplay.configuration

import com.geekplay.projection.ProtocolId
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsChangeImpactTest {
    @Test
    fun speechFocusSwitchesAreSharedLiveUpdatesWithoutChangingRoutesOrMixingPolicy() {
        val before = testProductSettings()
        for (role in listOf(com.geekplay.vehicle.audio.AudioOutputRole.NAVIGATION,
            com.geekplay.vehicle.audio.AudioOutputRole.PHONE, com.geekplay.vehicle.audio.AudioOutputRole.ASSISTANT)) {
            val outputs = before.audio.outputs.withFocus(role, !before.audio.outputs.requestsFocus(role))
            val after = before.copy(audio = before.audio.copy(outputs = outputs))
            assertEquals(SettingsChangeImpact(false, updateAudioFocus = true), evaluateSettingsChange(before, after))
        }
    }
    @Test
    fun audioChannelChangesRequireANewSessionNotAMixingHotUpdate() {
        val before = testProductSettings()
        val after = before.copy(audio = before.audio.copy(outputs = before.audio.outputs.with(com.geekplay.vehicle.audio.AudioOutputRole.MEDIA, 6)))
        assertEquals(SettingsChangeImpact(true, false), evaluateSettingsChange(before, after))
    }
    @Test
    fun returnMethodIsAHostOnlyChangeWithoutAProjectionRestart() {
        val before = testProductSettings()
        val after = before.copy(host = before.host.copy(returnMethod = ProjectionReturnMethod.THREE_FINGER_SWIPE))
        assertEquals(SettingsChangeImpact(false, false), evaluateSettingsChange(before, after))
    }

    @Test
    fun voiceKeyTakeoverDoesNotRestartTheProjectionOrRemountItsUi() {
        val before = testProductSettings()
        val after = before.copy(host = before.host.copy(voiceKeyTakeoverEnabled = false))
        assertEquals(SettingsChangeImpact(false, false), evaluateSettingsChange(before, after))
    }

    @Test
    fun projectionEnablementChangesRequireRuntimeReconciliation() {
        val previous = testProductSettings()
        val protocolDisabled = previous.copy(
            projection = previous.projection.withProtocolEnabled(
                TEST_CARPLAY_PROTOCOL,
                false,
            ),
        )
        val selectedWirelessDisabled = previous.copy(
            projection = previous.projection.withMethodsEnabled(
                listOf(previous.projection.methodKeyFor(TEST_CARPLAY_PROTOCOL)),
                false,
            ),
        )

        assertTrue(evaluateSettingsChange(previous, protocolDisabled).restartProjection)
        assertTrue(evaluateSettingsChange(previous, selectedWirelessDisabled).restartProjection)
    }

    @Test
    fun appearanceChangeDoesNotRequireAnyProjectionRuntimeChange() {
        val previous = testProductSettings()
        val next = previous.copy(
            host = previous.host.copy(appearance = HostAppearance.LIGHT),
        )

        val impact = evaluateSettingsChange(previous, next)

        assertEquals(SettingsChangeImpact(false, false), impact)
    }

    @Test
    fun nonVisualHostSettingsDoNotRestartProjection() {
        val previous = testProductSettings()
        val next = previous.copy(
            host = previous.host.copy(
                debugLogsEnabled = true,
                autoStartOnBoot = true,
                hideTopBar = false,
            ),
        )

        val impact = evaluateSettingsChange(previous, next)

        assertFalse(impact.restartProjection)
    }

    @Test
    fun protocolSelectionRestartsProjectionWithoutRemountingTheUi() {
        val previous = testProductSettings()
        val next = previous.copy(
            projection = previous.projection.copy(
                selectedProtocol = ProtocolId("carlife"),
                selectedMethodByProtocol =
                    previous.projection.selectedMethodByProtocol +
                        (
                            ProtocolId("carlife") to
                                com.geekplay.projection.ConnectionMethodId("wifi-direct")
                            ),
            ),
        )

        val impact = evaluateSettingsChange(previous, next)

        assertTrue(impact.restartProjection)
    }

    @Test
    fun futureProtocolTransportChangeRestartsProjection() {
        val future = ProtocolId("android-auto")
        val previous = testProductSettings(
            projection = ProjectionSettings(
                selectedProtocol = future,
                selectedMethodByProtocol = mapOf(
                    ProtocolId("carplay") to
                        com.geekplay.projection.ConnectionMethodId("bluetooth-bootstrap"),
                    ProtocolId("carlife") to
                        com.geekplay.projection.ConnectionMethodId("wifi-direct"),
                    future to com.geekplay.projection.ConnectionMethodId("wifi-direct"),
                ),
            ),
        )
        val next = previous.copy(
            projection = previous.projection.withMethod(
                future,
                com.geekplay.projection.ConnectionMethodId("usb"),
            ),
        )

        assertTrue(evaluateSettingsChange(previous, next).restartProjection)
    }

    @Test
    fun wiredAutoStartPolicyDoesNotRestartTheCurrentProjection() {
        val previous = testProductSettings()
        val next = previous.copy(
            projection = previous.projection
                .withMethodEnabled(
                    com.geekplay.projection.ConnectionMethodKey(
                        ProtocolId("carplay"),
                        com.geekplay.projection.ConnectionMethodId("usb"),
                    ),
                    false,
                )
                .withMethodEnabled(
                    com.geekplay.projection.ConnectionMethodKey(
                        ProtocolId("carlife"),
                        com.geekplay.projection.ConnectionMethodId("usb"),
                    ),
                    false,
                ),
        )

        val impact = evaluateSettingsChange(previous, next)

        assertFalse(impact.restartProjection)
    }

    @Test
    fun selectedProtocolSettingsRestartProjection() {
        val protocol = ProtocolId("android-auto")
        val settings = testProductSettings(
            projection = ProjectionSettings(
                selectedProtocol = protocol,
                selectedMethodByProtocol = mapOf(
                    protocol to com.geekplay.projection.ConnectionMethodId("wifi-direct"),
                ),
            ),
        )

        assertTrue(
            evaluateSettingsChange(
                settings,
                settings,
                changedProtocolSettings = setOf(protocol),
            ).restartProjection,
        )
    }

    @Test
    fun inactiveProtocolSettingsDoNotRestartTheActiveSession() {
        val inactive = ProtocolId("android-auto")
        val settings = testProductSettings(
            projection = ProjectionSettings(
                selectedProtocol = ProtocolId("carlife"),
                selectedMethodByProtocol = mapOf(
                    ProtocolId("carlife") to
                        com.geekplay.projection.ConnectionMethodId("wifi-direct"),
                ),
            ),
        )

        assertFalse(
            evaluateSettingsChange(
                settings,
                settings,
                changedProtocolSettings = setOf(inactive),
            ).restartProjection,
        )
    }

    @Test
    fun sharedNavigationAudioPolicyUsesALiveUpdateInsteadOfRestart() {
        val previous = testProductSettings()
        val next = previous.copy(
            audio = ProjectionAudioSettings(NavigationAudioPolicy.HARDWARE),
        )

        assertFalse(evaluateSettingsChange(previous, next).restartProjection)
        assertTrue(evaluateSettingsChange(previous, next).updateNavigationAudio)
    }

    @Test
    fun sharedPerformanceSettingsRestartEitherProjectionSession() {
        val previous = testProductSettings()
        val next = previous.copy(
            performance = ProjectionPerformanceSettings(
                mainMediaAudioBufferDurationMs = 400,
            ),
        )

        assertTrue(evaluateSettingsChange(previous, next).restartProjection)
    }

    @Test
    fun methodScopedNetworkSettingsRestartTheSelectedProjectionSession() {
        val previous = testProductSettings()
        val method = previous.projection.methodKeyFor(previous.projection.selectedProtocol)
        val next = previous.withNetwork(
            method,
            ProjectionNetworkSettings(
                wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                manualHotspotSsid = "Head Unit",
            ),
        )

        assertTrue(evaluateSettingsChange(previous, next).restartProjection)
    }

    @Test
    fun anotherMethodsNetworkSettingsDoNotRestartTheActiveSession() {
        val previous = testProductSettings()
        val next = previous.withNetwork(
            com.geekplay.projection.ConnectionMethodKey(
                ProtocolId("carlife"),
                com.geekplay.projection.ConnectionMethodId("hotspot"),
            ),
            ProjectionNetworkSettings(
                wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                manualHotspotSsid = "Head Unit",
            ),
        )

        assertFalse(evaluateSettingsChange(previous, next).restartProjection)
    }

    @Test
    fun selectedTypedProtocolChangeRestartsProjection() {
        val protocol = ProtocolId("carplay")
        val settings = testProductSettings(
            projection = testProjectionSettings(selectedProtocol = protocol),
        )

        assertTrue(
            evaluateSettingsChange(
                settings,
                settings,
                changedProtocolSettings = setOf(protocol),
            ).restartProjection,
        )
    }

}
