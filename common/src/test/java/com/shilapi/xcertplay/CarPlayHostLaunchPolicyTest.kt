package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.shilapi.xcertplay.airplay.AirPlayConfig
import com.shilapi.xcertplay.airplay.AudioTransportMode
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.network.BluetoothAudioProfileSnapshot
import com.shilapi.xcertplay.network.BluetoothAudioTransportPolicy
import com.shilapi.xcertplay.network.BluetoothAudioTransportResolution
import com.shilapi.xcertplay.network.WirelessBluetoothBackendType
import com.shilapi.xcertplay.orchestration.CarPlayRuntimeConfig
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers
import java.io.File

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
        AirPlayPersistence.saveWirelessProjectionMode(
            context,
            WirelessProjectionMode.CARPLAY,
        )
        AirPlayPersistence.saveWirelessBluetoothAddress(context, "")
        context.getSharedPreferences("xcertplay_airplay", 0).edit()
            .remove("carplay_vehicle_name")
            .commit()
        removeGkuiSystemApp(context)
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

    @Test
    fun carLifeWirelessModeRejectsAutomaticCarPlayLaunch() {
        val address = "AA:BB:CC:DD:EE:01"
        AirPlayPersistence.saveWirelessBluetoothAddress(context, address)
        AirPlayPersistence.saveWirelessProjectionMode(
            context,
            WirelessProjectionMode.CARLIFE,
        )
        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()

        assertFalse(activity.accepts(Intent().putExtra("automatic_device", address)))
    }

    @Test
    fun startingCarPlayStopsRegisteredWiredAndroidHosts() {
        val iccoaHost = Robolectric.buildActivity(AndroidLinkHostActivity::class.java).get()
        val carLifeHost = Robolectric.buildActivity(CarLifeHostActivity::class.java).get()
        ProjectionSessionCoordinator.registerIccoa(iccoaHost)
        ProjectionSessionCoordinator.registerCarLife(carLifeHost)

        ProjectionSessionCoordinator.stopWiredAndroidForCarPlay()

        assertTrue(iccoaHost.isFinishing)
        assertTrue(carLifeHost.isFinishing)
        ProjectionSessionCoordinator.unregisterIccoa(iccoaHost)
        ProjectionSessionCoordinator.unregisterCarLife(carLifeHost)
    }

    @Test
    fun wiredAndroidHostsDisplaceEachOther() {
        val firstIccoaHost = Robolectric.buildActivity(AndroidLinkHostActivity::class.java).get()
        ProjectionSessionCoordinator.registerIccoa(firstIccoaHost)

        ProjectionSessionCoordinator.stopIccoaForCarLife()

        assertTrue(firstIccoaHost.isFinishing)
        val firstCarLifeHost = Robolectric.buildActivity(CarLifeHostActivity::class.java).get()
        ProjectionSessionCoordinator.registerCarLife(firstCarLifeHost)

        ProjectionSessionCoordinator.stopCarLifeForIccoa()

        assertTrue(firstCarLifeHost.isFinishing)
        ProjectionSessionCoordinator.unregisterIccoa(firstIccoaHost)
        ProjectionSessionCoordinator.unregisterCarLife(firstCarLifeHost)
    }

    @Test
    fun onlyRunnableCarPlayModesCanDisplaceIccoa() {
        assertTrue(shouldStopIccoaForCarPlay(CarPlayLaunchMode.WIRED))
        assertTrue(shouldStopIccoaForCarPlay(CarPlayLaunchMode.WIRELESS))
        assertFalse(shouldStopIccoaForCarPlay(CarPlayLaunchMode.DISABLED))
        assertFalse(
            shouldStopIccoaForCarPlay(CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED),
        )
    }

    @Test
    @Config(sdk = [28], qualifiers = "w1920dp-h720dp-land")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun connectionPageUsesGeekPlayBrandAndLogo() {
        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        val root = ReflectionHelpers.callInstanceMethod<View>(activity, "buildContentView")

        assertTrue(visibleText(root).contains(activity.getString(R.string.app_name)))
        assertTrue(hasImageDescription(root, activity.getString(R.string.app_name)))
        saveScreenshot(root, "carplay-connection-brand")
    }

    @Test
    fun vehicleNameAndFixedGeekPlayBrandFeedBothProtocolConfigurations() {
        AirPlayPersistence.saveCarPlayVehicleName(context, "Family Car")
        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        ReflectionHelpers.setField(activity, "airPlayIdentity", AirPlayPersistence.loadIdentity(context))
        ReflectionHelpers.callInstanceMethod<Void>(activity, "loadPersistedSettings")

        val runtimeConfig = ReflectionHelpers.callInstanceMethod<CarPlayRuntimeConfig>(
            activity,
            "createRuntimeConfig",
            ReflectionHelpers.ClassParameter.from(
                CarPlayLaunchMode::class.java,
                CarPlayLaunchMode.WIRED,
            ),
        )
        assertEquals("Family Car", runtimeConfig.identification.name)
        assertEquals("GeekPlay", runtimeConfig.identification.manufacturer)
        assertEquals("GeekPlay", runtimeConfig.identification.modelIdentifier)
        assertEquals("Family Car", runtimeConfig.label)

        val displaySizeClass = Class.forName(
            "${CarPlayHostActivity::class.java.name}\$DisplaySize",
        )
        val displaySize = displaySizeClass
            .getDeclaredConstructor(
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )
            .apply { isAccessible = true }
            .newInstance(1920, 720)
        val audioTransport = BluetoothAudioTransportPolicy.resolve(
            requestedMedia = AudioTransportMode.CARPLAY,
            requestedPhone = AudioTransportMode.CARPLAY,
            preferredAddress = null,
            snapshot = BluetoothAudioProfileSnapshot(WirelessBluetoothBackendType.UNAVAILABLE),
        )
        val createAirPlayConfig = CarPlayHostActivity::class.java.getDeclaredMethod(
            "createAirPlayConfig",
            displaySizeClass,
            BluetoothAudioTransportResolution::class.java,
        ).apply { isAccessible = true }
        val airPlayConfig = createAirPlayConfig.invoke(
            activity,
            displaySize,
            audioTransport,
        ) as AirPlayConfig
        assertEquals("Family Car", airPlayConfig.deviceName)
        assertEquals("GeekPlay", airPlayConfig.manufacturer)
        assertEquals("GeekPlay", airPlayConfig.model)
        assertEquals("Family Car", airPlayConfig.oemLabel)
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

    private fun visibleText(root: View): List<String> {
        val output = mutableListOf<String>()
        fun visit(view: View) {
            if (view.visibility != View.VISIBLE) return
            if (view is TextView) output += view.text.toString()
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) visit(view.getChildAt(index))
            }
        }
        visit(root)
        return output
    }

    private fun hasImageDescription(root: View, description: String): Boolean {
        if (root is ImageView && root.contentDescription == description) return true
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                if (hasImageDescription(root.getChildAt(index), description)) return true
            }
        }
        return false
    }

    private fun saveScreenshot(root: View, name: String) {
        val width = root.resources.displayMetrics.widthPixels
        val height = root.resources.displayMetrics.heightPixels
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val output = File("build/reports/$name.png")
        output.parentFile?.mkdirs()
        output.outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
