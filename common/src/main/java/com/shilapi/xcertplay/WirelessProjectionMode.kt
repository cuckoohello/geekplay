package com.shilapi.xcertplay

enum class WirelessProjectionMode {
    CARPLAY,
    CARLIFE,
    ;

    companion object {
        fun fromPersistedValue(value: String?): WirelessProjectionMode =
            entries.firstOrNull { it.name == value } ?: CARPLAY
    }
}
