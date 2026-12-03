package com.geekplay.protocol.carlife

import com.geekplay.vehicle.location.VehicleLocationFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeGpsPublisherTest {
    @Test
    fun sharedStatusReportsRequestsAndOnlySuccessfulGpsWrites() {
        val source = RecordingSource()
        val events = mutableListOf<String>()
        var accept = false
        val publisher = DefaultCarLifeGpsPublisher(source, CarLifeFrameSender { accept },
            reportingObserver = object : com.geekplay.vehicle.location.LocationReportingObserver {
                override fun onReportingRequested(requested: Boolean) { events += "requested=$requested" }
                override fun onLocationSent() { events += "sent" }
            }, elapsedRealtimeMillis = { 100_000L })
        publisher.start()
        publisher.setReportingEnabled(true)
        source.emit(snapshot(30.0, 120.0, 100_000))
        assertEquals(listOf("requested=true"), events)
        accept = true
        source.emit(snapshot(30.0, 120.0, 100_000))
        assertEquals(listOf("requested=true", "sent"), events)
        publisher.close()
        assertEquals(listOf("requested=true", "sent", "requested=false"), events)
        assertTrue(source.closed)
    }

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
    ) = VehicleLocationFix(
        latitudeDegrees = latitude,
        longitudeDegrees = longitude,
        altitudeMeters = -1.2,
        bearingDegrees = 270.0,
        speedMetersPerSecond = 4.5,
        accuracyMeters = 8.5,
        timestampMillis = 1_791_443_228_000L,
        receivedElapsedRealtimeMillis = receivedElapsedRealtimeMillis,
        satellitesUsed = 8,
        satellitesVisible = 12,
    )

    private class RecordingSource : com.geekplay.vehicle.location.VehicleLocationSource {
        private var observer: ((VehicleLocationFix) -> Unit)? = null
        var closed = false
        var observeCount = 0
        var closeCount = 0

        override fun observe(observer: (VehicleLocationFix) -> Unit): java.io.Closeable {
            observeCount++
            closed = false
            this.observer = observer
            return java.io.Closeable {
                closed = true
                closeCount++
                this.observer = null
            }
        }

        fun emit(snapshot: VehicleLocationFix) {
            observer?.invoke(snapshot)
        }
    }
}
