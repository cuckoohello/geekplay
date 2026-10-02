package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.os.Looper
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.After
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
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class CarPlayHostLaunchPolicyTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Before
    @After
    fun resetSession() {
        CarPlayBackgroundSession.cancel(context)
        shadowOf(Looper.getMainLooper()).idle()
        CarPlayBackgroundSession.disconnected(CarPlayBackgroundSession.suppressedDevices())
        AirPlayPersistence.saveWirelessEnabled(context, true)
        AirPlayPersistence.saveWirelessBluetoothAddress(context, "")
    }

    @Test
    fun requestTokenAcceptsOnlyTheCurrentRequest() {
        val request = claim("AA:BB:CC:DD:EE:01")
        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()

        assertTrue(activity.accepts(Intent().putExtra(
            GeekPlaySessionService.EXTRA_REQUEST_ID,
            request.id,
        )))
        assertFalse(activity.accepts(Intent().putExtra(
            GeekPlaySessionService.EXTRA_REQUEST_ID,
            "expired-${request.id}",
        )))
    }

    @Test
    fun cancelledAutomaticDeviceCannotReopenTheHostUntilDisconnect() {
        val address = "AA:BB:CC:DD:EE:01"
        AirPlayPersistence.saveWirelessBluetoothAddress(context, address)
        claim(address)
        CarPlayBackgroundSession.cancel(context)
        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        val automatic = Intent().putExtra("automatic_device", address)

        assertFalse(activity.accepts(automatic))

        CarPlayBackgroundSession.disconnected(setOf(address))
        assertTrue(activity.accepts(automatic))
    }

    private fun claim(address: String): HostConnectionRequest =
        CarPlayBackgroundSession.claim(
            context = context,
            candidate = Any(),
            initial = {
                HostConnectionRequest(
                    targetAddress = address,
                    launchMode = CarPlayLaunchMode.WIRELESS,
                    hotspotMode = WirelessHotspotMode.WIFI_P2P,
                )
            },
            onChanged = {},
            stop = { it() },
        )

    private fun CarPlayHostActivity.accepts(intent: Intent): Boolean =
        ReflectionHelpers.callInstanceMethod(
            this,
            "acceptsLaunch",
            ReflectionHelpers.ClassParameter.from(Intent::class.java, intent),
        )
}
