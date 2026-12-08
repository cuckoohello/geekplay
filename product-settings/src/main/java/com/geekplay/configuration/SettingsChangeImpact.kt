package com.geekplay.configuration

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId

data class SettingsChangeImpact(
    val restartProjection: Boolean,
    val updateNavigationAudio: Boolean = false,
    val updateAudioFocus: Boolean = false,
)

fun evaluateSettingsChange(
    previous: ProductSettings,
    next: ProductSettings,
    changedProtocolSettings: Set<ProtocolId> = emptySet(),
): SettingsChangeImpact {
    val before = previous.normalized()
    val after = next.normalized()
    val selectedMethod = after.projection.methodKeyFor(after.projection.selectedProtocol)
    val previousMode = before.networkFor(selectedMethod).wirelessHotspotMode
    val nextMode = after.networkFor(selectedMethod).wirelessHotspotMode
    return SettingsChangeImpact(
        restartProjection =
            before.projection.activeRuntimeSelection() !=
                after.projection.activeRuntimeSelection() ||
                before.location != after.location ||
                before.performance != after.performance ||
                before.audio.microphoneGainPercent != after.audio.microphoneGainPercent ||
                !before.audio.outputs.hasSameOutputFormat(after.audio.outputs) ||
                previousMode != nextMode ||
                nextMode == WirelessHotspotMode.HEAD_UNIT_HOTSPOT && before.manualHotspot != after.manualHotspot ||
                after.projection.selectedProtocol in changedProtocolSettings,
        updateNavigationAudio = before.audio.navigationAudioPolicy != after.audio.navigationAudioPolicy,
        updateAudioFocus = before.audio.outputs != after.audio.outputs && before.audio.outputs.hasSameOutputFormat(after.audio.outputs),
    )
}

private data class ActiveProjectionRuntimeSelection(
    val protocol: ProtocolId,
    val method: ConnectionMethodId,
    val protocolEnabled: Boolean,
    val methodEnabled: Boolean,
)

private fun ProjectionSettings.activeRuntimeSelection(): ActiveProjectionRuntimeSelection {
    val method = methodFor(selectedProtocol)
    val key = ConnectionMethodKey(selectedProtocol, method)
    return ActiveProjectionRuntimeSelection(
        protocol = selectedProtocol,
        method = method,
        protocolEnabled = isProtocolEnabled(selectedProtocol),
        methodEnabled = isMethodConfiguredEnabled(key),
    )
}
