package com.shilapi.xcertplay

import android.content.Context
import android.os.Looper
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class CarPlayBackgroundSessionTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Before
    @After
    fun resetSession() {
        CarPlayBackgroundSession.cancel(context)
        shadowOf(Looper.getMainLooper()).idle()
        CarPlayBackgroundSession.disconnected(CarPlayBackgroundSession.suppressedDevices())
        context.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE)
            .edit()
            .remove("carplay_theme_mode")
            .commit()
    }

    @Test
    fun claimTransfersOwnershipWithoutReplacingTheRequest() {
        val firstOwner = Any()
        val secondOwner = Any()
        var initialCalls = 0
        val first = claim(firstOwner) {
            initialCalls++
            request("AA:BB:CC:DD:EE:01")
        }
        val second = claim(secondOwner) {
            initialCalls++
            request("AA:BB:CC:DD:EE:02")
        }

        assertSame(first, second)
        assertEquals(1, initialCalls)
        assertFalse(CarPlayBackgroundSession.isOwner(firstOwner))
        assertTrue(CarPlayBackgroundSession.isOwner(secondOwner))
    }

    @Test
    fun cancellationInvalidatesTheRequestTokenAndSuppressesItsDevice() {
        val owner = Any()
        val request = claim(owner) { request("aa:bb:cc:dd:ee:ff") }
        assertTrue(CarPlayBackgroundSession.acceptsResume(request.id))

        CarPlayBackgroundSession.cancel(context)

        assertFalse(CarPlayBackgroundSession.hasSession())
        assertFalse(CarPlayBackgroundSession.acceptsResume(request.id))
        assertTrue(CarPlayBackgroundSession.automaticSuppressed("AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun disconnectClearsOnlySuppressionForDevicesNoLongerConnected() {
        claim(Any()) { request("AA:BB:CC:DD:EE:01") }
        CarPlayBackgroundSession.cancel(context)
        claim(Any()) { request("AA:BB:CC:DD:EE:02") }
        CarPlayBackgroundSession.cancel(context)

        CarPlayBackgroundSession.disconnected(setOf("aa:bb:cc:dd:ee:01"))

        assertFalse(CarPlayBackgroundSession.automaticSuppressed("AA:BB:CC:DD:EE:01"))
        assertTrue(CarPlayBackgroundSession.automaticSuppressed("AA:BB:CC:DD:EE:02"))
    }

    @Test
    fun queuedStopDoesNotStopAReplacementRequest() {
        var oldStops = 0
        var newStops = 0
        claim(Any(), stop = { completion -> oldStops++; completion() }) {
            request("AA:BB:CC:DD:EE:01")
        }

        CarPlayBackgroundSession.stop(context)
        CarPlayBackgroundSession.cancel(context)
        claim(Any(), stop = { completion -> newStops++; completion() }) {
            request("AA:BB:CC:DD:EE:02")
        }
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(0, oldStops)
        assertEquals(0, newStops)
        assertEquals("AA:BB:CC:DD:EE:02", CarPlayBackgroundSession.request?.targetAddress)
    }

    @Test
    fun themePreferenceDoesNotReviseConnectionConfiguration() {
        var configurationWakeups = 0
        val request = CarPlayBackgroundSession.claim(
            context = context,
            candidate = Any(),
            initial = { request("AA:BB:CC:DD:EE:01") },
            onChanged = { configurationWakeups++ },
            stop = { it() },
        )
        val initialRevision = request.configRevision

        AirPlayPersistence.saveCarPlayThemeMode(context, CarPlayThemeMode.DARK)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(initialRevision, request.configRevision)
        assertEquals(0, configurationWakeups)
    }

    private fun claim(
        owner: Any,
        stop: (() -> Unit) -> Unit = { it() },
        initial: () -> HostConnectionRequest,
    ): HostConnectionRequest = CarPlayBackgroundSession.claim(
        context = context,
        candidate = owner,
        initial = initial,
        onChanged = {},
        stop = stop,
    )

    private fun request(address: String) = HostConnectionRequest(
        targetAddress = address,
        launchMode = CarPlayLaunchMode.WIRELESS,
        hotspotMode = WirelessHotspotMode.WIFI_P2P,
    )
}
