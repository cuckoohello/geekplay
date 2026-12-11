package com.geekplay.platform.android.network

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class RetainedHeadUnitNetworkOwnerTest {
    @Test
    fun matchingReconnectValidatesAndTransfersWithoutClosingPhysicalNetwork() {
        val rig = Rig()
        val first = rig.acquire()
        assertTrue(rig.owner.retainForReconnect(first))
        val second = rig.acquire()
        assertNotSame(first, second)
        assertSame(first.endpoint, second.endpoint)
        assertEquals(1, rig.acquisitions)
        assertEquals(1, rig.physical[0].validations)
        first.close()
        rig.expiries[0]()
        assertEquals(0, rig.physical[0].closes)
        second.close()
        second.close()
        assertEquals(1, rig.physical[0].closes)
    }

    @Test
    fun expiryReleasesIdleNetworkAndOldTimerCannotReleaseANewerRetention() {
        val rig = Rig()
        rig.owner.retainForReconnect(rig.acquire())
        val second = rig.acquire()
        rig.owner.retainForReconnect(second)
        rig.expiries[0]()
        assertEquals(0, rig.physical[0].closes)
        rig.expiries[1]()
        assertEquals(1, rig.physical[0].closes)
        rig.acquire().close()
        assertEquals(2, rig.acquisitions)
    }

    @Test
    fun expiredDeadlineIsEnforcedEvenIfTimerHasNotRun() {
        val rig = Rig()
        rig.owner.retainForReconnect(rig.acquire())
        rig.now = TimeUnit.SECONDS.toNanos(31)
        rig.acquire()
        assertEquals(listOf("acquire", "close", "acquire"), rig.events)
        assertEquals(0, rig.physical[0].validations)
    }

    @Test
    fun requestChangeClosesOldNetworkBeforeAcquiringNewOne() {
        val rig = Rig()
        rig.owner.retainForReconnect(rig.acquire())
        rig.acquire(rig.request.copy(band = HeadUnitWifiBand.GHZ_5))
        assertEquals(listOf("acquire", "close", "acquire"), rig.events)
    }

    @Test
    fun invalidGroupClosesBeforeFreshAcquisition() {
        val rig = Rig()
        rig.owner.retainForReconnect(rig.acquire())
        rig.physical[0].valid = false
        rig.acquire()
        assertEquals(listOf("acquire", "validate", "close", "acquire"), rig.events)
    }

    @Test
    fun closeWithoutExplicitRetentionIsImmediateAndDoesNotScheduleExpiry() {
        val rig = Rig()
        val lease = rig.acquire()
        lease.close()
        assertFalse(rig.owner.retainForReconnect(lease))
        assertEquals(1, rig.physical[0].closes)
        assertTrue(rig.expiries.isEmpty())
    }

    @Test
    fun localOnlyHotspotIsRetainedForReconnectAndReused() {
        val rig = Rig(HeadUnitNetworkBackend.LOCAL_ONLY_HOTSPOT)
        val first = rig.acquire()
        assertTrue(rig.owner.retainForReconnect(first))
        val second = rig.acquire()
        assertSame(first.endpoint, second.endpoint)
        assertEquals(1, rig.acquisitions)
        assertEquals(listOf("acquire", "validate"), rig.events)
        first.close()
        assertEquals(0, rig.physical[0].closes)
        rig.expiries[0]()
        assertEquals(0, rig.physical[0].closes)
        second.close()
        assertEquals(1, rig.physical[0].closes)
    }

    @Test
    fun displayChangeRevalidatesAndReusesEachWirelessBackend() {
        for (backend in HeadUnitNetworkBackend.entries) {
            val rig = Rig(backend)
            val before = rig.acquire()
            assertTrue(rig.owner.retainForDisplayChange(before))
            val after = rig.acquire()
            assertSame(before.endpoint, after.endpoint)
            assertEquals(listOf("acquire", "validate"), rig.events)
            before.close()
            after.close()
            assertEquals(1, rig.physical.single().closes)
        }
    }

    @Test
    fun activeBorrowRejectsSecondBorrowAndProtocolRelease() {
        val rig = Rig()
        val lease = rig.acquire()
        assertThrows(IllegalStateException::class.java) { rig.acquire() }
        assertThrows(IllegalStateException::class.java) { rig.owner.releaseRetained() }
        lease.close()
        rig.owner.releaseRetained()
    }

    @Test(timeout = 3_000)
    fun competingProtocolWaitsForPhysicalReleaseAndCannotRaceNextAcquire() {
        val rig = Rig()
        rig.owner.retainForReconnect(rig.acquire())
        val entered = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val finished = CountDownLatch(1)
        rig.physical[0].onClose = {
            entered.countDown()
            proceed.await()
        }
        val release = Thread {
            rig.owner.releaseRetained()
            finished.countDown()
        }
        release.start()
        try {
            assertTrue(entered.await(1, TimeUnit.SECONDS))
            assertFalse(finished.await(50, TimeUnit.MILLISECONDS))
            proceed.countDown()
            assertTrue(finished.await(1, TimeUnit.SECONDS))
            rig.acquire()
            assertEquals(listOf("acquire", "close", "acquire"), rig.events)
        } finally {
            proceed.countDown()
            release.join()
        }
    }

    @Test
    fun failedIdleReleasePreventsAnotherNetworkAcquisition() {
        val rig = Rig()
        rig.owner.retainForReconnect(rig.acquire())
        rig.physical[0].outcome = HeadUnitNetworkRestoreOutcome(
            failures = listOf(HeadUnitNetworkRestoreFailure(
                HeadUnitNetworkResource.NETWORK_BACKEND, "remove failed",
            )),
        )
        rig.expiries[0]()
        val failure = assertThrows(HeadUnitNetworkException::class.java) { rig.acquire() }
        assertEquals(HeadUnitNetworkFailureReason.RELEASE_FAILED, failure.reason)
        assertTrue(failure.message.orEmpty().contains("remove failed"))
        assertEquals(failure, assertThrows(HeadUnitNetworkException::class.java) { rig.owner.releaseRetained() })
        assertEquals(1, rig.acquisitions)
    }

    private class Rig(
        val backend: HeadUnitNetworkBackend = HeadUnitNetworkBackend.WIFI_DIRECT,
    ) {
        val events = mutableListOf<String>()
        val expiries = mutableListOf<() -> Unit>()
        val physical = mutableListOf<Physical>()
        var now = 0L
        var acquisitions = 0
        val request = HeadUnitNetworkRequest(HeadUnitNetworkMode.WIFI_DIRECT)
        val owner = RetainedHeadUnitNetworkOwner(
            adapter = object : HeadUnitNetworkAdapter {
                override val label = "test"
                override fun readiness(mode: HeadUnitNetworkMode) = HeadUnitNetworkReadiness.READY
                override fun acquire(
                    request: HeadUnitNetworkRequest,
                    deadline: HeadUnitNetworkDeadline,
                ): HeadUnitNetworkLease {
                    acquisitions++
                    events += "acquire"
                    return Physical(events, backend).also { physical += it }
                }
            },
            retentionMillis = 30_000,
            nowNanos = { now },
            scheduleExpiry = { delay, task ->
                assertEquals(30_000L, delay)
                expiries += task
            },
        )

        fun acquire(request: HeadUnitNetworkRequest = this.request) =
            owner.acquire(request, HeadUnitNetworkDeadline.afterMillis(5_000))
    }

    private class Physical(
        private val events: MutableList<String>,
        backend: HeadUnitNetworkBackend,
    ) : HeadUnitNetworkLease {
        var closes = 0
        var validations = 0
        var valid = true
        var onClose: () -> Unit = {}
        var outcome = HeadUnitNetworkRestoreOutcome()
        override val endpoint = HeadUnitNetworkEndpoint(
            HeadUnitWifiCredentials("test", "password", HeadUnitWifiSecurity.WPA2),
            0, null, null, null, null, "auto", backend,
        )
        override fun isValidForReuse(deadline: HeadUnitNetworkDeadline): Boolean {
            validations++
            events += "validate"
            return valid
        }
        override fun close(): HeadUnitNetworkRestoreOutcome {
            onClose()
            closes++
            events += "close"
            return outcome
        }
    }
}
