package com.geekplay

import android.content.Context
import com.geekplay.configuration.ProtocolSettingsRegistration
import com.geekplay.configuration.ProtocolSettingsSnapshotDecodeResult
import com.geekplay.projection.ProtocolSettingsSnapshot

internal interface ProtocolSettingsPersistence {
    fun load(defaults: ProtocolSettingsSnapshot): ProtocolSettingsSnapshot

    fun save(settings: ProtocolSettingsSnapshot)
}

/**
 * One private preference file per protocol-owned codec.
 *
 * The host controls atomic Save/Cancel timing, but never interprets protocol field names or values.
 * Adding a protocol is composition-only: register its typed codec and include its typed default.
 */
internal class AndroidProtocolSettingsStore(
    context: Context,
    registrations: List<ProtocolSettingsRegistration<*>>,
) : ProtocolSettingsPersistence {
    private val applicationContext = context.applicationContext
    private val registrations = registrations.toList()

    init {
        require(this.registrations.map { it.protocolId }.distinct().size == this.registrations.size) {
            "Duplicate protocol settings registration"
        }
    }

    @Synchronized
    override fun load(defaults: ProtocolSettingsSnapshot): ProtocolSettingsSnapshot {
        var current = defaults
        registrations.forEach { registration ->
            val preferences = preferences(registration)
            when (val decoded = registration.decodeInto(preferences.all, current)) {
                is ProtocolSettingsSnapshotDecodeResult.Current -> current = decoded.settings
                is ProtocolSettingsSnapshotDecodeResult.Reset -> {
                    current = decoded.settings
                    write(registration, current, commit = true)
                }
            }
        }
        return current
    }

    @Synchronized
    override fun save(settings: ProtocolSettingsSnapshot) {
        registrations.forEach { registration ->
            write(registration, settings, commit = false)
        }
    }

    private fun preferences(registration: ProtocolSettingsRegistration<*>) =
        applicationContext.getSharedPreferences(
            PREFERENCES_PREFIX + registration.protocolId.value,
            Context.MODE_PRIVATE,
        )

    private fun write(
        registration: ProtocolSettingsRegistration<*>,
        settings: ProtocolSettingsSnapshot,
        commit: Boolean,
    ) {
        val editor = preferences(registration).edit().clear()
        registration.encodeFrom(settings).forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is String -> editor.putString(key, value)
                else -> error("Unsupported protocol settings value for $key")
            }
        }
        if (commit) editor.commit() else editor.apply()
    }

    private companion object {
        const val PREFERENCES_PREFIX = "geekplay_v1_protocol_settings_"
    }
}
