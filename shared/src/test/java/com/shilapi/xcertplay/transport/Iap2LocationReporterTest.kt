package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.iap2.message.Iap2Messages
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import org.junit.Assert.*
import org.junit.Test

class Iap2LocationReporterTest {
    private val provider = FakeProvider()
    private val request = Iap2LocationRequest()
    private val sent = mutableListOf<Iap2Frame>()
    private val progress = mutableListOf<String>()
    private var nowMillis = 0L
    private val start = Iap2Messages.buildRaw(Iap2LocationMessages.START_LOCATION_INFORMATION) {
        u16(0, 0)
        void(1)
        void(2)
        u32(0x8001, 1000)
    }
    private val stop = Iap2Messages.buildRaw(Iap2LocationMessages.STOP_LOCATION_INFORMATION) {}

    private fun link(wifi: Boolean = false, shared: Iap2LocationRequest? = request) =
        Iap2LocationReporter(provider, { progress += it }, shared, wifi) { nowMillis * 1_000_000 }

    @Test
    fun bluetoothRecordsTheRequestAndWifiContinuesWithoutAnotherStart() {
        val bluetooth = link()
        assertTrue(bluetooth.handle(start) { sent += it })
        assertEquals(setOf(0, 1, 2, 0x8001), request.components)
        assertTrue(provider.started)
        // Closing Bluetooth must not clear the subscription; the controller owns the provider.
        val wifi = link(wifi = true)
        wifi.tick { sent += it }
        assertEquals(2, sent.size)
        nowMillis = 1_000
        wifi.tick { sent += it }
        assertEquals(3, sent.size)
        assertTrue(sent.all { it.messageId == Iap2LocationMessages.LOCATION_INFORMATION })
        assertTrue(progress.any { it.contains("continues from the Bluetooth link") })
    }

    @Test
    fun wifiWaitsForALateRequestAndDoesNotInheritAnotherSessionsSubscription() {
        val wifi = link(wifi = true)
        wifi.tick { sent += it }
        assertTrue(sent.isEmpty())
        assertEquals(1_000L, wifi.pollTimeout(60_000))
        assertEquals(200L, wifi.pollTimeout(200))
        link().handle(start) {}
        wifi.tick { sent += it }
        assertEquals(1, sent.size)
        link(wifi = true, shared = Iap2LocationRequest()).tick { sent += it }
        assertEquals(1, sent.size)
    }

    @Test
    fun stopOnEitherLinkStopsBothEvenWhenProviderStillHasACachedFix() {
        for (stopOnWifi in listOf(false, true)) {
            sent.clear()
            val bluetooth = link()
            val wifi = link(wifi = true)
            bluetooth.handle(start) { sent += it }
            wifi.tick { sent += it }
            assertEquals(2, sent.size)
            val stopper = if (stopOnWifi) wifi else bluetooth
            stopper.handle(stop) { sent += it }
            assertNull(request.components)
            assertFalse(provider.started)
            nowMillis += 2_000
            bluetooth.tick { sent += it }
            wifi.tick { sent += it }
            assertEquals(2, sent.size)
            assertEquals(60_000L, wifi.pollTimeout(60_000))
            assertEquals(60_000L, bluetooth.pollTimeout(60_000))
        }
    }

    @Test
    fun wifiOwnStartDoesNotDefeatRemoteStopAndExplicitRestartStillWorks() {
        val bluetooth = link()
        val wifi = link(wifi = true)
        wifi.handle(start) { sent += it }
        bluetooth.handle(stop) { sent += it }
        nowMillis = 1_000
        wifi.tick { sent += it }
        assertEquals(1, sent.size)
        wifi.handle(start) { sent += it }
        assertTrue(provider.started)
        assertEquals(2, sent.size)
        wifi.handle(stop) { sent += it }
        wifi.tick { sent += it }
        assertEquals(2, sent.size)
    }

    @Test
    fun burstsAndRepeatedStartsRemainLimitedToOneAttemptPerSecondOnWiredAndWireless() {
        for (shared in listOf(null, request)) {
            sent.clear()
            val reporter = link(shared = shared)
            reporter.handle(start) { sent += it }
            repeat(20) {
                reporter.tick { sent += it }
                reporter.handle(start) { sent += it }
            }
            assertEquals(1, sent.size)
            nowMillis += 400
            assertEquals(600L, reporter.pollTimeout(60_000))
            assertEquals(200L, reporter.pollTimeout(200))
            nowMillis += 599
            reporter.tick { sent += it }
            assertEquals(1, sent.size)
            assertEquals(1L, reporter.pollTimeout(60_000))
            nowMillis += 1
            reporter.tick { sent += it }
            assertEquals(2, sent.size)
            assertEquals(1_000L, reporter.pollTimeout(60_000))
        }
    }

    @Test
    fun missingFixesArePacedAndTheNextAvailableFixIsSentAtTheNextTick() {
        provider.nmea = null
        val reporter = link()
        reporter.handle(start) { sent += it }
        repeat(20) { reporter.tick { sent += it } }
        assertEquals(1, provider.reads)
        assertTrue(sent.isEmpty())
        provider.nmea = ""
        nowMillis = 1_000
        reporter.tick { sent += it }
        assertEquals(2, provider.reads)
        assertTrue(sent.isEmpty())
        provider.nmea = "\$GPGGA,test"
        nowMillis = 2_000
        reporter.tick { sent += it }
        assertEquals(1, sent.size)
    }

    @Test
    fun absentOrFailingProvidersDoNotTerminateControlAndCanBeStartedAgain() {
        val absent = Iap2LocationReporter(null, {}, request, true)
        assertTrue(absent.handle(start) { fail("No provider") })
        absent.tick { fail("No provider") }
        assertEquals(60_000L, absent.pollTimeout(60_000))
        for (throws in listOf(false, true)) {
            provider.startResult = false
            provider.failStart = throws
            val reporter = link()
            reporter.handle(start) { sent += it }
            assertEquals(60_000L, reporter.pollTimeout(60_000))
            assertTrue(sent.isEmpty())
            provider.failStart = false
            provider.startResult = true
            reporter.handle(start) { sent += it }
            assertEquals(1, sent.size)
            sent.clear()
        }
        assertTrue(progress.any { it.contains("start failed") })
    }

    @Test
    fun unrelatedFramesAreNotConsumedAndMalformedSelectorsDoNotCrashControl() {
        val reporter = link()
        assertFalse(reporter.handle(Iap2Frame(0x1234, byteArrayOf())) { fail() })
        assertFalse(provider.started)
        val malformed = Iap2Frame(Iap2LocationMessages.START_LOCATION_INFORMATION, byteArrayOf(1))
        assertTrue(reporter.handle(malformed) { sent += it })
        assertEquals(emptySet<Int>(), request.components)
        assertEquals(1, sent.size)
    }

    private class FakeProvider : Iap2LocationProvider {
        var started = false
        var startResult = true
        var failStart = false
        var reads = 0
        var nmea: String? = "\$GPGGA,123519.00,4807.0380,N,01131.0000,E"
        override fun start(): Boolean {
            if (failStart) throw IllegalStateException("source unavailable")
            started = startResult
            return startResult
        }
        override fun stop() { started = false }
        override fun latestNmea(): String? {
            reads++
            return nmea
        }
    }
}
