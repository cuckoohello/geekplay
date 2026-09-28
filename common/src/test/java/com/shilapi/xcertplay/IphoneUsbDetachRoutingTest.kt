package com.shilapi.xcertplay

import android.hardware.usb.UsbManager
import com.shilapi.xcertplay.transport.IphoneUsbMatcher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IphoneUsbDetachRoutingTest {
    @Test
    fun returnsHomeForAppleUsbDetach() {
        assertTrue(
            IphoneUsbDetachRouting.shouldReturnHome(
                UsbManager.ACTION_USB_DEVICE_DETACHED,
                IphoneUsbMatcher.APPLE_VENDOR_ID,
            ),
        )
    }

    @Test
    fun ignoresAttachAndNonAppleDetach() {
        assertFalse(
            IphoneUsbDetachRouting.shouldReturnHome(
                UsbManager.ACTION_USB_DEVICE_ATTACHED,
                IphoneUsbMatcher.APPLE_VENDOR_ID,
            ),
        )
        assertFalse(
            IphoneUsbDetachRouting.shouldReturnHome(
                UsbManager.ACTION_USB_DEVICE_DETACHED,
                0x1234,
            ),
        )
    }
}
