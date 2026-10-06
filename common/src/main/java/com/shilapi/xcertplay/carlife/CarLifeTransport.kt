package com.shilapi.xcertplay.carlife

import android.hardware.usb.UsbDevice

internal enum class CarLifeTransport(
    val sdkConnectType: Int,
    val intentValue: String,
) {
    USB_AOA(2, "usb_aoa"),
    WIFI_HOTSPOT(5, "wifi_hotspot"),
    WIFI_DIRECT(9, "wifi_direct"),
    ;

    companion object {
        fun fromIntentValue(value: String?): CarLifeTransport =
            entries.firstOrNull { it.intentValue == value } ?: USB_AOA
    }
}

internal interface CarLifeConnectionController : AutoCloseable {
    fun retry()
    fun onResume()
    fun onPause()
    fun onUsbAttached(device: UsbDevice) = Unit
}
