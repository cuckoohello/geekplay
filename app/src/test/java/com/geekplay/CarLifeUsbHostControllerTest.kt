package com.geekplay

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.os.Build
import com.geekplay.protocol.carlife.CarLifeFailure
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeUsbHostControllerTest {
    private val application: Application = RuntimeEnvironment.getApplication()
    private val usbManager =
        application.getSystemService(Application.USB_SERVICE) as UsbManager
    private val shadowUsbManager = shadowOf(usbManager)

    @Test
    fun permittedAccessoryIsPublishedExactlyOnce() {
        val observer = RecordingObserver()
        val controller = controller(observer)
        val accessory = usbDevice("aoa", 0x18d1, 0x2d00)
        shadowUsbManager.addOrUpdateUsbDevice(accessory, true)

        controller.attach(accessory)

        assertEquals(listOf(accessory), observer.ready)
        assertEquals(0, observer.permissionRequests)
        assertTrue(controller.readyDevice() === accessory)
    }

    @Test
    fun permissionDenialIsReportedWithoutStartingAoa() {
        val observer = RecordingObserver()
        val controller = controller(observer)
        val phone = usbDevice("phone", 0x18d1, 0x2d00)
        shadowUsbManager.addOrUpdateUsbDevice(phone, false)

        controller.register()
        controller.attach(phone)
        application.sendBroadcast(
            Intent("${application.packageName}.CARLIFE_USB_PERMISSION")
                .setPackage(application.packageName)
                .putExtra(UsbManager.EXTRA_DEVICE, phone)
                .putExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false),
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, observer.permissionRequests)
        assertEquals(1, observer.permissionDenials)
        assertTrue(observer.ready.isEmpty())
        assertTrue(observer.failures.isEmpty())
    }

    @Test
    fun cancellationStopsDevicePreparationBeforePermissionOrSessionOwnership() {
        val observer = RecordingObserver()
        val controller = controller(observer, cancelled = { true })
        val accessory = usbDevice("aoa", 0x18d1, 0x2d00)
        shadowUsbManager.addOrUpdateUsbDevice(accessory, true)

        controller.attach(accessory)

        assertTrue(observer.ready.isEmpty())
        assertEquals(0, observer.permissionRequests)
        assertFalse(controller.readyDevice() === accessory)
    }

    @Test
    fun usbPermissionIntentIsMutableOnAndroidTwelveAndLater() {
        assertEquals(
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            usbPermissionPendingIntentFlags(Build.VERSION_CODES.S),
        )
    }

    @Test
    fun usbPermissionIntentDoesNotRequestMutableBeforeAndroidTwelve() {
        assertEquals(
            PendingIntent.FLAG_UPDATE_CURRENT,
            usbPermissionPendingIntentFlags(Build.VERSION_CODES.R),
        )
    }

    @Test
    fun permissionGrantWithoutDeviceExtraUsesTheCurrentDevice() {
        val observer = RecordingObserver()
        val controller = controller(observer)
        val phone = usbDevice("phone", 0x18d1, 0x2d00)
        shadowUsbManager.addOrUpdateUsbDevice(phone, false)

        controller.register()
        controller.attach(phone)
        assertEquals(1, observer.permissionRequests)

        shadowUsbManager.addOrUpdateUsbDevice(phone, true)
        application.sendBroadcast(
            Intent("${application.packageName}.CARLIFE_USB_PERMISSION")
                .setPackage(application.packageName)
                .putExtra(UsbManager.EXTRA_PERMISSION_GRANTED, true),
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf(phone), observer.ready)
    }

    private fun controller(
        observer: RecordingObserver,
        cancelled: () -> Boolean = { false },
    ) = CarLifeUsbHostController(
        context = application,
        mainHandler = Handler(Looper.getMainLooper()),
        worker = Executor(Runnable::run),
        observer = observer,
        isCancelled = cancelled,
    )

    private fun usbDevice(
        name: String,
        vendorId: Int,
        productId: Int,
    ): UsbDevice =
        Shadow.newInstanceOf(UsbDevice::class.java).also { device ->
            ReflectionHelpers.setField(device, "mName", name)
            ReflectionHelpers.setField(device, "mVendorId", vendorId)
            ReflectionHelpers.setField(device, "mProductId", productId)
            ReflectionHelpers.setField(
                device,
                "mConfigurations",
                emptyArray<UsbConfiguration>(),
            )
        }

    private class RecordingObserver : CarLifeUsbHostObserver {
        val ready = mutableListOf<UsbDevice>()
        val failures = mutableListOf<CarLifeFailure>()
        var permissionRequests = 0
        var permissionDenials = 0

        override fun onDeviceReady(device: UsbDevice) {
            ready += device
        }

        override fun onPermissionRequested() {
            permissionRequests += 1
        }

        override fun onPermissionDenied() {
            permissionDenials += 1
        }

        override fun onSwitchingToAccessory() = Unit
        override fun onWaitingForAccessory() = Unit
        override fun onDetached(transitionExpected: Boolean) = Unit

        override fun onFailure(failure: CarLifeFailure) {
            failures += failure
        }
    }
}
