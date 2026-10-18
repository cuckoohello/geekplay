package com.geekplay.protocol.carlife

import com.geekplay.vehicle.navigation.NavigationGuidance
import com.geekplay.vehicle.navigation.NavigationGuidanceSink
import com.geekplay.vehicle.navigation.NavigationManeuver
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class CarLifeNavigationGuidanceControllerTest {
    @Test
    fun negotiatesSubscriptionAndPublishesNormalizedGuidance() {
        val sent = mutableListOf<CarLifeFrame>()
        val sink = RecordingSink()
        val controller = CarLifeNavigationGuidanceController(
            sender = CarLifeFrameSender { sent += it; true },
            sink = sink,
        )

        controller.onEstablished()
        assertEquals(CarLifeService.CARLIFE_DATA_SUBSCRIBE, sent.single().serviceType)
        controller.accept(
            command(
                CarLifeService.CARLIFE_DATA_SUBSCRIBE_DONE,
                moduleList(moduleId = 0, value = 1),
            ),
        )
        assertEquals(CarLifeService.CARLIFE_DATA_SUBSCRIBE_START, sent.last().serviceType)

        controller.accept(
            command(
                CarLifeService.NAVI_NEXT_TURN_INFO,
                navigation(
                    action = 1,
                    turn = 7,
                    road = "Left Road",
                    totalMeters = 4_500,
                    nextMeters = 80,
                    seconds = 570,
                ),
            ),
        )

        assertEquals(
            NavigationGuidance(
                maneuver = NavigationManeuver.TURN_LEFT,
                nextRoad = "Left Road",
                distanceToNextManeuverMeters = 80,
                remainingDistanceMeters = 4_500,
                remainingTimeSeconds = 570,
            ),
            sink.guidance.single(),
        )
        controller.close()
        assertEquals(CarLifeService.CARLIFE_DATA_SUBSCRIBE_STOP, sent.last().serviceType)
        assertEquals(1, sink.clearCount)
    }

    @Test
    fun unsupportedModuleNeverPublishesGuidance() {
        val sink = RecordingSink()
        val controller = CarLifeNavigationGuidanceController(
            sender = CarLifeFrameSender { true },
            sink = sink,
        )
        controller.onEstablished()
        controller.accept(
            command(
                CarLifeService.CARLIFE_DATA_SUBSCRIBE_DONE,
                moduleList(moduleId = 0, value = 0),
            ),
        )
        controller.accept(
            command(
                CarLifeService.NAVI_NEXT_TURN_INFO,
                navigation(1, 1, "Road", 100, 10, 20),
            ),
        )

        assertEquals(emptyList<NavigationGuidance>(), sink.guidance)
        controller.close()
    }

    private fun command(service: Int, payload: ByteArray) =
        CarLifeFrame(CarLifeChannel.COMMAND, service, payload)

    private fun moduleList(moduleId: Int, value: Int): ByteArray =
        ByteArrayOutputStream().apply {
            int32(1, 1)
            bytes(
                2,
                ByteArrayOutputStream().apply {
                    int32(1, moduleId)
                    int32(2, value)
                }.toByteArray(),
            )
        }.toByteArray()

    private fun navigation(
        action: Int,
        turn: Int,
        road: String,
        totalMeters: Int,
        nextMeters: Int,
        seconds: Int,
    ): ByteArray = ByteArrayOutputStream().apply {
        int32(1, action)
        int32(2, turn)
        bytes(3, road.toByteArray())
        int32(4, totalMeters)
        int32(5, nextMeters)
        int32(6, seconds)
    }.toByteArray()

    private fun ByteArrayOutputStream.int32(field: Int, value: Int) {
        varint((field shl 3).toLong())
        varint(value.toLong())
    }

    private fun ByteArrayOutputStream.bytes(field: Int, value: ByteArray) {
        varint(((field shl 3) or 2).toLong())
        varint(value.size.toLong())
        write(value)
    }

    private fun ByteArrayOutputStream.varint(value: Long) {
        var remaining = value
        while (remaining and -0x80L != 0L) {
            write(((remaining and 0x7f) or 0x80).toInt())
            remaining = remaining ushr 7
        }
        write(remaining.toInt())
    }

    private class RecordingSink : NavigationGuidanceSink {
        val guidance = mutableListOf<NavigationGuidance>()
        var clearCount = 0
        override fun showGuidance(guidance: NavigationGuidance) {
            this.guidance += guidance
        }
        override fun showArrival() = Unit
        override fun clear() {
            clearCount++
        }
    }
}
