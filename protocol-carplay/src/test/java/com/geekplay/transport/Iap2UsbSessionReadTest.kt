package com.geekplay.transport

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbRequest
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28], shadows = [Iap2UsbSessionReadTest.ConnectionShadow::class,
    Iap2UsbSessionReadTest.RequestShadow::class])
class Iap2UsbSessionReadTest {
    @Before
    fun resetUsbScenario() {
        Scenario.bytes = ByteArray(0)
        Scenario.timeout = false
        Scenario.cancelResult = false
        Scenario.failDrain = false
        Scenario.completion = Completion.OWNED
        Scenario.cancelled = CountDownLatch(1)
        Scenario.cancellations.set(0)
        Scenario.requestCloses = 0
        Scenario.waits = 0
    }

    @Test
    fun normalCompletionPreservesBytesAndClosesTheRequestOnce() {
        Scenario.bytes = byteArrayOf(1, 2, 3)
        val session = session()
        try {
            assertArrayEquals(Scenario.bytes, session.read(1_000))
            assertEquals(0, Scenario.cancellations.get())
            assertEquals(1, Scenario.requestCloses)
        } finally {
            session.close()
        }
    }

    @Test
    fun completionThatWinsTheCancellationRacePreservesBytesAndAllowsTheNextRead() {
        Scenario.timeout = true
        Scenario.bytes = byteArrayOf(1, 2, 3, 4, 5)
        val session = session()
        try {
            assertArrayEquals(Scenario.bytes, session.read(20))
            assertEquals(1, Scenario.cancellations.get())
            Scenario.timeout = false
            Scenario.bytes = byteArrayOf(6, 7)
            assertArrayEquals(Scenario.bytes, session.read(1_000))
            assertEquals(1, Scenario.cancellations.get())
            assertEquals(2, Scenario.requestCloses)
        } finally {
            session.close()
        }
    }

    @Test
    fun cancelledCompletionPreservesPartialData() {
        Scenario.timeout = true
        Scenario.cancelResult = true
        Scenario.bytes = byteArrayOf(1, 2)
        val session = session()
        try {
            assertArrayEquals(Scenario.bytes, session.read(20))
            assertEquals(1, Scenario.cancellations.get())
            assertEquals(1, Scenario.requestCloses)
        } finally {
            session.close()
        }
    }

    @Test
    fun timeoutWithoutBytesIsAnIdlePollAndTheNextReadRemainsUsable() {
        Scenario.timeout = true
        Scenario.cancelResult = true
        val session = session()
        try {
            assertNull(session.read(20))
            Scenario.timeout = false
            Scenario.bytes = byteArrayOf(3, 4)
            assertArrayEquals(Scenario.bytes, session.read(1_000))
            assertEquals(1, Scenario.cancellations.get())
            assertEquals(2, Scenario.requestCloses)
        } finally {
            session.close()
        }
    }

    @Test
    fun unexpectedCompletionFailsTheSessionAndCleansUpItsOwnedRequest() {
        Scenario.completion = Completion.OTHER
        val session = session()
        try {
            val failure = assertThrows(IphoneUsbException.DeviceUnavailable::class.java) {
                session.read(1_000)
            }
            assertTrue(failure.message.orEmpty().contains("unexpected USB request"))
            assertEquals(1, Scenario.cancellations.get())
            assertEquals(1, Scenario.requestCloses)
            assertThrows(IphoneUsbException.DeviceUnavailable::class.java) { session.read(1_000) }
        } finally {
            session.close()
        }
    }

    @Test
    fun missingCompletionFailsTheSessionAndCleansUpItsOwnedRequest() {
        Scenario.completion = Completion.NONE
        val session = session()
        try {
            val failure = assertThrows(IphoneUsbException.DeviceUnavailable::class.java) {
                session.read(1_000)
            }
            assertTrue(failure.message.orEmpty().contains("could not complete"))
            assertEquals(1, Scenario.cancellations.get())
            assertEquals(1, Scenario.requestCloses)
            assertThrows(IphoneUsbException.DeviceUnavailable::class.java) { session.read(1_000) }
        } finally {
            session.close()
        }
    }

