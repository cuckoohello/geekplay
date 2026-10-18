package com.geekplay.network

import java.util.UUID

/** Standard RFCOMM endpoint descriptors consumed by protocol registrations and platform adapters. */
object WirelessBluetoothServiceEndpoints {
    val ACCESSORY_CONTROL = WirelessBluetoothEndpoint(
        serviceUuid = UUID.fromString("00000000-deca-fade-deca-deafdecacafe"),
        peerRequirement = WirelessBluetoothPeerRequirement.ALL_AUDIO_PROFILES,
        unavailableLocalAddress = "02:00:00:00:00:00",
    )
    val SERIAL_PORT = WirelessBluetoothEndpoint(
        serviceUuid = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb"),
        peerRequirement = WirelessBluetoothPeerRequirement.ANY_AUDIO_PROFILE,
        unavailableLocalAddress = "00:00:00:00:00:00",
    )
}
