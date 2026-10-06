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
        listOf(
            UsbProjectionRoutingMode.ICCOA_ONLY,
            UsbProjectionRoutingMode.CARLIFE_ONLY,
        ).forEach { mode ->
            assertEquals(
                UsbProjectionTarget.NONE,
                UsbProjectionDeviceClassifier.classify(
                    IphoneUsbMatcher.APPLE_VENDOR_ID,
                    0x12a8,
                    mode,
                ),
            )
        }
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
    fun autoRoutesHuaweiAndHonorToCarLife() {
        listOf(
            UsbProjectionDeviceClassifier.HUAWEI_VENDOR_ID,
            UsbProjectionDeviceClassifier.HONOR_VENDOR_ID,
        ).forEach { vendorId ->
            assertEquals(
                UsbProjectionTarget.CARLIFE,
                UsbProjectionDeviceClassifier.classify(vendorId, 0x103a),
            )
            assertEquals(
                UsbProjectionTarget.NONE,
                UsbProjectionDeviceClassifier.classify(
                    vendorId,
                    0x103a,
                    UsbProjectionRoutingMode.ICCOA_ONLY,
                ),
            )
        }
    }

    @Test
    fun autoUsesHuaweiAndHonorDescriptorsWhenVidIsNotDistinctive() {
        listOf("HUAWEI Mobile", "HONOR Device").forEach { manufacturer ->
            assertEquals(
                UsbProjectionTarget.CARLIFE,
                UsbProjectionDeviceClassifier.classifyAttachment(
                    vendorId = 0x1234,
                    productId = 0x5678,
                    manufacturerName = manufacturer,
                    productName = "Android Phone",
                ),
            )
        }
    }

    @Test
    fun unknownUsbDevicesAreSilentInAutoButCarLifeOnlyAttemptsThem() {
        assertEquals(
            UsbProjectionTarget.NONE,
            UsbProjectionDeviceClassifier.classify(0x1234, 0xabcd),
        )
        assertEquals(
            UsbProjectionTarget.CARLIFE,
            UsbProjectionDeviceClassifier.classify(
                0x1234,
                0xabcd,
                UsbProjectionRoutingMode.CARLIFE_ONLY,
            ),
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
    fun genericAoaAccessoryUsesProtocolDescriptorOrExpectedTransition() {
        assertEquals(
            UsbProjectionTarget.NONE,
            UsbProjectionDeviceClassifier.classifyAttachment(
                UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                UsbProjectionDeviceClassifier.AOA_ACCESSORY_PRODUCT_ID,
                manufacturerName = "Other",
                productName = "Accessory",
            ),
        )
        assertEquals(
            UsbProjectionTarget.ICCOA_CARLINK,
            UsbProjectionDeviceClassifier.classifyAttachment(
                UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                UsbProjectionDeviceClassifier.AOA_ACCESSORY_PRODUCT_ID,
                manufacturerName = null,
                productName = null,
                expectedAccessoryTarget = UsbProjectionTarget.ICCOA_CARLINK,
            ),
        )
        assertEquals(
            UsbProjectionTarget.ICCOA_CARLINK,
            UsbProjectionDeviceClassifier.classifyAttachment(
                UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                UsbProjectionDeviceClassifier.AOA_ACCESSORY_ADB_PRODUCT_ID,
                manufacturerName = "ICCOA",
                productName = "CarLink",
            ),
        )
        assertEquals(
            UsbProjectionTarget.CARLIFE,
            UsbProjectionDeviceClassifier.classifyAttachment(
                UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                UsbProjectionDeviceClassifier.AOA_AUDIO_ACCESSORY_PRODUCT_ID,
                manufacturerName = "Baidu",
                productName = "CarLife",
            ),
        )
        assertEquals(
            UsbProjectionTarget.NONE,
            UsbProjectionDeviceClassifier.classifyAttachment(
                UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                UsbProjectionDeviceClassifier.AOA_ACCESSORY_PRODUCT_ID,
                manufacturerName = "ICCOA",
                productName = "CarLink",
                routingMode = UsbProjectionRoutingMode.CARLIFE_ONLY,
            ),
        )
    }

    @Test
    fun carLifeOnlyRejectsAppleAndSingleInterfaceMassStorage() {
        assertEquals(
            UsbProjectionTarget.NONE,
            UsbProjectionDeviceClassifier.classifyAttachment(
                vendorId = IphoneUsbMatcher.APPLE_VENDOR_ID,
                productId = 0x12a8,
                manufacturerName = "Apple Inc.",
                productName = "iPhone",
                routingMode = UsbProjectionRoutingMode.CARLIFE_ONLY,
            ),
        )
        assertEquals(
            UsbProjectionTarget.NONE,
            UsbProjectionDeviceClassifier.classifyAttachment(
                vendorId = 0x1234,
                productId = 0xabcd,
                manufacturerName = "USB",
                productName = "Flash Drive",
                routingMode = UsbProjectionRoutingMode.CARLIFE_ONLY,
                singleMassStorageInterface = true,
            ),
        )
    }
}
