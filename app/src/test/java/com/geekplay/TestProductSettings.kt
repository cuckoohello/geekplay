package com.geekplay

import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.HostUiId
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProjectionAudioSettings
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionPerformanceSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.ui.host.HostConnectionCapability
import com.geekplay.ui.host.HostWiredConnectionSettings

internal fun testProjectionSettings(
    selectedProtocol: ProtocolId = ProtocolId("carplay"),
    selectedMethodByProtocol: Map<ProtocolId, ConnectionMethodId> = mapOf(
        ProtocolId("carplay") to ConnectionMethodId("bluetooth-bootstrap"),
        ProtocolId("carlife") to ConnectionMethodId("wifi-direct"),
    ),
    methodEnabledOverrides: Map<ConnectionMethodKey, Boolean> = emptyMap(),
): ProjectionSettings = ProjectionSettings(
    selectedProtocol = selectedProtocol,
    selectedMethodByProtocol = selectedMethodByProtocol,
    methodEnabledOverrides = methodEnabledOverrides,
)

internal fun testHostSettings(
    uiMode: HostUiId = HostUiId("geekplay"),
): HostSettings = HostSettings(uiMode = uiMode)

internal fun testProductSettings(
    projection: ProjectionSettings = testProjectionSettings(),
    host: HostSettings = testHostSettings(),
    audio: ProjectionAudioSettings = ProjectionAudioSettings(),
    performance: ProjectionPerformanceSettings = ProjectionPerformanceSettings(),
    networkSettingsByMethod: Map<ConnectionMethodKey, ProjectionNetworkSettings> = emptyMap(),
): ProductSettings = ProductSettings(
    projection = projection,
    host = host,
    audio = audio,
    performance = performance,
    networkSettingsByMethod = networkSettingsByMethod,
)

internal fun testHostConnectionCapability(
    protocol: ProtocolId,
    kind: ConnectionMethodKind,
    available: Boolean,
    unavailableReason: String? = null,
    methodKey: ConnectionMethodKey = ConnectionMethodKey(
        protocol,
        ConnectionMethodId(if (kind == ConnectionMethodKind.USB) "usb" else "wireless"),
    ),
    initiation: ConnectionInitiation =
        if (kind == ConnectionMethodKind.USB) ConnectionInitiation.USB_ATTACH
        else ConnectionInitiation.SELECT_DEVICE,
    protocolDisplayName: String = protocol.value,
    methodDisplayName: String = methodKey.method.value,
    connectionDisplayName: String = "$protocolDisplayName · $methodDisplayName",
    wiredSettingsTitle: String = "Allow wired $protocolDisplayName",
    wiredSettingsDescription: String = "Start $protocolDisplayName over USB.",
    connectionHelp: String = "Follow the phone prompts for $protocolDisplayName.",
    networkModes: Set<com.geekplay.configuration.WirelessHotspotMode> = emptySet(),
): HostConnectionCapability = HostConnectionCapability(
    kind = kind,
    available = available,
    unavailableReason = unavailableReason,
    methodKey = methodKey,
    initiation = initiation,
    protocolDisplayName = protocolDisplayName,
    methodDisplayName = methodDisplayName,
    connectionDisplayName = connectionDisplayName,
    wiredSettings =
        if (kind == ConnectionMethodKind.USB) {
            HostWiredConnectionSettings(wiredSettingsTitle, wiredSettingsDescription)
        } else {
            null
        },
    connectionHelp = connectionHelp,
    networkModes = networkModes,
)
