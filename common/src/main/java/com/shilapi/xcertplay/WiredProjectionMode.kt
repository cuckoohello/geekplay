package com.shilapi.xcertplay

import com.shilapi.xcertplay.transport.UsbProjectionTarget

enum class WiredProjectionMode {
    BOTH,
    CARPLAY_ONLY,
    ICCOA_ONLY,
    ;

    fun allows(target: UsbProjectionTarget): Boolean = when (this) {
        BOTH -> target != UsbProjectionTarget.NONE
        CARPLAY_ONLY -> target == UsbProjectionTarget.CARPLAY
        ICCOA_ONLY -> target == UsbProjectionTarget.ICCOA_CARLINK
    }

    companion object {
        fun fromPersistedValue(value: String?): WiredProjectionMode =
            entries.firstOrNull { it.name == value } ?: BOTH
    }
}
