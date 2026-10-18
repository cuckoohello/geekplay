package com.geekplay

import com.geekplay.configuration.ProductSettings
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolCatalog
import com.geekplay.ui.host.HostUiCatalog

internal fun isRegisteredProductSettings(
    settings: ProductSettings,
    protocols: ProtocolCatalog,
    hostUis: HostUiCatalog,
): Boolean {
    if (hostUis.find(settings.host.uiMode) == null) return false
    val registeredProtocols = protocols.protocols
        .mapTo(linkedSetOf()) { it.id }
    if (settings.projection.selectedMethodByProtocol.keys != registeredProtocols) {
        return false
    }
    if (
        settings.projection.selectedMethodByProtocol.any { (protocol, method) ->
            protocols.method(ConnectionMethodKey(protocol, method)) == null
        }
    ) {
        return false
    }
    return settings.projection.protocolEnabledOverrides.keys.all {
        it in registeredProtocols
    } && settings.projection.methodEnabledOverrides.keys.all {
        protocols.method(it) != null
    } && settings.networkSettingsByMethod.keys.all {
        protocols.method(it) != null
    }
}
