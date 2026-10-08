package com.shilapi.xcertplay.carlife

import android.app.Activity
import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Looper
import android.view.View
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.WiredProjectionMode
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class CarLifeControllerTest {
    private lateinit var activity: Activity
    private lateinit var device: UsbDevice

    @Before
    fun setUp() {
        AirPlayPersistence.saveWiredProjectionMode(
            RuntimeEnvironment.getApplication(),
            WiredProjectionMode.BOTH,
        )
        CarLifeUsbTransition.clear(RuntimeEnvironment.getApplication())
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        device = usbDevice(UsbProjectionDeviceClassifier.HUAWEI_VENDOR_ID, 0x103a)
    }

    @After
    fun tearDown() {
        activity.finish()
    }

    @Test
    fun nativeCallbacksAdvanceThroughProtocolToRunning() {
        device = accessoryDevice()
        attachDevice(hasPermission = true)
        val statuses = mutableListOf<CarLifeStatus>()
        val factory = FakeFactory()
        val controller = controller(factory, statuses)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(CarLifeStatus.StartingProtocol, statuses.last())
        assertEquals(CarLifeTransport.USB_AOA, factory.transport)
        assertSame(device, factory.usbDevice)
        factory.listener.onAttached()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(CarLifeStatus.NegotiatingProtocol(0), statuses.last())

        factory.listener.onProgress(30)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(CarLifeStatus.Authenticating, statuses.last())

        factory.listener.onEstablished()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(CarLifeStatus.PreparingDisplay, statuses.last())

        factory.listener.onFirstVideoPacket()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(CarLifeStatus.Running, statuses.last())

        controller.close()
        assertEquals(1, factory.session.closeCount)
    }

    @Test
    fun authenticationFailureMapsToStableFailureCode() {
        device = accessoryDevice()
        attachDevice(hasPermission = true)
        val statuses = mutableListOf<CarLifeStatus>()
        val factory = FakeFactory()
        val controller = controller(factory, statuses)
        shadowOf(Looper.getMainLooper()).idle()

        factory.listener.onAuthenticationFailed()
        shadowOf(Looper.getMainLooper()).idle()

        val failure = (statuses.last() as CarLifeStatus.Failed).error
        assertEquals(CarLifeFailureKind.AUTHENTICATION_FAILED, failure.kind)
        assertEquals("CL-203", failure.code)
        assertEquals(1, factory.session.closeCount)
        controller.close()
    }

    @Test
    fun retryAfterRuntimeFailureRebuildsUsbProtocolSession() {
        device = accessoryDevice()
        attachDevice(hasPermission = true)
        val statuses = mutableListOf<CarLifeStatus>()
        val factory = FakeFactory()
        val controller = controller(factory, statuses)
        shadowOf(Looper.getMainLooper()).idle()
        val firstSession = factory.session

        factory.listener.onRuntimeFailure(java.io.IOException("USB transport stopped"))
        shadowOf(Looper.getMainLooper()).idle()
        controller.retry()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(2, factory.createCount)
        assertEquals(1, firstSession.closeCount)
        assertEquals(CarLifeStatus.StartingProtocol, statuses.last())
        controller.close()
    }

    @Test
    fun closeSessionClosesTransportBeforeRemovingProjectionView() {
        device = accessoryDevice()
        attachDevice(hasPermission = true)
        val events = mutableListOf<String>()
        val factory = FakeFactory()
        val controller = controller(
            factory = factory,
            statuses = mutableListOf(),
            onProjectionView = { view ->
                if (view == null) events += "view-removed"
            },
        )
        shadowOf(Looper.getMainLooper()).idle()
        events.clear()
        factory.session.onClose = { events += "session-closed" }

        controller.close()

        assertEquals(listOf("session-closed", "view-removed"), events)
    }

    @Test
    fun noUsbPermissionTimesOutWithTypedPermissionFailure() {
        attachDevice(hasPermission = false)
        val statuses = mutableListOf<CarLifeStatus>()
        val factory = FakeFactory()
        val controller = controller(factory, statuses)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(0, factory.createCount)
        shadowOf(Looper.getMainLooper()).idleFor(
            Duration.ofMillis(CarLifeController.INITIAL_CONNECTION_TIMEOUT_MILLIS + 1),
        )

        assertEquals(
            CarLifeFailureKind.USB_PERMISSION_DENIED,
            (statuses.last() as CarLifeStatus.Failed).error.kind,
        )
        controller.close()
    }

    @Test
    fun permittedPhoneRunsAoaSwitchWithoutCreatingSession() {
        attachDevice(hasPermission = true)
        val statuses = mutableListOf<CarLifeStatus>()
        val factory = FakeFactory()
        val switcher = RecordingAoaSwitcher()
        val controller = controller(factory, statuses, switcher)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(switcher.called.await(2, TimeUnit.SECONDS))
        assertSame(device, switcher.device)
        assertEquals(0, factory.createCount)
        assertEquals(CarLifeStatus.SwitchingUsbMode, statuses.last())
        assertTrue(CarLifeUsbTransition.isExpected(activity))
        controller.close()
    }

    @Test
    fun lateOriginalDeviceDetachDoesNotTearDownReenumeratedAccessory() {
        val originalDevice = device
        attachDevice(hasPermission = true)
        val statuses = mutableListOf<CarLifeStatus>()
        val factory = FakeFactory()
        val controller = controller(factory, statuses)
        shadowOf(Looper.getMainLooper()).idle()
        val accessory = accessoryDevice()
        val manager = activity.getSystemService(Context.USB_SERVICE) as UsbManager
        shadowOf(manager).addOrUpdateUsbDevice(accessory, true)

        controller.onUsbAttached(accessory)
        shadowOf(Looper.getMainLooper()).idle()
        controller.onUsbDetached(originalDevice)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(CarLifeStatus.StartingProtocol, statuses.last())
        assertEquals(0, factory.session.closeCount)
        controller.close()
    }

    @Test
    fun permittedPhoneThatDoesNotReenumerateGetsAoaTimeout() {
        attachDevice(hasPermission = true)
        val statuses = mutableListOf<CarLifeStatus>()
        val factory = FakeFactory()
        val controller = controller(factory, statuses)
        shadowOf(Looper.getMainLooper()).idle()

        shadowOf(Looper.getMainLooper()).idleFor(
            Duration.ofMillis(CarLifeController.INITIAL_CONNECTION_TIMEOUT_MILLIS + 1),
        )

        assertEquals(
            CarLifeFailureKind.AOA_SWITCH_TIMEOUT,
            (statuses.last() as CarLifeStatus.Failed).error.kind,
        )
        controller.close()
    }

    @Test
    fun attachedAccessoryThatDoesNotFinishHandshakeGetsProtocolTimeout() {
        device = accessoryDevice()
        attachDevice(hasPermission = true)
        val statuses = mutableListOf<CarLifeStatus>()
        val factory = FakeFactory()
        val controller = controller(factory, statuses)
        shadowOf(Looper.getMainLooper()).idle()
        factory.listener.onAttached()
        shadowOf(Looper.getMainLooper()).idle()

        shadowOf(Looper.getMainLooper()).idleFor(
            Duration.ofMillis(CarLifeController.PROTOCOL_TIMEOUT_MILLIS + 1),
        )

        assertEquals(
            CarLifeFailureKind.PROTOCOL_TIMEOUT,
            (statuses.last() as CarLifeStatus.Failed).error.kind,
        )
        factory.listener.onFirstVideoPacket()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(statuses.last() is CarLifeStatus.Failed)
        controller.close()
    }

    @Test
    fun establishedPhoneWithoutVideoGetsMediaTimeout() {
        device = accessoryDevice()
        attachDevice(hasPermission = true)
        val statuses = mutableListOf<CarLifeStatus>()
        val factory = FakeFactory()
        val controller = controller(factory, statuses)
        shadowOf(Looper.getMainLooper()).idle()
        factory.listener.onEstablished()
        shadowOf(Looper.getMainLooper()).idle()

        shadowOf(Looper.getMainLooper()).idleFor(
            Duration.ofMillis(CarLifeController.MEDIA_TIMEOUT_MILLIS + 1),
        )

        assertEquals(
            CarLifeFailureKind.MEDIA_START_FAILED,
            (statuses.last() as CarLifeStatus.Failed).error.kind,
        )
        controller.close()
    }

    private fun controller(
        factory: FakeFactory,
        statuses: MutableList<CarLifeStatus>,
        switcher: CarLifeAoaSwitcher = CarLifeAoaSwitcher { _, _ -> },
        onProjectionView: (View?) -> Unit = {},
    ): CarLifeController = CarLifeController(
        activity = activity,
        initialDevice = device,
        reportStatus = statuses::add,
        onProjectionView = onProjectionView,
        sessionFactory = factory,
        aoaSwitcher = switcher,
    )

    private fun attachDevice(hasPermission: Boolean) {
        val manager = activity.getSystemService(Context.USB_SERVICE) as UsbManager
        shadowOf(manager).addOrUpdateUsbDevice(device, hasPermission)
    }

    private fun accessoryDevice(): UsbDevice =
        usbDevice(
            UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
            UsbProjectionDeviceClassifier.AOA_ACCESSORY_PRODUCT_ID,
        )

    private fun usbDevice(vendorId: Int, productId: Int): UsbDevice =
        Shadow.newInstanceOf(UsbDevice::class.java).also { usb ->
            ReflectionHelpers.setField(usb, "mName", "test-usb")
            ReflectionHelpers.setField(usb, "mVendorId", vendorId)
            ReflectionHelpers.setField(usb, "mProductId", productId)
        }

    private class RecordingAoaSwitcher : CarLifeAoaSwitcher {
        val called = CountDownLatch(1)
        @Volatile var device: UsbDevice? = null

        override fun switchToAccessory(usbManager: UsbManager, device: UsbDevice) {
            this.device = device
            called.countDown()
        }
    }

    private class FakeFactory : CarLifeSessionFactory {
        lateinit var listener: CarLifeSessionListener
        lateinit var session: FakeSession
        lateinit var transport: CarLifeTransport
        var usbDevice: UsbDevice? = null
        var createCount = 0

        override fun create(
            context: Context,
            transport: CarLifeTransport,
            usbDevice: UsbDevice?,
            listener: CarLifeSessionListener,
        ): CarLifeSession {
            createCount++
            this.transport = transport
            this.usbDevice = usbDevice
            this.listener = listener
            session = FakeSession(View(context))
            return session
        }
    }

    private class FakeSession(
        override val projectionView: View,
    ) : CarLifeSession {
        var closeCount = 0
        var onClose: () -> Unit = {}

        override fun start() = Unit
        override fun onResume() = Unit
        override fun onPause() = Unit

        override fun close() {
            closeCount++
            onClose()
        }
    }
}
