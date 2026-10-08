package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.os.Looper
import com.shilapi.xcertplay.carlife.CarLifeConnectionController
import com.shilapi.xcertplay.carlife.CarLifeTransport
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class GeekPlaySessionServiceTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Before
    @After
    fun resetSession() {
        CarLifeBackgroundSession.stop()
        CarPlayBackgroundSession.cancel(context)
        shadowOf(Looper.getMainLooper()).idle()
        CarPlayBackgroundSession.disconnected(CarPlayBackgroundSession.suppressedDevices())
    }

    @Test
    fun staleStopTokenCannotStopTheCurrentRequest() {
        var stopCalls = 0
        val request = claim { completion -> stopCalls++; completion() }
        val service = Robolectric.buildService(GeekPlaySessionService::class.java).create().get()

        val result = service.onStartCommand(
            stopIntent("different-${request.id}"),
            0,
            1,
        )

        assertEquals(android.app.Service.START_NOT_STICKY, result)
        assertEquals(0, stopCalls)
        assertFalse(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun staleStopTokenWithoutARequestStopsTheEmptyService() {
        val service = Robolectric.buildService(GeekPlaySessionService::class.java).create().get()

        val result = service.onStartCommand(stopIntent("expired-request"), 0, 1)

        assertEquals(android.app.Service.START_NOT_STICKY, result)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun matchingStopTokenStopsTheOwnedRequest() {
        var stopCalls = 0
        val request = claim { completion -> stopCalls++; completion() }
        val service = Robolectric.buildService(GeekPlaySessionService::class.java).create().get()

        service.onStartCommand(stopIntent(request.id), 0, 1)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, stopCalls)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun matchingCarLifeStopTokenClosesTheBackgroundController() {
        val controller = RecordingCarLifeController()
        val request = CarLifeBackgroundRequest(
            transport = CarLifeTransport.WIFI_HOTSPOT,
            sppValidationOnly = false,
            repairBluetoothAddress = null,
        )
        CarLifeBackgroundSession.claim(
            context,
            Any(),
            request,
            null,
            {},
            {},
        ) { _, _, _, _, _ -> controller }
        val service = Robolectric.buildService(GeekPlaySessionService::class.java).create().get()

        service.onStartCommand(stopIntent(request.id), 0, 1)

        assertEquals(1, controller.closeCount)
        assertFalse(CarLifeBackgroundSession.hasSession())
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    private fun stopIntent(requestId: String) =
        Intent(context, GeekPlaySessionService::class.java)
            .setAction(GeekPlaySessionService.ACTION_STOP)
            .putExtra(GeekPlaySessionService.EXTRA_REQUEST_ID, requestId)

    private fun claim(stop: (() -> Unit) -> Unit): HostConnectionRequest =
        CarPlayBackgroundSession.claim(
            context = context,
            candidate = Any(),
            initial = {
                HostConnectionRequest(
                    targetAddress = "AA:BB:CC:DD:EE:FF",
                    launchMode = CarPlayLaunchMode.WIRELESS,
                    hotspotMode = WirelessHotspotMode.WIFI_P2P,
                )
            },
            onChanged = {},
            stop = stop,
        )

    private class RecordingCarLifeController : CarLifeConnectionController {
        var closeCount = 0

        override fun retry() = Unit
        override fun sendHardKey(keyCode: Int): Boolean = false
        override fun onResume() = Unit
        override fun onPause() = Unit
        override fun close() {
            closeCount++
        }
    }
}
