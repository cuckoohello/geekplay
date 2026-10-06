package com.shilapi.xcertplay.transport

import android.hardware.usb.UsbDevice

enum class UsbProjectionTarget {
    CARPLAY,
    ICCOA_CARLINK,
    CARLIFE,
    NONE,
}

enum class UsbProjectionRoutingMode {
    AUTO,
    CARPLAY_ONLY,
    ICCOA_ONLY,
    CARLIFE_ONLY,
}

/**
 * Classifies only USB identities that are explicitly supported by a projection transport.
 * Unknown devices remain silent and must not be treated as connection failures.
 */
object UsbProjectionDeviceClassifier {
    const val GOOGLE_VENDOR_ID = 0x18d1
    const val HUAWEI_VENDOR_ID = 0x12d1
    const val HONOR_VENDOR_ID = 0x339b
    const val OPPO_VENDOR_ID = 0x22d9
    const val XIAOMI_VENDOR_ID = 0x2717
    const val ONEPLUS_VENDOR_ID = 0x2a70
    const val VIVO_VENDOR_ID = 0x2d95

    const val AOA_ACCESSORY_PRODUCT_ID = 0x2d00
    const val AOA_ACCESSORY_ADB_PRODUCT_ID = 0x2d01
    const val AOA_AUDIO_ACCESSORY_PRODUCT_ID = 0x2d04
    const val AOA_AUDIO_ACCESSORY_ADB_PRODUCT_ID = 0x2d05

    private val iccoaAndroidVendorIds = setOf(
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

    fun classify(
        vendorId: Int,
        productId: Int,
        routingMode: UsbProjectionRoutingMode = UsbProjectionRoutingMode.AUTO,
    ): UsbProjectionTarget = classifyAttachment(
        vendorId = vendorId,
        productId = productId,
        manufacturerName = null,
        productName = null,
        routingMode = routingMode,
    )

    fun classifyAttachment(
        vendorId: Int,
        productId: Int,
        manufacturerName: String?,
        productName: String?,
        routingMode: UsbProjectionRoutingMode = UsbProjectionRoutingMode.AUTO,
        expectedAccessoryTarget: UsbProjectionTarget = UsbProjectionTarget.NONE,
        singleMassStorageInterface: Boolean = false,
    ): UsbProjectionTarget {
        if (vendorId == IphoneUsbMatcher.APPLE_VENDOR_ID) {
            return if (
                routingMode == UsbProjectionRoutingMode.AUTO ||
                routingMode == UsbProjectionRoutingMode.CARPLAY_ONLY
            ) {
                UsbProjectionTarget.CARPLAY
            } else {
                UsbProjectionTarget.NONE
            }
        }
        if (singleMassStorageInterface) return UsbProjectionTarget.NONE
        if (isAccessoryMode(vendorId, productId)) {
            val descriptorTarget = accessoryDescriptorTarget(manufacturerName, productName)
            val accessoryTarget = when {
                expectedAccessoryTarget != UsbProjectionTarget.NONE -> expectedAccessoryTarget
                descriptorTarget != UsbProjectionTarget.NONE -> descriptorTarget
                routingMode == UsbProjectionRoutingMode.CARLIFE_ONLY ->
                    UsbProjectionTarget.CARLIFE
                else -> UsbProjectionTarget.NONE
            }
            return if (routingMode.allows(accessoryTarget)) {
                accessoryTarget
            } else {
                UsbProjectionTarget.NONE
            }
        }

        return when (routingMode) {
            UsbProjectionRoutingMode.CARPLAY_ONLY -> UsbProjectionTarget.NONE
            UsbProjectionRoutingMode.CARLIFE_ONLY -> UsbProjectionTarget.CARLIFE
            UsbProjectionRoutingMode.ICCOA_ONLY ->
                if (vendorId in iccoaAndroidVendorIds) {
                    UsbProjectionTarget.ICCOA_CARLINK
                } else {
                    UsbProjectionTarget.NONE
                }
            UsbProjectionRoutingMode.AUTO -> when {
                isHuaweiOrHonor(vendorId, manufacturerName, productName) ->
                    UsbProjectionTarget.CARLIFE
                vendorId in iccoaAndroidVendorIds -> UsbProjectionTarget.ICCOA_CARLINK
                else -> UsbProjectionTarget.NONE
            }
        }
    }

    fun classifyAttachment(
        device: UsbDevice,
        routingMode: UsbProjectionRoutingMode = UsbProjectionRoutingMode.AUTO,
        expectedAccessoryTarget: UsbProjectionTarget = UsbProjectionTarget.NONE,
    ): UsbProjectionTarget = classifyAttachment(
        vendorId = device.vendorId,
        productId = device.productId,
        manufacturerName = runCatching { device.manufacturerName }.getOrNull(),
        productName = runCatching { device.productName }.getOrNull(),
        routingMode = routingMode,
        expectedAccessoryTarget = expectedAccessoryTarget,
        singleMassStorageInterface = isSingleMassStorageDevice(device),
    )

    fun isAndroidLinkDevice(vendorId: Int, productId: Int): Boolean =
        classify(
            vendorId,
            productId,
            UsbProjectionRoutingMode.ICCOA_ONLY,
        ) == UsbProjectionTarget.ICCOA_CARLINK

    fun isAccessoryMode(vendorId: Int, productId: Int): Boolean =
        vendorId == GOOGLE_VENDOR_ID && productId in accessoryProductIds

    fun isSingleMassStorageDevice(device: UsbDevice): Boolean {
        return runCatching {
            if (device.interfaceCount != 1) return@runCatching false
            val usbInterface = device.getInterface(0)
            usbInterface.interfaceClass == 8 &&
                usbInterface.interfaceSubclass == 6 &&
                usbInterface.interfaceProtocol == 80
        }.getOrDefault(false)
    }

    fun isHuaweiOrHonor(
        vendorId: Int,
        manufacturerName: String?,
        productName: String?,
    ): Boolean =
        vendorId == HUAWEI_VENDOR_ID ||
            vendorId == HONOR_VENDOR_ID ||
            manufacturerName.isHuaweiOrHonorDescriptor() ||
            productName.isHuaweiOrHonorDescriptor()

    private fun accessoryDescriptorTarget(
        manufacturerName: String?,
        productName: String?,
    ): UsbProjectionTarget = when {
        manufacturerName.containsDescriptor("ICCOA") ||
            productName.containsDescriptor("ICCOA") ||
            productName.equals("CarLink", ignoreCase = true) ->
            UsbProjectionTarget.ICCOA_CARLINK
        manufacturerName.containsDescriptor("Baidu") ||
            productName.containsDescriptor("CarLife") ->
            UsbProjectionTarget.CARLIFE
        else -> UsbProjectionTarget.NONE
    }

    private fun UsbProjectionRoutingMode.allows(target: UsbProjectionTarget): Boolean =
        when (this) {
            UsbProjectionRoutingMode.AUTO -> target != UsbProjectionTarget.NONE
            UsbProjectionRoutingMode.CARPLAY_ONLY -> target == UsbProjectionTarget.CARPLAY
            UsbProjectionRoutingMode.ICCOA_ONLY ->
                target == UsbProjectionTarget.ICCOA_CARLINK
            UsbProjectionRoutingMode.CARLIFE_ONLY -> target == UsbProjectionTarget.CARLIFE
        }

    private fun String?.isHuaweiOrHonorDescriptor(): Boolean =
        containsDescriptor("HUAWEI") || containsDescriptor("HONOR")

    private fun String?.containsDescriptor(value: String): Boolean =
        this?.contains(value, ignoreCase = true) == true
}
