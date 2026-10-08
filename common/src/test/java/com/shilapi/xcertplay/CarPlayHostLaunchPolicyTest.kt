package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.Button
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
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import com.shilapi.xcertplay.system.E01GocRepairProtocol
import com.shilapi.xcertplay.system.E01GocRepairStage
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
        AirPlayPersistence.saveProjectionProtocolMode(context, ProjectionProtocolMode.BOTH)
        AirPlayPersistence.saveWirelessEnabled(context, true)
        AirPlayPersistence.saveWirelessProjectionMode(
            context,
            WirelessProjectionMode.CARPLAY,
        )
        AirPlayPersistence.saveWirelessBluetoothAddress(context, "")
        context.getSharedPreferences("xcertplay_airplay", 0).edit()
            .remove("carplay_vehicle_name")
            .commit()
        context.getSharedPreferences("e01_goc_firmware", Context.MODE_PRIVATE).edit()
            .clear()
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
    fun globalCarLifeOnlyModeRejectsAutomaticCarPlayLaunch() {
        val address = "AA:BB:CC:DD:EE:01"
        AirPlayPersistence.saveWirelessBluetoothAddress(context, address)
        AirPlayPersistence.saveProjectionProtocolMode(
            context,
            ProjectionProtocolMode.CARLIFE_ONLY,
        )
        AirPlayPersistence.saveWirelessProjectionMode(
            context,
            WirelessProjectionMode.CARPLAY,
        )
        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()

        assertFalse(activity.accepts(Intent().putExtra("automatic_device", address)))
    }

    @Test
    fun startingCarPlayStopsRegisteredCarLifeHost() {
        val carLifeHost = Robolectric.buildActivity(CarLifeHostActivity::class.java).get()
        ProjectionSessionCoordinator.registerCarLife(carLifeHost)
        assertTrue(ProjectionSessionCoordinator.hasCarLifeHost())

        ProjectionSessionCoordinator.stopCarLifeForCarPlay()

        assertTrue(carLifeHost.isFinishing)
        assertFalse(ProjectionSessionCoordinator.hasCarLifeHost())
        ProjectionSessionCoordinator.unregisterCarLife(carLifeHost)
    }

    @Test
    fun onlyRunnableCarPlayModesCanDisplaceCarLife() {
        assertTrue(shouldStopCarLifeForCarPlay(CarPlayLaunchMode.WIRED))
        assertTrue(shouldStopCarLifeForCarPlay(CarPlayLaunchMode.WIRELESS))
        assertFalse(shouldStopCarLifeForCarPlay(CarPlayLaunchMode.DISABLED))
        assertFalse(
            shouldStopCarLifeForCarPlay(CarPlayLaunchMode.WIRELESS_CONFIGURATION_REQUIRED),
        )
    }

    @Test
    fun repairLaunchUsesIntentAddressAndForcesWirelessMode() {
        installGkuiSystemApp(context)
        AirPlayPersistence.saveWirelessEnabled(context, false)
        AirPlayPersistence.saveWirelessBluetoothAddress(context, "AA:BB:CC:DD:EE:01")
        val intent = Intent(context, CarPlayHostActivity::class.java)
            .putExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL, E01GocRepairProtocol.CARPLAY.name)
            .putExtra(EXTRA_E01_GOC_REPAIR_ADDRESS, "AA:BB:CC:DD:EE:02")
            .putExtra(EXTRA_E01_GOC_REPAIR_TEST, false)
        val activity = Robolectric.buildActivity(
            CarPlayHostActivity::class.java,
            intent,
        ).get()

        assertEquals(
            "AA:BB:CC:DD:EE:02",
            ReflectionHelpers.callInstanceMethod<String>(
                activity,
                "activeWirelessBluetoothAddress",
            ),
        )
        assertEquals(
            CarPlayLaunchMode.WIRELESS,
            ReflectionHelpers.callInstanceMethod<CarPlayLaunchMode>(
                activity,
                "currentLaunchMode",
            ),
        )
    }

    @Test
    fun repairLaunchRejectsUnrelatedIntentAndRequiresMatchingReconnectAddress() {
        installGkuiSystemApp(context)
        context.getSharedPreferences("e01_goc_firmware", Context.MODE_PRIVATE).edit()
            .putString("repair_protocol", E01GocRepairProtocol.CARPLAY.name)
            .putString("repair_stage", E01GocRepairStage.RECONNECTING.name)
            .putString("repair_bluetooth_address", "AA:BB:CC:DD:EE:02")
            .commit()
        val repairIntent = Intent(context, CarPlayHostActivity::class.java)
            .putExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL, E01GocRepairProtocol.CARPLAY.name)
            .putExtra(EXTRA_E01_GOC_REPAIR_ADDRESS, "AA:BB:CC:DD:EE:02")
            .putExtra(EXTRA_E01_GOC_REPAIR_TEST, false)
        val activity = Robolectric.buildActivity(
            CarPlayHostActivity::class.java,
            repairIntent,
        ).get()

        assertTrue(
            ReflectionHelpers.callInstanceMethod<Boolean>(
                activity,
                "shouldCompleteCarPlayRepair",
            ),
        )
        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onNewIntent",
            ReflectionHelpers.ClassParameter.from(
                Intent::class.java,
                Intent(context, CarPlayHostActivity::class.java),
            ),
        )
        assertEquals(
            "AA:BB:CC:DD:EE:02",
            activity.intent.getStringExtra(EXTRA_E01_GOC_REPAIR_ADDRESS),
        )

        context.getSharedPreferences("e01_goc_firmware", Context.MODE_PRIVATE).edit()
            .putString("repair_bluetooth_address", "AA:BB:CC:DD:EE:03")
            .commit()
        assertFalse(
            ReflectionHelpers.callInstanceMethod<Boolean>(
                activity,
                "shouldCompleteCarPlayRepair",
            ),
        )
    }

    @Test
    fun temporaryRepairValidationHidesBackAction() {
        installGkuiSystemApp(context)
        val activity = Robolectric.buildActivity(
            CarPlayHostActivity::class.java,
            Intent(context, CarPlayHostActivity::class.java)
                .putExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL, E01GocRepairProtocol.CARPLAY.name)
                .putExtra(EXTRA_E01_GOC_REPAIR_ADDRESS, "AA:BB:CC:DD:EE:02")
                .putExtra(EXTRA_E01_GOC_REPAIR_TEST, true),
        ).get()
        val root = ReflectionHelpers.callInstanceMethod<View>(activity, "buildContentView")

        assertEquals(
            View.GONE,
            findButton(root, activity.getString(R.string.back_to_geekplay)).visibility,
        )
    }

    @Test
    fun videoTextureIsOpaqueForDirectComposition() {
        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        ReflectionHelpers.callInstanceMethod<View>(activity, "buildContentView")
        val video = ReflectionHelpers.getField<TextureView>(activity, "videoView")

        assertTrue(video.isOpaque)
    }

    @Test
    fun smoothVideoUsesSurfaceOutput() {
        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        ReflectionHelpers.setField(activity, "smoothVideo", true)
        ReflectionHelpers.callInstanceMethod<View>(activity, "buildContentView")

        assertTrue(ReflectionHelpers.getField<View>(activity, "videoView") is SurfaceView)
    }

    @Test
    fun temporaryRepairValidationReturnsToProgressWithoutAnimation() {
        installGkuiSystemApp(context)
        val activity = Robolectric.buildActivity(
            CarPlayHostActivity::class.java,
            Intent(context, CarPlayHostActivity::class.java)
                .putExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL, E01GocRepairProtocol.CARPLAY.name)
                .putExtra(EXTRA_E01_GOC_REPAIR_ADDRESS, "AA:BB:CC:DD:EE:02")
                .putExtra(EXTRA_E01_GOC_REPAIR_TEST, true),
        ).get()

        ReflectionHelpers.callInstanceMethod<Unit>(activity, "returnToRepairProgress")

        val next = shadowOf(activity).nextStartedActivity
        assertEquals(E01GocRepairActivity::class.java.name, next.component?.className)
        assertTrue(next.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION != 0)
    }

    @Test
    fun failedRepairReconnectReturnsToRepairWithTerminalFailure() {
        installGkuiSystemApp(context)
        context.getSharedPreferences("e01_goc_firmware", Context.MODE_PRIVATE).edit()
            .putString("repair_protocol", E01GocRepairProtocol.CARPLAY.name)
            .putString("repair_stage", E01GocRepairStage.RECONNECTING.name)
            .putString("repair_bluetooth_address", "AA:BB:CC:DD:EE:02")
            .commit()
        val activity = Robolectric.buildActivity(
            CarPlayHostActivity::class.java,
            Intent(context, CarPlayHostActivity::class.java)
                .putExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL, E01GocRepairProtocol.CARPLAY.name)
                .putExtra(EXTRA_E01_GOC_REPAIR_ADDRESS, "AA:BB:CC:DD:EE:02")
                .putExtra(EXTRA_E01_GOC_REPAIR_TEST, false),
        ).get()

        assertTrue(
            ReflectionHelpers.callInstanceMethod<Boolean>(
                activity,
                "failCarPlayRepairReconnect",
                ReflectionHelpers.ClassParameter.from(
                    String::class.java,
                    "post-install wireless control failed",
                ),
            ),
        )
        shadowOf(Looper.getMainLooper()).idle()

        val progress = E01GocFirmwareManager.repairProgress(activity)
        assertEquals(E01GocRepairStage.FAILED, progress.stage)
        assertEquals(E01GocRepairStage.RECONNECTING, progress.failedStage)
        assertEquals("post-install wireless control failed", progress.failure)
        assertEquals(
            E01GocRepairActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className,
        )
        assertTrue(activity.isFinishing)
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

    private fun findButton(root: View, label: String): Button {
        if (root is Button && root.text.toString() == label) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                runCatching { findButton(root.getChildAt(index), label) }
                    .getOrNull()
                    ?.let { return it }
            }
        }
        error("Button not found: $label")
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
