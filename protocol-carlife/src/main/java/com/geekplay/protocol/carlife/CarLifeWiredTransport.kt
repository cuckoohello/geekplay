package com.geekplay.protocol.carlife

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager

object CarLifeWiredTransport {
    fun isAccessory(device: UsbDevice): Boolean =
        device.vendorId == GOOGLE_VENDOR_ID &&
            device.productId in MIN_ACCESSORY_PRODUCT_ID..MAX_ACCESSORY_PRODUCT_ID

    fun isPotentialPhone(device: UsbDevice): Boolean =
        isPotentialPhone(
            vendorId = device.vendorId,
            productId = device.productId,
            interfaces = (0 until device.interfaceCount).map { index ->
                val usbInterface = device.getInterface(index)
                CarLifeUsbInterfaceIdentity(
                    classCode = usbInterface.interfaceClass,
                    subclassCode = usbInterface.interfaceSubclass,
                    protocolCode = usbInterface.interfaceProtocol,
                )
            },
        )

    /**
     * Requests AOA accessory mode for a permitted Android USB device.
     *
     * A successful request causes USB re-enumeration. The caller must wait for the new accessory
     * device and then create the CarLife Session with that device.
     */
    fun prepareAccessory(context: Context, device: UsbDevice) {
        if (isAccessory(device)) return
        val usbManager =
            context.applicationContext.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(device)) {
            throw CarLifeConnectionException(
                CarLifeFailureKind.USB_PERMISSION_DENIED,
                "USB permission is required before CarLife AOA negotiation",
            )
        }
        CarLifeUsbTransition.markExpected(context)
        try {
            AndroidCarLifeAoaSwitcher.switchToAccessory(usbManager, device)
        } catch (error: Throwable) {
            CarLifeUsbTransition.clear(context)
            throw error
        }
    }

    fun isAccessoryTransitionExpected(context: Context): Boolean =
        CarLifeUsbTransition.isExpected(context)

    fun clearAccessoryTransition(context: Context) {
        CarLifeUsbTransition.clear(context)
    }

    fun isPotentialPhone(
        vendorId: Int,
        productId: Int,
        interfaces: List<CarLifeUsbInterfaceIdentity>,
    ): Boolean {
        if (vendorId == APPLE_VENDOR_ID) return false
        if (
            vendorId == GOOGLE_VENDOR_ID &&
            productId in MIN_ACCESSORY_PRODUCT_ID..MAX_ACCESSORY_PRODUCT_ID
        ) {
            return true
        }
        return interfaces.any { identity ->
            identity.classCode in PHONE_INTERFACE_CLASSES ||
                identity.classCode == UsbConstants.USB_CLASS_VENDOR_SPEC &&
                identity.subclassCode == ADB_SUBCLASS &&
                identity.protocolCode == ADB_PROTOCOL
        }
    }

    private val PHONE_INTERFACE_CLASSES = setOf(
        UsbConstants.USB_CLASS_COMM,
        UsbConstants.USB_CLASS_STILL_IMAGE,
        UsbConstants.USB_CLASS_CDC_DATA,
        UsbConstants.USB_CLASS_WIRELESS_CONTROLLER,
        UsbConstants.USB_CLASS_MISC,
    )
    private const val GOOGLE_VENDOR_ID = 0x18d1
    private const val MIN_ACCESSORY_PRODUCT_ID = 0x2d00
    private const val MAX_ACCESSORY_PRODUCT_ID = 0x2d05
    private const val APPLE_VENDOR_ID = 0x05ac
    private const val ADB_SUBCLASS = 0x42
    private const val ADB_PROTOCOL = 0x01
}

data class CarLifeUsbInterfaceIdentity(
    val classCode: Int,
    val subclassCode: Int = 0,
    val protocolCode: Int = 0,
)
