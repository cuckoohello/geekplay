package com.shilapi.xcertplay.carlife

import android.hardware.usb.UsbDevice

internal enum class CarLifeTransport(
    val intentValue: String,
) {
    USB_AOA("usb_aoa"),
    WIFI_HOTSPOT("wifi_hotspot"),
    WIFI_DIRECT("wifi_direct"),
    ;

    companion object {
        fun fromIntentValue(value: String?): CarLifeTransport =
            entries.firstOrNull { it.intentValue == value } ?: USB_AOA
    }
}

internal interface CarLifeConnectionController : AutoCloseable {
    fun retry()
    fun sendHardKey(keyCode: Int): Boolean
    fun onResume()
    fun onPause()
    fun onUsbAttached(device: UsbDevice) = Unit
}
