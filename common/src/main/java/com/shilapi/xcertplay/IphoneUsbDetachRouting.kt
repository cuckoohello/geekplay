package com.shilapi.xcertplay

import android.hardware.usb.UsbManager
import com.shilapi.xcertplay.transport.IphoneUsbMatcher

internal object IphoneUsbDetachRouting {
    fun shouldReturnHome(action: String?, vendorId: Int): Boolean =
        action == UsbManager.ACTION_USB_DEVICE_DETACHED &&
            vendorId == IphoneUsbMatcher.APPLE_VENDOR_ID
}
