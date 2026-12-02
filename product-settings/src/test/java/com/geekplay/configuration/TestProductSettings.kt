package com.geekplay.configuration

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId

internal val TEST_CARPLAY_PROTOCOL = ProtocolId("carplay")
internal val TEST_CARLIFE_PROTOCOL = ProtocolId("carlife")

internal fun testProjectionSettings(
    selectedProtocol: ProtocolId = TEST_CARPLAY_PROTOCOL,
    selectedMethodByProtocol: Map<ProtocolId, ConnectionMethodId> = mapOf(
        TEST_CARPLAY_PROTOCOL to ConnectionMethodId("bluetooth-bootstrap"),
        TEST_CARLIFE_PROTOCOL to ConnectionMethodId("wifi-direct"),
    ),
): ProjectionSettings = ProjectionSettings(
    selectedProtocol = selectedProtocol,
    selectedMethodByProtocol = selectedMethodByProtocol,
)

internal fun testProductSettings(
    projection: ProjectionSettings = testProjectionSettings(),
    host: HostSettings = HostSettings(),
    audio: ProjectionAudioSettings = ProjectionAudioSettings(),
    performance: ProjectionPerformanceSettings = ProjectionPerformanceSettings(),
    location: ProjectionLocationSettings = ProjectionLocationSettings(),
    steeringWheel: SteeringWheelSettings = SteeringWheelSettings(),
    manualHotspot: ManualHotspotSettings = ManualHotspotSettings(),
    networkModesByMethod: Map<ConnectionMethodKey, com.geekplay.configuration.WirelessHotspotMode> = emptyMap(),
): ProductSettings = ProductSettings(
    projection = projection,
    host = host,
    audio = audio,
    performance = performance,
    location = location,
    steeringWheel = steeringWheel,
    networkModesByMethod = networkModesByMethod,
    manualHotspot = manualHotspot,
)