    @Test
    @Config(sdk = [28])
    fun failedCancellationDrainFailsTheSessionWithoutDeliveringData() {
        Scenario.timeout = true
        Scenario.failDrain = true
        Scenario.bytes = byteArrayOf(1, 2)
        val session = session()
        try {
            val failure = assertThrows(IphoneUsbException.DeviceUnavailable::class.java) {
                session.read(20)
            }
            assertTrue(failure.message.orEmpty().contains("draining cancelled"))
            assertEquals(1, Scenario.requestCloses)
            assertThrows(IphoneUsbException.DeviceUnavailable::class.java) { session.read(1_000) }
        } finally {
            session.close()
        }
    }

    private fun session(): Iap2UsbSession {
        val connection = ReflectionHelpers.callConstructor(UsbDeviceConnection::class.java,
            ClassParameter.from(UsbDevice::class.java, null))
        val endpoint = ReflectionHelpers.callConstructor(UsbEndpoint::class.java,
            ClassParameter.from(Int::class.javaPrimitiveType, 0x81),
            ClassParameter.from(Int::class.javaPrimitiveType, 2),
            ClassParameter.from(Int::class.javaPrimitiveType, 512),
            ClassParameter.from(Int::class.javaPrimitiveType, 0))
        val usbInterface = ReflectionHelpers.callConstructor(UsbInterface::class.java,
            ClassParameter.from(Int::class.javaPrimitiveType, 0),
            ClassParameter.from(Int::class.javaPrimitiveType, 0),
            ClassParameter.from(String::class.java, "test"),
            ClassParameter.from(Int::class.javaPrimitiveType, 255),
            ClassParameter.from(Int::class.javaPrimitiveType, 0),
            ClassParameter.from(Int::class.javaPrimitiveType, 0))
        return Iap2UsbSession(connection, endpoint, endpoint, usbInterface, Closeable {})
    }

    private enum class Completion { OWNED, OTHER, NONE }

    private object Scenario {
        lateinit var request: UsbRequest
        lateinit var cancelled: CountDownLatch
        var bytes = ByteArray(0)
        var timeout = false
        var cancelResult = false
        var failDrain = false
        var completion = Completion.OWNED
        val cancellations = AtomicInteger()
        var requestCloses = 0
        var waits = 0

        fun complete(): UsbRequest? = when (completion) {
            Completion.OWNED -> request
            Completion.OTHER -> UsbRequest()
            Completion.NONE -> null
        }
    }

    @Implements(UsbDeviceConnection::class)
    class ConnectionShadow {
        @Implementation
        protected fun requestWait(): UsbRequest? {
            if (Scenario.timeout) {
                assertTrue(Scenario.cancelled.await(2, TimeUnit.SECONDS))
            }
            return Scenario.complete()
        }

        @Implementation(minSdk = 26)
        protected fun requestWait(timeoutMillis: Long): UsbRequest? {
            Scenario.waits++
            if (Scenario.timeout && (Scenario.waits == 1 || Scenario.failDrain)) {
                throw TimeoutException()
            }
            return Scenario.complete()
        }

        @Implementation
        protected fun releaseInterface(usbInterface: UsbInterface): Boolean = true
    }

    @Implements(UsbRequest::class)
    class RequestShadow {
        @RealObject
        private lateinit var request: UsbRequest

        @Implementation
        protected fun initialize(connection: UsbDeviceConnection, endpoint: UsbEndpoint): Boolean {
            Scenario.request = request
            return true
        }

        @Implementation
        protected fun queue(buffer: ByteBuffer, length: Int): Boolean {
            buffer.put(Scenario.bytes)
            return true
        }

        @Implementation(minSdk = 26)
        protected fun queue(buffer: ByteBuffer): Boolean = queue(buffer, buffer.remaining())

        @Implementation
        protected fun cancel(): Boolean {
            Scenario.cancellations.incrementAndGet()
            Scenario.cancelled.countDown()
            return Scenario.cancelResult
        }

        @Implementation
        protected fun close() {
            if (request === Scenario.request) Scenario.requestCloses++
        }
    }
}
