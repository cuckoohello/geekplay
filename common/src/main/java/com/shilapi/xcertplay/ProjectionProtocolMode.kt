package com.shilapi.xcertplay

enum class ProjectionProtocolMode {
    CARPLAY_ONLY,
    CARLIFE_ONLY,
    BOTH,
    ;

    val supportsCarPlay: Boolean
        get() = this != CARLIFE_ONLY

    val supportsCarLife: Boolean
        get() = this != CARPLAY_ONLY

    fun effectiveWiredMode(configured: WiredProjectionMode): WiredProjectionMode =
        when (this) {
            CARPLAY_ONLY -> WiredProjectionMode.CARPLAY_ONLY
            CARLIFE_ONLY -> WiredProjectionMode.CARLIFE_ONLY
            BOTH -> configured
        }

    fun effectiveWirelessMode(configured: WirelessProjectionMode): WirelessProjectionMode =
        when (this) {
            CARPLAY_ONLY -> WirelessProjectionMode.CARPLAY
            CARLIFE_ONLY -> WirelessProjectionMode.CARLIFE
            BOTH -> configured
        }

    companion object {
        fun fromPersistedValue(value: String?): ProjectionProtocolMode =
            entries.firstOrNull { it.name == value } ?: BOTH
    }
}
