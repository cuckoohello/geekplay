package com.geekplay.protocol.carlife

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeWiredTransportTest {
    @Test
    fun allOfficialAoaAccessoryProductsAreRecognized() {
        for (productId in 0x2d00..0x2d05) {
            assertTrue(
                "product=0x${productId.toString(16)}",
                CarLifeWiredTransport.isAccessory(usbDevice(0x18d1, productId)),
            )
        }
    }

    @Test
    fun normalAndroidAndAppleDevicesStillRequireExplicitPreparationOrRouting() {
        assertFalse(CarLifeWiredTransport.isAccessory(usbDevice(0x12d1, 0x107e)))
        assertFalse(CarLifeWiredTransport.isAccessory(usbDevice(0x05ac, 0x12a8)))
        assertFalse(CarLifeWiredTransport.isAccessory(usbDevice(0x18d1, 0x4ee7)))
    }

    @Test
    fun potentialPhoneClassifierAcceptsAoaAdbAndMtp() {
        assertTrue(
            CarLifeWiredTransport.isPotentialPhone(
                vendorId = 0x18d1,
                productId = 0x2d00,
                interfaces = emptyList(),
            ),
        )
        assertTrue(
            CarLifeWiredTransport.isPotentialPhone(
                vendorId = 0x12d1,
                productId = 0x107e,
                interfaces = listOf(
                    CarLifeUsbInterfaceIdentity(
                        classCode = UsbConstants.USB_CLASS_VENDOR_SPEC,
                        subclassCode = 0x42,
                        protocolCode = 0x01,
                    ),
                ),
            ),
        )
        assertTrue(
            CarLifeWiredTransport.isPotentialPhone(
                vendorId = 0x04e8,
                productId = 0x6860,
                interfaces = listOf(
                    CarLifeUsbInterfaceIdentity(UsbConstants.USB_CLASS_STILL_IMAGE),
                ),
            ),
        )
    }

    @Test
    fun potentialPhoneClassifierRejectsAppleStorageHidAndVideoDevices() {
        assertFalse(
            CarLifeWiredTransport.isPotentialPhone(
                vendorId = 0x05ac,
                productId = 0x12a8,
                interfaces = listOf(
                    CarLifeUsbInterfaceIdentity(UsbConstants.USB_CLASS_STILL_IMAGE),
                ),
            ),
        )
        listOf(
            UsbConstants.USB_CLASS_MASS_STORAGE,
            UsbConstants.USB_CLASS_HID,
            UsbConstants.USB_CLASS_VIDEO,
        ).forEach { classCode ->
            assertFalse(
                CarLifeWiredTransport.isPotentialPhone(
                    vendorId = 0x1234,
                    productId = 0x5678,
                    interfaces = listOf(CarLifeUsbInterfaceIdentity(classCode)),
                ),
            )
        }
    }

    private fun usbDevice(vendorId: Int, productId: Int): UsbDevice =
        Shadow.newInstanceOf(UsbDevice::class.java).also { device ->
            ReflectionHelpers.setField(device, "mName", "test-device")
            ReflectionHelpers.setField(device, "mVendorId", vendorId)
            ReflectionHelpers.setField(device, "mProductId", productId)
        }
}
