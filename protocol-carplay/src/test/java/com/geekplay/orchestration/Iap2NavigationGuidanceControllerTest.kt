package com.geekplay.orchestration

import com.geekplay.iap2.wire.Iap2Frame
import com.geekplay.vehicle.navigation.NavigationGuidance
import com.geekplay.vehicle.navigation.NavigationGuidanceSink
import com.geekplay.vehicle.navigation.NavigationManeuver
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2NavigationGuidanceControllerTest {
    @Test
    fun mergesManeuverAndRouteUpdatesIntoVehicleGuidance() {
        val sink = RecordingSink()
        val controller = Iap2NavigationGuidanceController(sink)

        controller.accept(
            Iap2Frame(
                Iap2NavigationGuidanceController.ROUTE_GUIDANCE_MANEUVER_UPDATE,
                tlvs(
                    0x01 to u16(7),
                    0x03 to byteArrayOf(28),
                    0x04 to "Roundabout Road".toByteArray(),
                    0x08 to byteArrayOf(1),
                ),
            ),
        )
        controller.accept(
            Iap2Frame(
                Iap2NavigationGuidanceController.ROUTE_GUIDANCE_UPDATE,
                tlvs(
                    0x01 to byteArrayOf(1),
                    0x06 to u64(600),
                    0x07 to u32(4_500),
                    0x0a to u32(120),
                    0x0d to u16(7),
                ),
            ),
        )

        assertTrue(sink.guidancePublished.await(2, TimeUnit.SECONDS))
        assertEquals(
            NavigationGuidance(
                maneuver = NavigationManeuver.ENTER_LEFT_ROUNDABOUT,
                roundaboutExit = 1,
                nextRoad = "Roundabout Road",
                distanceToNextManeuverMeters = 120,
                remainingDistanceMeters = 4_500,
                remainingTimeSeconds = 600,
            ),
            sink.lastGuidance,
        )
        controller.close()
        assertEquals(1, sink.clearCount)
    }

    @Test
    fun malformedRouteMessageIsIgnored() {
        val sink = RecordingSink()
        val controller = Iap2NavigationGuidanceController(sink)

        controller.accept(
            Iap2Frame(
                Iap2NavigationGuidanceController.ROUTE_GUIDANCE_UPDATE,
                byteArrayOf(0, 10, 0, 1, 1),
            ),
        )
        Thread.sleep(50)

        assertEquals(null, sink.lastGuidance)
        controller.close()
    }

    private fun tlvs(vararg values: Pair<Int, ByteArray>): ByteArray =
        ByteArrayOutputStream().apply {
            values.forEach { (type, value) ->
                write(u16(value.size + 4))
                write(u16(type))
                write(value)
            }
        }.toByteArray()

    private fun u16(value: Int) =
        byteArrayOf((value ushr 8).toByte(), value.toByte())

    private fun u32(value: Long) =
        byteArrayOf(
            (value ushr 24).toByte(),
            (value ushr 16).toByte(),
            (value ushr 8).toByte(),
            value.toByte(),
        )

    private fun u64(value: Long) = u32(value ushr 32) + u32(value)

    private class RecordingSink : NavigationGuidanceSink {
        val guidancePublished = CountDownLatch(1)
        @Volatile var lastGuidance: NavigationGuidance? = null
        @Volatile var clearCount = 0

        override fun showGuidance(guidance: NavigationGuidance) {
            lastGuidance = guidance
            guidancePublished.countDown()
        }

        override fun showArrival() = Unit

        override fun clear() {
            clearCount++
        }
    }
}
