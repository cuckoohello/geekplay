package com.shilapi.xcertplay

import com.shilapi.xcertplay.transport.UsbProjectionTarget
import com.shilapi.xcertplay.transport.UsbProjectionRoutingMode

enum class WiredProjectionMode {
    BOTH,
    CARPLAY_ONLY,
    ICCOA_ONLY,
    CARLIFE_ONLY,
    ;

    fun allows(target: UsbProjectionTarget): Boolean = when (this) {
        BOTH -> target != UsbProjectionTarget.NONE
        CARPLAY_ONLY -> target == UsbProjectionTarget.CARPLAY
        ICCOA_ONLY -> target == UsbProjectionTarget.ICCOA_CARLINK
        CARLIFE_ONLY -> target == UsbProjectionTarget.CARLIFE
    }

    fun routingMode(): UsbProjectionRoutingMode = when (this) {
        BOTH -> UsbProjectionRoutingMode.AUTO
        CARPLAY_ONLY -> UsbProjectionRoutingMode.CARPLAY_ONLY
        ICCOA_ONLY -> UsbProjectionRoutingMode.ICCOA_ONLY
        CARLIFE_ONLY -> UsbProjectionRoutingMode.CARLIFE_ONLY
    }

    companion object {
        fun fromPersistedValue(value: String?): WiredProjectionMode =
            entries.firstOrNull { it.name == value } ?: BOTH
    }
}
