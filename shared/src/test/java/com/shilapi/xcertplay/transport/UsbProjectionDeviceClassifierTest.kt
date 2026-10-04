package com.shilapi.xcertplay.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbProjectionDeviceClassifierTest {
    @Test
    fun routesAppleDevicesToCarPlay() {
        assertEquals(
            UsbProjectionTarget.CARPLAY,
            UsbProjectionDeviceClassifier.classify(IphoneUsbMatcher.APPLE_VENDOR_ID, 0x12a8),
        )
    }

    @Test
    fun routesSupportedAndroidVendorsToIccoa() {
        listOf(
            UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
            UsbProjectionDeviceClassifier.OPPO_VENDOR_ID,
            UsbProjectionDeviceClassifier.XIAOMI_VENDOR_ID,
            UsbProjectionDeviceClassifier.ONEPLUS_VENDOR_ID,
            UsbProjectionDeviceClassifier.VIVO_VENDOR_ID,
        ).forEach { vendorId ->
            assertEquals(
                UsbProjectionTarget.ICCOA_CARLINK,
                UsbProjectionDeviceClassifier.classify(vendorId, 0x1234),
            )
        }
    }

    @Test
    fun leavesUnknownUsbDevicesSilent() {
        assertEquals(
            UsbProjectionTarget.NONE,
            UsbProjectionDeviceClassifier.classify(0x1234, 0xabcd),
        )
    }

    @Test
    fun recognizesOnlyTheFourAoaAccessoryProducts() {
        listOf(0x2d00, 0x2d01, 0x2d04, 0x2d05).forEach { productId ->
            assertTrue(
                UsbProjectionDeviceClassifier.isAccessoryMode(
                    UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                    productId,
                ),
            )
        }
        assertFalse(
            UsbProjectionDeviceClassifier.isAccessoryMode(
                UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                0x4ee7,
            ),
        )
        assertFalse(
            UsbProjectionDeviceClassifier.isAccessoryMode(
                UsbProjectionDeviceClassifier.XIAOMI_VENDOR_ID,
                0x2d00,
            ),
        )
    }

    @Test
    fun genericAoaAccessoryNeedsIccoaDescriptorOrPendingTransition() {
        assertEquals(
            UsbProjectionTarget.NONE,
            UsbProjectionDeviceClassifier.classifyAttachment(
                UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                UsbProjectionDeviceClassifier.AOA_ACCESSORY_PRODUCT_ID,
                manufacturerName = "Other",
                productName = "Accessory",
                expectedAccessoryReenumeration = false,
            ),
        )
        assertEquals(
            UsbProjectionTarget.ICCOA_CARLINK,
            UsbProjectionDeviceClassifier.classifyAttachment(
                UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                UsbProjectionDeviceClassifier.AOA_ACCESSORY_PRODUCT_ID,
                manufacturerName = null,
                productName = null,
                expectedAccessoryReenumeration = true,
            ),
        )
        assertEquals(
            UsbProjectionTarget.ICCOA_CARLINK,
            UsbProjectionDeviceClassifier.classifyAttachment(
                UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                UsbProjectionDeviceClassifier.AOA_ACCESSORY_ADB_PRODUCT_ID,
                manufacturerName = "ICCOA",
                productName = "CarLink",
                expectedAccessoryReenumeration = false,
            ),
        )
    }
}
