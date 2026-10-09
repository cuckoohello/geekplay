package com.shilapi.xcertplay.carlife

import com.shilapi.xcertplay.hud.AmapHudOutput
import com.shilapi.xcertplay.hud.AmapNavigationInfo
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeHudControllerTest {
    @Test
    fun subscribesModuleZeroOnlyAfterHandshakeAndStopsOnClose() {
        val sent = mutableListOf<CarLifeFrame>()
        val controller = controller(sent = sent)

        assertTrue(sent.isEmpty())
        controller.accept(command(CarLifeService.NAVI_NEXT_TURN_INFO, navigationPayload()))
        assertTrue(sent.isEmpty())

        controller.onEstablished()
        assertEquals(CarLifeService.CARLIFE_DATA_SUBSCRIBE, sent.single().serviceType)
        assertArrayEquals(hex("080112020800"), sent.single().payload)

        controller.accept(
            command(
                CarLifeService.CARLIFE_DATA_SUBSCRIBE_DONE,
                hex("0801120408001001"),
            ),
        )
        assertEquals(
            listOf(
                CarLifeService.CARLIFE_DATA_SUBSCRIBE,
                CarLifeService.CARLIFE_DATA_SUBSCRIBE_START,
            ),
            sent.map(CarLifeFrame::serviceType),
        )
        assertArrayEquals(hex("080112020800"), sent.last().payload)

        controller.close()
        assertEquals(CarLifeService.CARLIFE_DATA_SUBSCRIBE_STOP, sent.last().serviceType)
        assertArrayEquals(hex("080112020800"), sent.last().payload)
    }

    @Test
    fun unsupportedModuleDoesNotStartOrPublishGuidance() {
        val sent = mutableListOf<CarLifeFrame>()
        val output = RecordingHudOutput()
        val controller = controller(sent = sent, output = output)

        controller.onEstablished()
        controller.accept(
            command(
                CarLifeService.CARLIFE_DATA_SUBSCRIBE_DONE,
                hex("0801120408001000"),
            ),
        )
        controller.accept(command(CarLifeService.NAVI_NEXT_TURN_INFO, navigationPayload()))

        assertEquals(
            listOf(CarLifeService.CARLIFE_DATA_SUBSCRIBE),
            sent.map(CarLifeFrame::serviceType),
        )
        assertTrue(output.guidance.isEmpty())
        controller.close()
    }

    @Test
    fun showUpdateAndHidePublishStandardNavigationFields() {
        val output = RecordingHudOutput()
        val logs = mutableListOf<String>()
        val controller = controller(output = output, logs = logs)
        activate(controller)

        controller.accept(
            command(
                CarLifeService.NAVI_NEXT_TURN_INFO,
                navigationPayload(
                    action = 1,
                    nextTurn = 3,
                    roadName = "Secret Road",
                    totalDistance = 4_500,
                    remainDistance = 120,
                    remainingTime = 600,
                ),
            ),
        )
        controller.accept(
            command(
                CarLifeService.NAVI_NEXT_TURN_INFO,
                navigationPayload(
                    action = 2,
                    nextTurn = 11,
                    roadName = "Secret Road",
                    totalDistance = 4_500,
                    remainDistance = 80,
                    remainingTime = 570,
                ),
            ),
        )

        assertEquals(2, output.guidance.size)
        assertEquals(
            AmapNavigationInfo(
                icon = 3,
                roundaboutExit = 0,
                nextRoad = "Secret Road",
                nextDistanceMeters = 120,
                destinationDistanceMeters = 4_500,
                etaSeconds = 600,
            ),
            output.guidance.first(),
        )
        assertEquals(20, output.guidance.last().icon)
        assertEquals(80, output.guidance.last().nextDistanceMeters)
        assertEquals(4_500, output.guidance.last().destinationDistanceMeters)
        assertEquals(570, output.guidance.last().etaSeconds)
        assertFalse(logs.any { it.contains("Secret Road") })

        controller.accept(
            command(
                CarLifeService.NAVI_NEXT_TURN_INFO,
                navigationPayload(action = 3),
            ),
        )
        assertEquals(1, output.clearCount)
        controller.close()
    }

    @Test
    fun navigationModuleIdleAndStopClearGuidance() {
        val output = RecordingHudOutput()
        val controller = controller(output = output)
        activate(controller)
        controller.accept(command(CarLifeService.NAVI_NEXT_TURN_INFO, navigationPayload()))

        controller.accept(
            command(
                CarLifeService.MODULE_STATUS,
                moduleStatusPayload(2 to 1, 3 to 0),
            ),
        )
        assertEquals(0, output.clearCount)

        controller.accept(
            command(
                CarLifeService.MODULE_STATUS,
                moduleStatusPayload(2 to 2),
            ),
        )
        assertEquals(1, output.clearCount)

        controller.accept(command(CarLifeService.NAVI_NEXT_TURN_INFO, navigationPayload()))
        controller.accept(
            command(
                CarLifeService.MODULE_STATUS,
                moduleStatusPayload(2 to 0),
            ),
        )
        assertEquals(2, output.clearCount)
        controller.close()
    }

    @Test
    fun staleGuidanceClearsAtThirtySeconds() {
        var nowNs = 0L
        val output = RecordingHudOutput()
        val controller = controller(output = output, nanoTime = { nowNs })
        activate(controller)
        controller.accept(command(CarLifeService.NAVI_NEXT_TURN_INFO, navigationPayload()))

        nowNs = 29_999_999_999L
        controller.checkStale()
        assertEquals(0, output.clearCount)

        nowNs = 30_000_000_000L
        controller.checkStale()
        controller.checkStale()
        assertEquals(1, output.clearCount)
        controller.close()
    }

    @Test
    fun staleTaskExistsOnlyWhileGuidanceIsVisible() {
        val controller = controller()
        activate(controller)
        assertFalse(controller.hasScheduledStaleCheck())

        controller.accept(command(CarLifeService.NAVI_NEXT_TURN_INFO, navigationPayload()))
        assertTrue(controller.hasScheduledStaleCheck())

        controller.accept(
            command(
                CarLifeService.NAVI_NEXT_TURN_INFO,
                navigationPayload(action = 2, remainDistance = 80),
            ),
        )
        assertTrue(controller.hasScheduledStaleCheck())

        controller.accept(
            command(
                CarLifeService.NAVI_NEXT_TURN_INFO,
                navigationPayload(action = 3),
            ),
        )
        assertFalse(controller.hasScheduledStaleCheck())
        controller.close()
    }

    @Test
    fun malformedNavigationIsIgnoredWithoutBreakingSubscription() {
        val output = RecordingHudOutput()
        val logs = mutableListOf<String>()
        val controller = controller(output = output, logs = logs)
        activate(controller)

        controller.accept(
            command(
                CarLifeService.NAVI_NEXT_TURN_INFO,
                byteArrayOf(0x08),
            ),
        )
        controller.accept(command(CarLifeService.NAVI_NEXT_TURN_INFO, navigationPayload()))

        assertEquals(1, output.guidance.size)
        assertTrue(logs.any { it.contains("ignored=CarLifeProtocolException") })
        controller.close()
    }

    @Test
    fun mapsDocumentedCarLifeTurnsAndDegradesComplexTurns() {
        val directMappings = mapOf(
            1 to 9,
            2 to 5,
            3 to 3,
            4 to 7,
            5 to 8,
            6 to 6,
            7 to 2,
            8 to 4,
            9 to 11,
            10 to 12,
            23 to 1,
            24 to 15,
        )
        directMappings.forEach { (nextTurn, icon) ->
            assertEquals("nextTurn=$nextTurn", icon, CarLifeAmapManeuverIcons.icon(nextTurn))
        }
        ((11..22) + (25..76)).forEach { nextTurn ->
            assertEquals("nextTurn=$nextTurn", 20, CarLifeAmapManeuverIcons.icon(nextTurn))
        }
        assertEquals(1, CarLifeAmapManeuverIcons.icon(0))
        assertEquals(1, CarLifeAmapManeuverIcons.icon(77))
    }

    private fun controller(
        sent: MutableList<CarLifeFrame> = mutableListOf(),
        output: RecordingHudOutput = RecordingHudOutput(),
        logs: MutableList<String> = mutableListOf(),
        nanoTime: () -> Long = System::nanoTime,
    ): CarLifeHudController =
        CarLifeHudController(
            sender = CarLifeFrameSender { frame ->
                sent += frame
                true
            },
            output = output,
            log = logs::add,
            nanoTime = nanoTime,
        )

    private fun activate(controller: CarLifeHudController) {
        controller.onEstablished()
        controller.accept(
            command(
                CarLifeService.CARLIFE_DATA_SUBSCRIBE_DONE,
                hex("0801120408001001"),
            ),
        )
    }

    private fun command(serviceType: Int, payload: ByteArray): CarLifeFrame =
        CarLifeFrame(
            channel = CarLifeChannel.COMMAND,
            serviceType = serviceType,
            payload = payload,
        )

    private fun navigationPayload(
        action: Int = 1,
        nextTurn: Int = 1,
        roadName: String = "Road",
        totalDistance: Int = 1_000,
        remainDistance: Int = 100,
        remainingTime: Int = 300,
    ): ByteArray =
        ByteArrayOutputStream().apply {
            int32(1, action)
            int32(2, nextTurn)
            string(3, roadName)
            int32(4, totalDistance)
            int32(5, remainDistance)
            int32(6, remainingTime)
        }.toByteArray()

    private fun moduleStatusPayload(vararg statuses: Pair<Int, Int>): ByteArray =
        ByteArrayOutputStream().apply {
            int32(1, statuses.size)
            statuses.forEach { (moduleId, statusId) ->
                bytes(
                    2,
                    ByteArrayOutputStream().apply {
                        int32(1, moduleId)
                        int32(2, statusId)
                    }.toByteArray(),
                )
            }
        }.toByteArray()

    private fun ByteArrayOutputStream.int32(fieldNumber: Int, value: Int) {
        varint((fieldNumber shl 3).toLong())
        varint(value.toLong())
    }

    private fun ByteArrayOutputStream.string(fieldNumber: Int, value: String) {
        bytes(fieldNumber, value.toByteArray(Charsets.UTF_8))
    }

    private fun ByteArrayOutputStream.bytes(fieldNumber: Int, value: ByteArray) {
        varint(((fieldNumber shl 3) or 2).toLong())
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

    private class RecordingHudOutput : AmapHudOutput {
        val guidance = mutableListOf<AmapNavigationInfo>()
        var arrivalCount = 0
        var clearCount = 0

        override fun showGuidance(info: AmapNavigationInfo) {
            guidance += info
        }

        override fun showArrival() {
            arrivalCount++
        }

        override fun clear() {
            clearCount++
        }
    }

    private companion object {
        fun hex(value: String): ByteArray =
            value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
