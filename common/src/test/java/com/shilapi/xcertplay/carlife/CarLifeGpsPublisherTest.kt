package com.shilapi.xcertplay.carlife

import com.shilapi.xcertplay.location.GpsLocationFix
import com.shilapi.xcertplay.location.GpsStatusSnapshot
import com.shilapi.xcertplay.location.GpsStatusState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeGpsPublisherTest {
    @Test
    fun publishesFreshGpsFixAsCarLifeCommandAtMostOncePerSecond() {
        val source = RecordingSource()
        val sent = mutableListOf<CarLifeFrame>()
        var now = 50_000L
        val publisher = DefaultCarLifeGpsPublisher(
            source = source,
            sender = CarLifeFrameSender { frame -> sent += frame; true },
            elapsedRealtimeMillis = { now },
        )
        val snapshot = snapshot(
            latitude = -12.345678,
            longitude = 120.155070,
            receivedElapsedRealtimeMillis = 49_500L,
        )

        publisher.start()
        publisher.setReportingEnabled(true)
        source.emit(snapshot)
        now += 999L
        source.emit(snapshot)
        now += 1L
        source.emit(snapshot)

        assertEquals(2, sent.size)
        assertTrue(sent.all { it.channel == CarLifeChannel.COMMAND })
        assertTrue(sent.all { it.serviceType == CarLifeService.CAR_GPS })
        val expected = CarLifeCarGps(
            antennaState = 0,
            signalQuality = 0,
            latitude = -12_345_678,
            longitude = 120_155_070,
            height = -12,
            speed = 450,
            heading = 2_700,
            year = 2026,
            month = 10,
            day = 8,
            hours = 7,
            minutes = 7,
            seconds = 8,
            fix = 0,
            hdop = 0,
            pdop = 85,
            vdop = 0,
            satellitesUsed = 8,
            satellitesVisible = 12,
            horizontalPositionError = 0,
            verticalPositionError = 0,
            northSpeed = 0,
            eastSpeed = -450,
            verticalSpeed = 0,
            timestampMillis = 1_791_443_228_000L,
        )
        assertTrue(sent.all { it.payload.contentEquals(CarLifeProtoCodec.encode(expected)) })
    }

    @Test
    fun rejectsMissingZeroOrStaleFixesAndUnsubscribesOnClose() {
        val source = RecordingSource()
        var now = 100_000L
        var sendCount = 0
        val publisher = DefaultCarLifeGpsPublisher(
            source = source,
            sender = CarLifeFrameSender { sendCount++; true },
            elapsedRealtimeMillis = { now },
        )
        publisher.start()
        publisher.setReportingEnabled(true)

        source.emit(GpsStatusSnapshot(GpsStatusState.SEARCHING))
        source.emit(snapshot(0.0, 0.0, now))
        source.emit(snapshot(30.0, 120.0, now - 30_001L))
        source.emit(snapshot(30.0, 120.0, now + 1L))
        publisher.close()
        now += 1_000L
        source.emit(snapshot(30.0, 120.0, now))

        assertEquals(0, sendCount)
        assertTrue(source.closed)
    }

    @Test
    fun failedSendDoesNotConsumeRateLimitWindow() {
        val source = RecordingSource()
        var attempts = 0
        val publisher = DefaultCarLifeGpsPublisher(
            source = source,
            sender = CarLifeFrameSender { ++attempts > 1 },
            elapsedRealtimeMillis = { 10_000L },
        )
        val snapshot = snapshot(30.0, 120.0, 10_000L)
        publisher.start()
        publisher.setReportingEnabled(true)

        source.emit(snapshot)
        source.emit(snapshot)

        assertEquals(2, attempts)
    }

    @Test
    fun subscribesOnlyWhilePhoneRequestsGps() {
        val source = RecordingSource()
        val sent = mutableListOf<CarLifeFrame>()
        var now = 10_000L
        val publisher = DefaultCarLifeGpsPublisher(
            source = source,
            sender = CarLifeFrameSender { frame -> sent += frame; true },
            elapsedRealtimeMillis = { now },
        )
        val snapshot = snapshot(30.0, 120.0, now)

        publisher.start()
        source.emit(snapshot)
        assertTrue(sent.isEmpty())
        assertEquals(0, source.observeCount)

        publisher.setReportingEnabled(true)
        assertEquals(1, source.observeCount)
        source.emit(snapshot)
        assertEquals(1, sent.size)

        publisher.setReportingEnabled(false)
        assertEquals(1, source.closeCount)
        now += 1_000L
        source.emit(snapshot)
        assertEquals(1, sent.size)

        publisher.setReportingEnabled(true)
        assertEquals(2, source.observeCount)
        source.emit(snapshot)
        assertEquals(2, sent.size)

        publisher.close()
        assertEquals(2, source.closeCount)
    }

    @Test
    fun requestBeforeEstablishedWaitsUntilSessionStarts() {
        val source = RecordingSource()
        val publisher = DefaultCarLifeGpsPublisher(
            source = source,
            sender = CarLifeFrameSender { true },
        )

        publisher.setReportingEnabled(true)
        assertEquals(0, source.observeCount)

        publisher.start()
        assertEquals(1, source.observeCount)
        publisher.start()
        publisher.setReportingEnabled(true)
        assertEquals(1, source.observeCount)

        publisher.close()
        assertEquals(1, source.closeCount)
    }

    private fun snapshot(
        latitude: Double,
        longitude: Double,
        receivedElapsedRealtimeMillis: Long,
    ) = GpsStatusSnapshot(
        state = GpsStatusState.FIXED,
        visibleSatelliteCount = 12,
        satellitesUsedInFix = 8,
        fix = GpsLocationFix(
            latitudeDegrees = latitude,
            longitudeDegrees = longitude,
            altitudeMeters = -1.2,
            bearingDegrees = 270.0,
            speedMetersPerSecond = 4.5,
            accuracyMeters = 8.5,
            timestampMillis = 1_791_443_228_000L,
            receivedElapsedRealtimeMillis = receivedElapsedRealtimeMillis,
        ),
    )

    private class RecordingSource : CarLifeGpsSource {
        private var observer: ((GpsStatusSnapshot) -> Unit)? = null
        var closed = false
        var observeCount = 0
        var closeCount = 0

        override fun observe(observer: (GpsStatusSnapshot) -> Unit): AutoCloseable {
            observeCount++
            closed = false
            this.observer = observer
            return AutoCloseable {
                closed = true
                closeCount++
                this.observer = null
            }
        }

        fun emit(snapshot: GpsStatusSnapshot) {
            observer?.invoke(snapshot)
        }
    }
}
