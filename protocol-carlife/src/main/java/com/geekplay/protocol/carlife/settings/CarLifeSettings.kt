package com.geekplay.protocol.carlife.settings

import com.geekplay.projection.ProtocolSettingsKey
import com.geekplay.projection.ProtocolSettingsValue
import com.geekplay.protocol.carlife.CARLIFE_PROTOCOL_ID

/**
 * CarLife-owned audio routing settings.
 *
 * The value is deliberately independent from CarPlay's equivalent setting: each protocol
 * negotiates its own audio path with the phone.
 */
data class CarLifeSettings(
    val carBluetoothAudioEnabled: Boolean = false,
) : ProtocolSettingsValue {
    fun normalized(): CarLifeSettings = this

    companion object {
        val KEY = ProtocolSettingsKey(CARLIFE_PROTOCOL_ID, CarLifeSettings::class.java)
    }
}
