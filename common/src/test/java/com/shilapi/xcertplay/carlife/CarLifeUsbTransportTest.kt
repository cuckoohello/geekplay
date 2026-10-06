package com.shilapi.xcertplay.carlife

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import java.io.IOException
import java.util.ArrayDeque
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeUsbTransportTest {
    @Test
    fun bulkEndpointsAreSelectedByTypeAndDirectionInsteadOfIndex() {
        val interruptInput = endpoint(
            address = UsbConstants.USB_DIR_IN or 3,
            attributes = UsbConstants.USB_ENDPOINT_XFER_INT,
        )
        val bulkOutput = endpoint(
            address = UsbConstants.USB_DIR_OUT or 2,
            attributes = UsbConstants.USB_ENDPOINT_XFER_BULK,
        )
        val bulkInput = endpoint(
            address = UsbConstants.USB_DIR_IN or 1,
            attributes = UsbConstants.USB_ENDPOINT_XFER_BULK,
        )
        val usbInterface = usbInterface(
            interruptInput,
            bulkOutput,
            bulkInput,
        )
        val device = usbDevice(usbInterface)

        val endpoints = AndroidCarLifeUsbStreamFactory.findBulkEndpoints(device)

        assertNotNull(endpoints)
        assertEquals(usbInterface, endpoints?.usbInterface)
        assertEquals(bulkInput, endpoints?.inputEndpoint)
        assertEquals(bulkOutput, endpoints?.outputEndpoint)
    }

    @Test
    fun writerSendsOuterHeaderAndBodyAsSeparateTransfers() {
        val calls = mutableListOf<WriteCall>()
        val writer = writer { _, offset, byteCount, timeoutMillis ->
            calls += WriteCall(offset, byteCount, timeoutMillis)
            byteCount
        }

        writer.send(ByteArray(20))

        assertEquals(
            listOf(
                WriteCall(offset = 0, byteCount = 8, timeoutMillis = 5_000),
                WriteCall(offset = 8, byteCount = 12, timeoutMillis = 5_000),
            ),
            calls,
        )
    }

    @Test
    fun writerContinuesBodyAfterShortTransfer() {
        val responses = ArrayDeque(listOf(8, 5, 7))
        val calls = mutableListOf<WriteCall>()
        val writer = writer { _, offset, byteCount, timeoutMillis ->
            calls += WriteCall(offset, byteCount, timeoutMillis)
            responses.removeFirst()
        }

        writer.send(ByteArray(20))

        assertEquals(
            listOf(
                WriteCall(offset = 0, byteCount = 8, timeoutMillis = 5_000),
                WriteCall(offset = 8, byteCount = 12, timeoutMillis = 5_000),
                WriteCall(offset = 13, byteCount = 7, timeoutMillis = 5_000),
            ),
            calls,
        )
    }

    @Test
    fun writerRejectsFailedBodyTransfer() {
        val responses = ArrayDeque(listOf(8, -1))
        val writer = writer { _, _, _, _ -> responses.removeFirst() }

        assertThrows(IOException::class.java) {
            writer.send(ByteArray(20))
        }
    }

    private fun writer(transfer: CarLifeUsbBulkTransfer): CarLifeUsbWriter =
        CarLifeUsbWriter(
            maxTransferBytes = 16 * 1024,
            timeoutMillis = 5_000,
            transfer = transfer,
        )

    private fun endpoint(address: Int, attributes: Int): UsbEndpoint =
        Shadow.newInstanceOf(UsbEndpoint::class.java).also { endpoint ->
            ReflectionHelpers.setField(endpoint, "mAddress", address)
            ReflectionHelpers.setField(endpoint, "mAttributes", attributes)
            ReflectionHelpers.setField(endpoint, "mMaxPacketSize", 512)
            ReflectionHelpers.setField(endpoint, "mInterval", 0)
        }

    private fun usbInterface(vararg endpoints: UsbEndpoint): UsbInterface =
        Shadow.newInstanceOf(UsbInterface::class.java).also { usbInterface ->
            ReflectionHelpers.setField(usbInterface, "mId", 0)
            ReflectionHelpers.setField(usbInterface, "mAlternateSetting", 0)
            ReflectionHelpers.setField(usbInterface, "mName", "CarLife")
            ReflectionHelpers.setField(usbInterface, "mClass", 0xff)
            ReflectionHelpers.setField(usbInterface, "mSubclass", 0)
            ReflectionHelpers.setField(usbInterface, "mProtocol", 0)
            ReflectionHelpers.setField(usbInterface, "mEndpoints", endpoints)
        }

    private fun usbDevice(usbInterface: UsbInterface): UsbDevice =
        Shadow.newInstanceOf(UsbDevice::class.java).also { device ->
            ReflectionHelpers.setField(device, "mName", "test-accessory")
            ReflectionHelpers.setField(device, "mVendorId", 0x18d1)
            ReflectionHelpers.setField(device, "mProductId", 0x2d00)
            ReflectionHelpers.setField(device, "mInterfaces", arrayOf(usbInterface))
        }

    private data class WriteCall(
        val offset: Int,
        val byteCount: Int,
        val timeoutMillis: Int,
    )
}
