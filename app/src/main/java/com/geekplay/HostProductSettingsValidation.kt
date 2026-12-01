package com.geekplay

import com.geekplay.configuration.ProductSettings
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolCatalog

/** Repair only removed identities; unrelated audio, calibration and learned keys survive. */
internal fun repairRegisteredProductSettings(
    settings: ProductSettings,
    defaults: ProductSettings,
    protocols: ProtocolCatalog,
): ProductSettings {
    val methods = defaults.projection.selectedMethodByProtocol.mapValues { (protocol, default) ->
        settings.projection.methodOrNull(protocol)?.takeIf {
            protocols.method(ConnectionMethodKey(protocol, it)) != null
        } ?: default
    }
    return settings.copy(
        projection = settings.projection.copy(
            selectedProtocol = settings.projection.selectedProtocol.takeIf { it in methods }
                ?: defaults.projection.selectedProtocol,
            selectedMethodByProtocol = methods,
            protocolEnabledOverrides = settings.projection.protocolEnabledOverrides.filterKeys { it in methods },
            methodEnabledOverrides = settings.projection.methodEnabledOverrides.filterKeys { protocols.method(it) != null },
        ),
        networkSettingsByMethod = settings.networkSettingsByMethod.filterKeys { protocols.method(it) != null },
    )
}

internal fun isRegisteredProductSettings(
    settings: ProductSettings,
    protocols: ProtocolCatalog,
): Boolean {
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
