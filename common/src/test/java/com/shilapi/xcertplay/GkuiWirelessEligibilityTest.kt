package com.shilapi.xcertplay

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Looper
import com.shilapi.xcertplay.airplay.*
import com.shilapi.xcertplay.orchestration.*
import com.shilapi.xcertplay.system.GkuiPlatform
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GkuiWirelessEligibilityTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun legacyPlatformRequiresAnEnabledSystemPackage() {
        ShadowBuild.setModel("E01")
        ShadowBuild.setDevice("GE13QJ")
        assertFalse(GkuiPlatform.allowsWireless(context))
        fun install(flags: Int, enabled: Boolean) {
            shadowOf(context.packageManager).installPackage(PackageInfo().apply {
                packageName = GkuiPlatform.ECARX_BLUETOOTH_PACKAGE
                applicationInfo = ApplicationInfo().apply {
                    packageName = GkuiPlatform.ECARX_BLUETOOTH_PACKAGE
                    this.flags = flags
                    this.enabled = enabled
                }
            })
        }
        install(0, true)
        assertFalse(GkuiPlatform.allowsWireless(context))
        install(ApplicationInfo.FLAG_SYSTEM, false)
        assertFalse(GkuiPlatform.allowsWireless(context))
        install(ApplicationInfo.FLAG_SYSTEM, true)
        assertTrue(GkuiPlatform.allowsWireless(context))
        AirPlayPersistence.saveWirelessEnabled(context, true)
        assertTrue(AirPlayPersistence.loadWirelessEnabled(context))
    }

    @Test
    fun bluetoothBroadcastCannotLaunchOnUnrecognizedPlatformWithOldPreferences() {
        context.getSharedPreferences("xcertplay_airplay", 0).edit()
            .putBoolean("wireless_enabled", true).commit()
        AirPlayPersistence.rememberWirelessCarPlayDevice(
            context, WirelessCarPlayDevice("AA:BB:CC:DD:EE:01", "Test iPhone"),
        )
        WirelessCarPlayAutoConnectReceiver().onReceive(
            context,
            Intent(EcarxBluetoothConnectionBroadcasts.HEADSET_CONNECTION_STATE_CHANGED)
                .putExtra("ecarx.bluetooth.profile.extra.STATE", 2),
        )
        assertNull(shadowOf(context).nextStartedActivity)
        assertFalse(CarPlayBackgroundSession.hasSession())
    }

    @Test
    fun directControllerStartRejectsBeforeMfiOrWirelessTransportWork() {
        val statuses = mutableListOf<CarPlayStatus>()
        val controller = CarPlayController(
            context = context,
            config = CarPlayRuntimeConfig(
                identification = Iap2IdentificationConfig("Test", "Test", "Test", "Test", "1", "1", 0),
                transport = CarPlayTransport.WIRELESS,
                wirelessHotspotMode = WirelessHotspotMode.WIFI_P2P,
                hudEnabled = false,
            ),
            airPlayConfig = AirPlayConfig(
                "Test", "00:00:00:00:00:01", "00:00:00:00:00:01", "1",
                AirPlayDisplayConfig(1920, 720),
            ),
            identity = AirPlayIdentity(ByteArray(32), ByteArray(32), "test"),
            pairings = PairingStore(),
            listener = object : AirPlaySessionListener {},
            media = object : AirPlayMediaHandler {},
            reportStatus = { statuses += it },
        )
        try {
            controller.start()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                listOf(CarPlayStatus.Failed("Wireless CarPlay is available only on GKUI head units")),
                statuses,
            )
        } finally {
            controller.close()
            assertTrue(controller.awaitClosed(1000))
        }
    }
}
