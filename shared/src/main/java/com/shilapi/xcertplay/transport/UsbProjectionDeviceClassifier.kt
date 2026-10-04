package com.shilapi.xcertplay.transport

enum class UsbProjectionTarget {
    CARPLAY,
    ICCOA_CARLINK,
    NONE,
}

/**
 * Classifies only USB identities that are explicitly supported by a projection transport.
 * Unknown devices remain silent and must not be treated as connection failures.
 */
object UsbProjectionDeviceClassifier {
    const val GOOGLE_VENDOR_ID = 0x18d1
    const val OPPO_VENDOR_ID = 0x22d9
    const val XIAOMI_VENDOR_ID = 0x2717
    const val ONEPLUS_VENDOR_ID = 0x2a70
    const val VIVO_VENDOR_ID = 0x2d95

    const val AOA_ACCESSORY_PRODUCT_ID = 0x2d00
    const val AOA_ACCESSORY_ADB_PRODUCT_ID = 0x2d01
    const val AOA_AUDIO_ACCESSORY_PRODUCT_ID = 0x2d04
    const val AOA_AUDIO_ACCESSORY_ADB_PRODUCT_ID = 0x2d05

    private val androidVendorIds = setOf(
        GOOGLE_VENDOR_ID,
        OPPO_VENDOR_ID,
        XIAOMI_VENDOR_ID,
        ONEPLUS_VENDOR_ID,
        VIVO_VENDOR_ID,
    )
    private val accessoryProductIds = setOf(
        AOA_ACCESSORY_PRODUCT_ID,
        AOA_ACCESSORY_ADB_PRODUCT_ID,
        AOA_AUDIO_ACCESSORY_PRODUCT_ID,
        AOA_AUDIO_ACCESSORY_ADB_PRODUCT_ID,
    )

    fun classify(vendorId: Int, productId: Int): UsbProjectionTarget = when {
        vendorId == IphoneUsbMatcher.APPLE_VENDOR_ID -> UsbProjectionTarget.CARPLAY
        vendorId in androidVendorIds -> UsbProjectionTarget.ICCOA_CARLINK
        else -> UsbProjectionTarget.NONE
    }

    fun classifyAttachment(
        vendorId: Int,
        productId: Int,
        manufacturerName: String?,
        productName: String?,
        expectedAccessoryReenumeration: Boolean,
    ): UsbProjectionTarget {
        if (vendorId == IphoneUsbMatcher.APPLE_VENDOR_ID) {
            return UsbProjectionTarget.CARPLAY
        }
        if (isAccessoryMode(vendorId, productId)) {
            val hasIccoaDescriptor =
                manufacturerName.equals("ICCOA", ignoreCase = true) ||
                    productName.equals("CarLink", ignoreCase = true) ||
                    productName?.contains("ICCOA", ignoreCase = true) == true
            return if (expectedAccessoryReenumeration || hasIccoaDescriptor) {
                UsbProjectionTarget.ICCOA_CARLINK
            } else {
                UsbProjectionTarget.NONE
            }
        }
        return if (vendorId in androidVendorIds) {
            UsbProjectionTarget.ICCOA_CARLINK
        } else {
            UsbProjectionTarget.NONE
        }
    }

    fun isAndroidLinkDevice(vendorId: Int, productId: Int): Boolean =
        classify(vendorId, productId) == UsbProjectionTarget.ICCOA_CARLINK

    fun isAccessoryMode(vendorId: Int, productId: Int): Boolean =
        vendorId == GOOGLE_VENDOR_ID && productId in accessoryProductIds
}
