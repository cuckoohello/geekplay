package com.geekplay.orchestration

import com.geekplay.platform.android.network.HeadUnitNetworkBackend
import com.geekplay.platform.android.network.HeadUnitNetworkEndpoint
import com.geekplay.platform.android.network.HeadUnitNetworkLease
import com.geekplay.platform.android.network.HeadUnitNetworkRestoreOutcome
import com.geekplay.platform.android.network.HeadUnitWifiCredentials
import com.geekplay.platform.android.network.HeadUnitWifiSecurity
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayNetworkPreparationTest {
    @Test(timeout = 3_000)
    fun acquisitionRunsIndependentlyAndClaimTransfersOwnershipOnce() {
        val entered = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val lease = Lease()
        val preparation = CarPlayNetworkPreparation {
            entered.countDown()
            proceed.await()
            lease
        }
        try {
            assertTrue(entered.await(1, TimeUnit.SECONDS))
            // The caller can prepare Bluetooth while the network worker is blocked.
            assertEquals(0, lease.closes.get())
            proceed.countDown()
            assertSame(lease, preparation.await())
            assertThrows(IllegalStateException::class.java) { preparation.await() }
            preparation.close()
            assertEquals(0, lease.closes.get())
            lease.close()
            assertEquals(1, lease.closes.get())
        } finally {
            proceed.countDown()
            preparation.close()
        }
    }

    @Test(timeout = 3_000)
    fun cancellationWaitsForLateBackendResultAndDisposesItOnce() {
        val entered = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val returnLate = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val closeError = AtomicReference<Throwable>()
        val lease = Lease()
        val preparation = CarPlayNetworkPreparation {
            entered.countDown()
            try {
                returnLate.await()
            } catch (_: InterruptedException) {
                // Emulates a platform call that completes after cancellation.
                interrupted.countDown()
                returnLate.await()
            }
            lease
        }
        try {
            assertTrue(entered.await(1, TimeUnit.SECONDS))
            Thread {
                try {
                    preparation.close()
                } catch (error: Throwable) {
                    closeError.set(error)
                } finally {
                    closed.countDown()
                }
            }.start()
            assertTrue(interrupted.await(1, TimeUnit.SECONDS))
            assertFalse(closed.await(50, TimeUnit.MILLISECONDS))
            returnLate.countDown()
            assertTrue(closed.await(1, TimeUnit.SECONDS))
            closeError.get()?.let { throw AssertionError(it) }
            assertEquals(1, lease.closes.get())
            preparation.close()
            assertEquals(1, lease.closes.get())
            assertThrows(IOException::class.java) { preparation.await() }
        } finally {
            returnLate.countDown()
            preparation.close()
        }
    }

    @Test(timeout = 3_000)
    fun unclaimedSuccessfulAcquisitionIsReleasedOnClose() {
        val acquired = CountDownLatch(1)
        val lease = Lease()
        val preparation = CarPlayNetworkPreparation {
            acquired.countDown()
            lease
        }
        assertTrue(acquired.await(1, TimeUnit.SECONDS))
        preparation.close()
        preparation.close()
        assertEquals(1, lease.closes.get())
    }

    @Test(timeout = 3_000)
    fun acquisitionFailureKeepsItsOriginalCause() {
        val failure = IOException("network unavailable")
        CarPlayNetworkPreparation { throw failure }.use { preparation ->
            assertSame(failure, assertThrows(IOException::class.java) { preparation.await() })
        }
    }

    private class Lease : HeadUnitNetworkLease {
        val closes = AtomicInteger()
        override val endpoint = HeadUnitNetworkEndpoint(
            credentials = HeadUnitWifiCredentials("test", "password", HeadUnitWifiSecurity.WPA2),
            channel = 0,
            frequencyMHz = null,
            bssid = null,
            interfaceName = null,
            hostAddress = null,
            bandLabel = "auto",
            backend = HeadUnitNetworkBackend.WIFI_DIRECT,
        )
        override fun close(): HeadUnitNetworkRestoreOutcome {
            closes.incrementAndGet()
            return HeadUnitNetworkRestoreOutcome()
        }
    }
}
