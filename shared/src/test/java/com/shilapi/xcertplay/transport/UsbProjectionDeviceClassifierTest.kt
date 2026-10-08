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
        assertEquals(
            UsbProjectionTarget.NONE,
            UsbProjectionDeviceClassifier.classify(
                IphoneUsbMatcher.APPLE_VENDOR_ID,
                0x12a8,
                UsbProjectionRoutingMode.CARLIFE_ONLY,
            ),
        )
    }

    @Test
    fun autoRoutesSupportedAndroidVendorsToCarLife() {
        listOf(
            UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
            UsbProjectionDeviceClassifier.HUAWEI_VENDOR_ID,
            UsbProjectionDeviceClassifier.HONOR_VENDOR_ID,
            UsbProjectionDeviceClassifier.OPPO_VENDOR_ID,
            UsbProjectionDeviceClassifier.XIAOMI_VENDOR_ID,
            UsbProjectionDeviceClassifier.ONEPLUS_VENDOR_ID,
            UsbProjectionDeviceClassifier.VIVO_VENDOR_ID,
        ).forEach { vendorId ->
            assertEquals(
                UsbProjectionTarget.CARLIFE,
                UsbProjectionDeviceClassifier.classify(vendorId, 0x1234),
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
    fun genericAoaAccessoryRequiresCarLifeDescriptorOrExpectedTransition() {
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
            UsbProjectionTarget.CARLIFE,
            UsbProjectionDeviceClassifier.classifyAttachment(
                UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                UsbProjectionDeviceClassifier.AOA_ACCESSORY_PRODUCT_ID,
                manufacturerName = null,
                productName = null,
                expectedAccessoryTarget = UsbProjectionTarget.CARLIFE,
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
            UsbProjectionTarget.CARLIFE,
            UsbProjectionDeviceClassifier.classifyAttachment(
                UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                UsbProjectionDeviceClassifier.AOA_ACCESSORY_PRODUCT_ID,
                manufacturerName = "Other",
                productName = "Accessory",
                routingMode = UsbProjectionRoutingMode.CARLIFE_ONLY,
            ),
        )
    }

    @Test
    fun autoRoutesHuaweiAndHonorAoaDescriptorsToCarLife() {
        listOf(
            Triple(
                UsbProjectionDeviceClassifier.AOA_ACCESSORY_ADB_PRODUCT_ID,
                "HONOR",
                "NTH-AN00",
            ),
            Triple(
                UsbProjectionDeviceClassifier.AOA_AUDIO_ACCESSORY_PRODUCT_ID,
                "HUAWEI",
                "Android Phone",
            ),
        ).forEach { (productId, manufacturerName, productName) ->
            assertEquals(
                UsbProjectionTarget.CARLIFE,
                UsbProjectionDeviceClassifier.classifyAttachment(
                    vendorId = UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                    productId = productId,
                    manufacturerName = manufacturerName,
                    productName = productName,
                    routingMode = UsbProjectionRoutingMode.AUTO,
                ),
            )
        }
    }

    @Test
    fun allAoaAccessoryProductIdsAreRecognized() {
        (0x2d00..0x2d05).forEach { productId ->
            assertTrue(
                UsbProjectionDeviceClassifier.isAccessoryMode(
                    UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                    productId,
                ),
            )
        }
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
