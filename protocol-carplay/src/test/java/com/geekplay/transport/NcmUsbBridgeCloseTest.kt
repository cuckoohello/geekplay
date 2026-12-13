package com.geekplay.transport

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28], shadows = [NcmUsbBridgeCloseTest.ConnectionShadow::class])
class NcmUsbBridgeCloseTest {
    @Test
    fun closesInterfacesAndConnectionOwnerAfterAnInFlightBulkWriteCompletes() {
        Scenario.entered = CountDownLatch(1)
        Scenario.release = CountDownLatch(1)
        Scenario.isWriting.set(false)
        Scenario.events.clear()
        val connection = ReflectionHelpers.callConstructor(UsbDeviceConnection::class.java,
            ClassParameter.from(UsbDevice::class.java, null))
        val endpoint = ReflectionHelpers.callConstructor(UsbEndpoint::class.java,
            ClassParameter.from(Int::class.javaPrimitiveType, 1),
            ClassParameter.from(Int::class.javaPrimitiveType, 2),
            ClassParameter.from(Int::class.javaPrimitiveType, 512),
            ClassParameter.from(Int::class.javaPrimitiveType, 0))
        val usbInterface = ReflectionHelpers.callConstructor(UsbInterface::class.java,
            ClassParameter.from(Int::class.javaPrimitiveType, 1),
            ClassParameter.from(Int::class.javaPrimitiveType, 0),
            ClassParameter.from(String::class.java, "ncm"),
            ClassParameter.from(Int::class.javaPrimitiveType, 255),
            ClassParameter.from(Int::class.javaPrimitiveType, 0),
            ClassParameter.from(Int::class.javaPrimitiveType, 0))
        val bridge = NcmUsbBridge(connection, endpoint, endpoint, null, listOf(usbInterface), null,
            Closeable { Scenario.events += "owner-closed" })
        val workers = Executors.newFixedThreadPool(2)
        try {
            val sending = workers.submit { bridge.send(ByteArray(54), 2_000) }
            assertTrue(Scenario.entered.await(2, TimeUnit.SECONDS))
            val closeStarted = CountDownLatch(1)
            val closeFinished = CountDownLatch(1)
            val closing = workers.submit {
                closeStarted.countDown()
                try {
                    bridge.close()
                } finally {
                    closeFinished.countDown()
                }
            }
            assertTrue(closeStarted.await(1, TimeUnit.SECONDS))
            assertFalse(closeFinished.await(100, TimeUnit.MILLISECONDS))
            assertTrue(Scenario.isWriting.get())
            assertTrue(Scenario.events.isEmpty())
            Scenario.release.countDown()
            sending.get(3, TimeUnit.SECONDS)
            closing.get(3, TimeUnit.SECONDS)
            assertEquals(listOf("write-finished", "interface-released", "owner-closed"),
                Scenario.events.toList())
            bridge.close()
            assertEquals(3, Scenario.events.size)
        } finally {
            Scenario.release.countDown()
            bridge.close()
            workers.shutdownNow()
        }
    }

    private object Scenario {
        lateinit var entered: CountDownLatch
        lateinit var release: CountDownLatch
        val isWriting = AtomicBoolean()
        val events = CopyOnWriteArrayList<String>()
    }

    @Implements(UsbDeviceConnection::class)
    class ConnectionShadow {
        @Implementation
        protected fun bulkTransfer(endpoint: UsbEndpoint, bytes: ByteArray, length: Int, timeout: Int): Int {
            Scenario.isWriting.set(true)
            Scenario.entered.countDown()
            assertTrue(Scenario.release.await(3, TimeUnit.SECONDS))
            Scenario.isWriting.set(false)
            Scenario.events += "write-finished"
            return length
        }

        @Implementation
        protected fun releaseInterface(usbInterface: UsbInterface): Boolean {
            assertFalse(Scenario.isWriting.get())
            Scenario.events += "interface-released"
            return true
        }
    }
}
