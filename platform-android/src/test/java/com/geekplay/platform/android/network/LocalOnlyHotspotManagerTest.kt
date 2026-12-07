package com.geekplay.platform.android.network

import android.net.wifi.WifiManager
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class LocalOnlyHotspotManagerTest {
    @Test
    fun interruptedStartupKeepsItsCallbackAliveUntilThePendingRequestEnds() {
        val requested = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val callback = AtomicReference<WifiManager.LocalOnlyHotspotCallback>()
        val failure = AtomicReference<Throwable>()
        val manager = LocalOnlyHotspotManager(RuntimeEnvironment.getApplication()) { pending, _ ->
            callback.set(pending)
            requested.countDown()
        }
        val worker = Thread {
            try {
                manager.start(10_000)
            } catch (error: Throwable) {
                failure.set(error)
            } finally {
                finished.countDown()
            }
        }.apply { start() }
        try {
            assertTrue(requested.await(3, TimeUnit.SECONDS))
            worker.interrupt()
            assertFalse("acquisition must not release ownership before Android answers", finished.await(150, TimeUnit.MILLISECONDS))
            callback.get().onFailed(WifiManager.LocalOnlyHotspotCallback.ERROR_GENERIC)
            assertTrue(finished.await(3, TimeUnit.SECONDS))
            assertTrue(failure.get() is IOException && failure.get() !is HeadUnitNetworkException)
        } finally {
            callback.get()?.onFailed(WifiManager.LocalOnlyHotspotCallback.ERROR_GENERIC)
            manager.close()
            worker.join(3_000)
        }
    }
}
