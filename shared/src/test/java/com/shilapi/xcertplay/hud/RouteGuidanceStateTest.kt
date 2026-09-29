package com.shilapi.xcertplay.hud

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteGuidanceStateTest {
    @Test
    fun combinesManeuverAndRouteUpdates() {
        val state = RouteGuidanceState()
        state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_MANEUVER_UPDATE,
            tlvs(
                tlv(0x01, 0, 7),
                tlv(0x03, 1),
                tlv(0x04, *utf8z("Second Street")),
                tlv(0x08, 0),
            ),
        )

        val change = state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
            tlvs(
                tlv(0x01, 1),
                tlv(0x05, 0, 0, 0, 0, 0x68, 0xd5, 0x2a, 0x40),
                tlv(0x06, 0, 0, 0, 0, 0, 0, 1, 0xca),
                tlv(0x07, 0, 0, 7, 0xae),
                tlv(0x0a, 0, 0, 0, 150),
                tlv(0x0d, 0, 7),
            ),
        )

        assertEquals(RouteGuidanceChange.GUIDANCE, change)
        assertEquals(
            RouteGuidance(
                distanceToNextManeuverMeters = 150,
                maneuverType = 1,
                drivingSide = 0,
                road = "Second Street",
                remainingSeconds = 458,
                remainingMeters = 1_966,
                arrivalEpochSeconds = 0x68d52a40L,
            ),
            state.current(),
        )
    }

    @Test
    fun routeArrivalStartsBoundedArrivalHold() {
        var now = 0L
        val state = populatedState { now }

        val change = state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
            tlvs(tlv(0x01, 2)),
        )

        assertEquals(RouteGuidanceChange.ARRIVED, change)
        assertNull(state.current())
        assertTrue(state.arrivalActive())

        now = 4_999_999_999L
        assertTrue(state.arrivalActive())
        now = 5_000_000_000L
        assertFalse(state.arrivalActive())
    }

    @Test
    fun routeNotSetDoesNotClearAnActiveArrivalHold() {
        var now = 0L
        val state = populatedState { now }
        state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
            tlvs(tlv(0x01, 2)),
        )

        now = 4_000_000_000L
        assertEquals(
            RouteGuidanceChange.NONE,
            state.accept(
                RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
                tlvs(tlv(0x01, 0)),
            ),
        )
        assertTrue(state.arrivalActive())

        now = 5_000_000_000L
        assertEquals(
            RouteGuidanceChange.CLEAR,
            state.accept(
                RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
                tlvs(tlv(0x01, 0)),
            ),
        )
        assertFalse(state.arrivalActive())
    }

    @Test
    fun repeatedArrivalDoesNotExtendTheHold() {
        var now = 0L
        val state = populatedState { now }
        assertEquals(
            RouteGuidanceChange.ARRIVED,
            state.accept(
                RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
                tlvs(tlv(0x01, 2)),
            ),
        )

        now = 4_000_000_000L
        assertEquals(
            RouteGuidanceChange.NONE,
            state.accept(
                RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
                tlvs(tlv(0x01, 2)),
            ),
        )
        now = 5_000_000_000L
        assertFalse(state.arrivalActive())
    }

    @Test
    fun newRouteCancelsArrivalHold() {
        var now = 0L
        val state = populatedState { now }
        state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
            tlvs(tlv(0x01, 2)),
        )

        now = 1_000_000_000L
        state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_MANEUVER_UPDATE,
            tlvs(tlv(0x01, 0, 2), tlv(0x03, 3), tlv(0x08, 0)),
        )
        val change = state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
            tlvs(tlv(0x01, 1), tlv(0x0d, 0, 2)),
        )

        assertEquals(RouteGuidanceChange.GUIDANCE, change)
        assertFalse(state.arrivalActive())
        assertEquals(3, state.current()!!.maneuverType)
    }

    @Test
    fun explicitClearCancelsArrivalHold() {
        val state = populatedState()
        state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
            tlvs(tlv(0x01, 2)),
        )

        assertTrue(state.clear())
        assertFalse(state.arrivalActive())
    }

    @Test
    fun routeNotSetClearsActiveGuidance() {
        val state = populatedState()

        val change = state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
            tlvs(tlv(0x01, 0)),
        )

        assertEquals(RouteGuidanceChange.CLEAR, change)
        assertNull(state.current())
    }

    @Test
    fun malformedFrameDoesNotAlterGuidance() {
        val state = populatedState()
        val before = state.current()

        val change = state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
            byteArrayOf(0, 8, 0, 1, 1),
        )

        assertEquals(RouteGuidanceChange.NONE, change)
        assertEquals(before, state.current())
    }

    @Test
    fun currentRoadIsUsedWhenManeuverRoadIsEmpty() {
        val state = RouteGuidanceState()
        state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_MANEUVER_UPDATE,
            tlvs(tlv(0x01, 0, 1), tlv(0x03, 2)),
        )
        state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
            tlvs(
                tlv(0x01, 1),
                tlv(0x03, *utf8z("Main Street")),
                tlv(0x0d, 0, 1),
            ),
        )

        assertEquals("Main Street", state.current()!!.road)
    }

    @Test
    fun briefEmptyManeuverListDoesNotDiscardCachedManeuver() {
        var now = 0L
        val state = populatedState { now }

        state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
            tlvs(tlv(0x01, 5), tlv(0x0d)),
        )
        now = 2_000_000_000L
        assertEquals(2, state.current()!!.maneuverType)
        now = 3_100_000_000L
        assertNull(state.current())

        val resumed = state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
            tlvs(tlv(0x01, 1), tlv(0x0a, 0, 0, 0, 20), tlv(0x0d, 0, 1)),
        )
        assertEquals(RouteGuidanceChange.GUIDANCE, resumed)
        assertEquals(2, state.current()!!.maneuverType)
    }

    @Test
    fun staleRouteIsHiddenUntilFreshUpdate() {
        var now = 0L
        val state = populatedState { now }

        now = 30_000_000_000L
        assertNull(state.current())
        state.accept(
            RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
            tlvs(tlv(0x0a, 0, 0, 0, 20)),
        )

        assertEquals(20, state.current()!!.distanceToNextManeuverMeters)
    }

    private fun populatedState(nanoTime: () -> Long = System::nanoTime): RouteGuidanceState =
        RouteGuidanceState(nanoTime).also { state ->
            state.accept(
                RouteGuidanceState.ROUTE_GUIDANCE_MANEUVER_UPDATE,
                tlvs(tlv(0x01, 0, 1), tlv(0x03, 2), tlv(0x08, 0)),
            )
            state.accept(
                RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
                tlvs(tlv(0x01, 1), tlv(0x0a, 0, 0, 0, 25), tlv(0x0d, 0, 1)),
            )
        }

    private fun utf8z(value: String): IntArray =
        (value.toByteArray(Charsets.UTF_8).map { it.toInt() and 0xff } + 0).toIntArray()

    private fun tlv(type: Int, vararg value: Int): ByteArray = ByteArrayOutputStream().apply {
        val length = value.size + 4
        write(length ushr 8)
        write(length)
        write(type ushr 8)
        write(type)
        value.forEach(::write)
    }.toByteArray()

    private fun tlvs(vararg values: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        values.forEach(::write)
    }.toByteArray()
}
