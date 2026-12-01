package com.geekplay.configuration

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId

data class SettingsChangeImpact(
    val remountHostUi: Boolean,
    val restartProjection: Boolean,
    val updateNavigationAudio: Boolean = false,
)

fun evaluateSettingsChange(
    previous: ProductSettings,
    next: ProductSettings,
    changedProtocolSettings: Set<ProtocolId> = emptySet(),
): SettingsChangeImpact {
    val before = previous.normalized()
    val after = next.normalized()
    val selectedMethod = after.projection.methodKeyFor(after.projection.selectedProtocol)
    return SettingsChangeImpact(
        remountHostUi =
            before.host.appearance != after.host.appearance,
        restartProjection =
            before.projection.activeRuntimeSelection() !=
                after.projection.activeRuntimeSelection() ||
                before.location != after.location ||
                before.performance != after.performance ||
                before.networkFor(selectedMethod) != after.networkFor(selectedMethod) ||
                after.projection.selectedProtocol in changedProtocolSettings,
        updateNavigationAudio = before.audio != after.audio,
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
