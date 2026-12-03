package com.geekplay

import com.geekplay.configuration.WirelessAutoConnectDevice
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import java.io.Closeable
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

internal class WirelessAutoConnectDeviceStore(private val persistence: SettingsPersistence) {
    private val observers = CopyOnWriteArrayList<() -> Unit>()

    fun devices(): List<WirelessAutoConnectDevice> = persistence.load().wirelessAutoConnectDevices

    fun rememberEstablishedSession(method: ConnectionMethodKey, address: String, name: String?) {
        val normalized = address.trim().uppercase(Locale.US)
        var changed = false
        persistence.update { current ->
            val existing = current.wirelessAutoConnectDevices.firstOrNull { it.bluetoothAddress == normalized }
            val device = WirelessAutoConnectDevice(
                normalized,
                name?.trim()?.takeIf(String::isNotEmpty)?.take(256) ?: existing?.name ?: normalized,
                method,
            )
            if (device == existing) current else {
                changed = true
                current.copy(wirelessAutoConnectDevices =
                    current.wirelessAutoConnectDevices.filterNot { it.bluetoothAddress == normalized } + device)
            }
        }
        if (changed) observers.forEach { it() }
    }

    fun forget(protocol: ProtocolId, address: String) {
        var changed = false
        persistence.update { current ->
            val next = current.wirelessAutoConnectDevices.filterNot {
                it.method.protocol == protocol && it.bluetoothAddress == address
            }
            changed = next != current.wirelessAutoConnectDevices
            if (changed) current.copy(wirelessAutoConnectDevices = next) else current
        }
        if (changed) observers.forEach { it() }
    }

    fun observe(observer: () -> Unit): Closeable {
        observers += observer
        return Closeable { observers -= observer }
    }
}
