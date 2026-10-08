package com.shilapi.xcertplay.hud

import android.content.Intent
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class AmapHudBroadcastBridgeTest {
    @Test
    fun normalizedOutputDoesNotInventUnknownRouteMetricsOrRepeatStart() {
        val context = RuntimeEnvironment.getApplication()
        val shadowContext = shadowOf(context)
        shadowContext.clearBroadcastIntents()
        val output = AmapHudBroadcastOutput(context) {}

        output.showGuidance(
            AmapNavigationInfo(
                icon = 3,
                roundaboutExit = 0,
                nextRoad = "First Street",
                nextDistanceMeters = 120,
                destinationDistanceMeters = -1,
                etaSeconds = -1,
            ),
        )
        output.showGuidance(
            AmapNavigationInfo(
                icon = 2,
                roundaboutExit = 0,
                nextRoad = "Second Street",
                nextDistanceMeters = 80,
                destinationDistanceMeters = -1,
                etaSeconds = -1,
            ),
        )
        output.clear()

        val broadcasts = shadowContext.broadcastIntents
        assertEquals(4, broadcasts.size)
        assertEquals(8, broadcasts[0].getIntExtra("EXTRA_STATE", -1))
        assertEquals(10001, broadcasts[1].getIntExtra("KEY_TYPE", -1))
        assertEquals(-1, broadcasts[1].getIntExtra("ROUTE_REMAIN_DIS", 0))
        assertEquals(-1, broadcasts[1].getIntExtra("ROUTE_REMAIN_TIME", 0))
        assertEquals(10001, broadcasts[2].getIntExtra("KEY_TYPE", -1))
        assertEquals(9, broadcasts[3].getIntExtra("EXTRA_STATE", -1))
    }

    @Test
    fun routeGuidanceUsesImplicitAmapBroadcasts() {
        val context = RuntimeEnvironment.getApplication()
        val shadowContext = shadowOf(context)
        shadowContext.clearBroadcastIntents()
        val bridge = AmapHudBroadcastBridge(context) {}

        bridge.onFrame(
            Iap2Frame(
                RouteGuidanceState.ROUTE_GUIDANCE_MANEUVER_UPDATE,
                tlvs(
                    tlv(0x01, 0, 1),
                    tlv(0x03, 1),
                    tlv(0x04, *utf8z("Second Street")),
                    tlv(0x08, 0),
                ),
            ),
        )
        bridge.onFrame(
            Iap2Frame(
                RouteGuidanceState.ROUTE_GUIDANCE_UPDATE,
                tlvs(
                    tlv(0x01, 1),
                    tlv(0x06, 0, 0, 0, 0, 0, 0, 1, 0xca),
                    tlv(0x07, 0, 0, 7, 0xae),
                    tlv(0x0a, 0, 0, 0, 150),
                    tlv(0x0d, 0, 1),
                ),
            ),
        )

        val broadcasts = awaitBroadcasts({ shadowContext.broadcastIntents }, 2)
        broadcasts.take(2).forEach { intent ->
            assertEquals(ACTION_AMAP_STANDARD_BROADCAST_SEND, intent.action)
            assertNull(intent.`package`)
            assertNull(intent.component)
        }
        assertEquals(10019, broadcasts[0].getIntExtra("KEY_TYPE", -1))
        assertEquals(8, broadcasts[0].getIntExtra("EXTRA_STATE", -1))
        assertEquals(10001, broadcasts[1].getIntExtra("KEY_TYPE", -1))
        assertEquals("Second Street", broadcasts[1].getStringExtra("NEXT_ROAD_NAME"))
        assertEquals(150, broadcasts[1].getIntExtra("SEG_REMAIN_DIS", -1))
        assertEquals(1_966, broadcasts[1].getIntExtra("ROUTE_REMAIN_DIS", -1))
        assertEquals(458, broadcasts[1].getIntExtra("ROUTE_REMAIN_TIME", -1))
        bridge.close()
    }

    private fun awaitBroadcasts(readBroadcasts: () -> List<Intent>, count: Int): List<Intent> {
        val deadline = System.nanoTime() + 2_000_000_000L
        var broadcasts = readBroadcasts()
        while (broadcasts.size < count && System.nanoTime() < deadline) {
            Thread.sleep(10)
            broadcasts = readBroadcasts()
        }
        assertEquals(count, broadcasts.size)
        return broadcasts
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

    companion object {
        private const val ACTION_AMAP_STANDARD_BROADCAST_SEND =
            "AUTONAVI_STANDARD_BROADCAST_SEND"
    }
}
