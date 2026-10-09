package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Button
import android.widget.TextView
import com.shilapi.xcertplay.carlife.CarLifeFailure
import com.shilapi.xcertplay.carlife.CarLifeFailureKind
import com.shilapi.xcertplay.carlife.CarLifeStatus
import com.shilapi.xcertplay.carlife.CarLifeTransport
import com.shilapi.xcertplay.carlife.CarLifeUsbTransition
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import com.shilapi.xcertplay.system.E01GocRepairProtocol
import com.shilapi.xcertplay.system.E01GocRepairStage
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class CarLifeHostActivityTest {
    @Before
    @After
    fun resetWiredMode() {
        CarLifeBackgroundSession.stop()
        AirPlayPersistence.saveProjectionProtocolMode(
            RuntimeEnvironment.getApplication(),
            ProjectionProtocolMode.BOTH,
        )
        AirPlayPersistence.saveWiredEnabled(RuntimeEnvironment.getApplication(), true)
        AirPlayPersistence.saveWirelessEnabled(
            RuntimeEnvironment.getApplication(),
            false,
        )
        AirPlayPersistence.saveWirelessProjectionMode(
            RuntimeEnvironment.getApplication(),
            WirelessProjectionMode.CARPLAY,
        )
        AirPlayPersistence.saveWirelessCarLifeNetworkMode(
            RuntimeEnvironment.getApplication(),
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
        )
        AirPlayPersistence.saveWirelessCarLifeBluetoothAddress(
            RuntimeEnvironment.getApplication(),
            "",
        )
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE)
            .edit()
            .remove("wireless_carlife_devices")
            .commit()
        AirPlayPersistence.saveAppLanguage(
            RuntimeEnvironment.getApplication(),
            AppLanguage.SIMPLIFIED_CHINESE,
        )
        AirPlayPersistence.saveWiredProjectionMode(
            RuntimeEnvironment.getApplication(),
            WiredProjectionMode.BOTH,
        )
        RuntimeEnvironment.getApplication().getSharedPreferences(
            "e01_goc_firmware",
            Context.MODE_PRIVATE,
        ).edit().clear().commit()
        CarLifeUsbTransition.clear(RuntimeEnvironment.getApplication())
        removeGkuiSystemApp(RuntimeEnvironment.getApplication())
    }

    @Test
    fun autoModeAcceptsSupportedAndroidVendorForDirectCarLifeLaunch() {
        val activity = Robolectric.buildActivity(
            CarLifeHostActivity::class.java,
            attachIntent(
                UsbProjectionDeviceClassifier.OPPO_VENDOR_ID,
                0xff96,
            ),
        ).create().get()

        assertFalse(activity.isFinishing)
        activity.finish()
    }

    @Test
    fun finishingProjectionActivityKeepsCarLifeSessionOwnedByService() {
        val controller = Robolectric.buildActivity(
            CarLifeHostActivity::class.java,
            attachIntent(
                UsbProjectionDeviceClassifier.OPPO_VENDOR_ID,
                0xff96,
            ),
        ).create().start().resume()
        shadowOf(Looper.getMainLooper()).idle()

        controller.pause().stop().destroy()

        assertTrue(CarLifeBackgroundSession.hasSession())
        assertFalse(CarLifeBackgroundSession.projectionForeground)
    }

    @Test
    fun autoModeAcceptsHuaweiAndShowsTypedProtocolFailure() {
        val device = usbDevice(
            UsbProjectionDeviceClassifier.HUAWEI_VENDOR_ID,
            0x103a,
        )
        val usbManager = RuntimeEnvironment.getApplication()
            .getSystemService(Context.USB_SERVICE) as UsbManager
        shadowOf(usbManager).addOrUpdateUsbDevice(device, true)
        val controller = Robolectric.buildActivity(
            CarLifeHostActivity::class.java,
            attachIntent(device),
        )
        val activity = controller.create().start().resume().visible().get()
        val root = activity.findViewById<ViewGroup>(android.R.id.content)

        shadowOf(Looper.getMainLooper()).idle()
        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onStatus",
            ReflectionHelpers.ClassParameter.from(
                CarLifeStatus::class.java,
                CarLifeStatus.Failed(
                    CarLifeFailure(
                        CarLifeFailureKind.PROTOCOL_INITIALIZATION,
                        "native protocol unavailable",
                    ),
                ),
            ),
        )

        val text = visibleText(root).joinToString("\n")
        assertTrue(text.contains(activity.getString(R.string.carlife_connection_failed)))
        assertTrue(
            text.contains(
                activity.getString(R.string.carlife_error_protocol_initialization),
            ),
        )
        assertTrue(text.contains("CL-001"))
        assertTrue(text.contains(activity.getString(R.string.carlife_connection_mode)))
        assertTrue(hasImageDescription(root, activity.getString(R.string.app_name)))
        val content = root.getChildAt(0) as ViewGroup
        val panel = content.getChildAt(2) as ViewGroup
        val columns = panel.getChildAt(0) as ViewGroup
        assertEquals(3, columns.childCount)
        saveScreenshot(root, "carlife-native-protocol-failure")

        controller.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [28], qualifiers = "w800dp-h480dp-land")
    fun failurePageShowsScreenPermissionCodeAndSanitizedDetail() {
        AirPlayPersistence.saveWiredProjectionMode(
            RuntimeEnvironment.getApplication(),
            WiredProjectionMode.CARLIFE_ONLY,
        )
        val controller = Robolectric.buildActivity(
            CarLifeHostActivity::class.java,
            attachIntent(0x1234, 0xabcd),
        )
        val activity = controller.create().start().resume().visible().get()
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        shadowOf(Looper.getMainLooper()).idle()

        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onStatus",
            ReflectionHelpers.ClassParameter.from(
                CarLifeStatus::class.java,
                CarLifeStatus.Authenticating,
            ),
        )
        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onStatus",
            ReflectionHelpers.ClassParameter.from(
                CarLifeStatus::class.java,
                CarLifeStatus.Failed(
                    CarLifeFailure(
                        CarLifeFailureKind.SCREEN_PERMISSION_REQUIRED,
                        "peer=C0:A6:00:29:58:0A\nscreen prompt denied",
                    ),
                ),
            ),
        )

        val text = visibleText(root).joinToString("\n")
        assertTrue(text.contains(activity.getString(R.string.carlife_error_screen_permission)))
        assertTrue(text.contains("CL-205"))
        assertTrue(text.contains("peer=[address] screen prompt denied"))
        assertFalse(text.contains("C0:A6:00:29:58:0A"))
        assertTrue(text.contains(activity.getString(R.string.retry_now)))
        assertTrue(
            text.contains("!  ${activity.getString(R.string.carlife_step_authentication)}"),
        )
        saveScreenshot(root, "carlife-screen-permission")

        controller.pause().stop().destroy()
    }

    @Test
    fun failureDetailRejectsSecretsAndBlankText() {
        assertNull(sanitizeCarLifeFailureDetail("token=secret"))
        assertNull(sanitizeCarLifeFailureDetail(" \n\t "))
        assertEquals(
            "peer=[ip]",
            sanitizeCarLifeFailureDetail("peer=192.168.1.12"),
        )
    }

    @Test
    fun wirelessHotspotLaunchNeedsNoUsbAndUsesTheSharedConnectionUi() {
        val application = RuntimeEnvironment.getApplication()
        installGkuiSystemApp(application)
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessProjectionMode(
            application,
            WirelessProjectionMode.CARLIFE,
        )
        val controller = Robolectric.buildActivity(
            CarLifeHostActivity::class.java,
            CarLifeHostActivity.wirelessHotspotIntent(application),
        )
        val activity = controller.create().get()
        val root = activity.findViewById<ViewGroup>(android.R.id.content)

        assertFalse(activity.isFinishing)
        val text = visibleText(root).joinToString("\n")
        assertTrue(
            text.contains(
                activity.getString(R.string.wireless_carlife_hotspot_connection_mode),
            ),
        )
        assertTrue(text.contains(activity.getString(R.string.wireless_carlife_hotspot_preparing)))
        assertFalse(text.contains("蓝牙"))
        assertFalse(text.contains("Bluetooth"))
        assertTrue(text.contains(activity.getString(R.string.wireless_carlife_step_network)))
        assertTrue(hasImageDescription(root, activity.getString(R.string.app_name)))
        saveScreenshot(root, "wireless-carlife-preparing-hotspot")

        controller.destroy()
    }

    @Test
    @Config(sdk = [28], qualifiers = "w800dp-h480dp-land")
    fun compactWirelessHotspotPageKeepsConnectionGuidanceVisible() {
        val application = RuntimeEnvironment.getApplication()
        installGkuiSystemApp(application)
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessProjectionMode(
            application,
            WirelessProjectionMode.CARLIFE,
        )
        AirPlayPersistence.saveAppLanguage(application, AppLanguage.ENGLISH)
        val controller = Robolectric.buildActivity(
            CarLifeHostActivity::class.java,
            CarLifeHostActivity.wirelessHotspotIntent(application),
        )
        val activity = controller.create().get()
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        val text = visibleText(root)

        assertTrue(
            text.contains(
                activity.getString(R.string.wireless_carlife_hotspot_connection_mode),
            ),
        )
        assertTrue(text.contains(activity.getString(R.string.wireless_carlife_hotspot_preparing)))
        assertTrue(text.contains(activity.getString(R.string.back_to_geekplay)))
        saveScreenshot(root, "wireless-carlife-preparing-hotspot-800x480")

        controller.destroy()
    }

    @Test
    fun wirelessDirectLaunchUsesBluetoothSpecificGuidance() {
        val application = RuntimeEnvironment.getApplication()
        installGkuiSystemApp(application)
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessProjectionMode(
            application,
            WirelessProjectionMode.CARLIFE,
        )
        AirPlayPersistence.saveWirelessCarLifeNetworkMode(
            application,
            WirelessHotspotMode.WIFI_P2P,
        )
        val controller = Robolectric.buildActivity(
            CarLifeHostActivity::class.java,
            CarLifeHostActivity.wirelessDirectIntent(application),
        )
        val activity = controller.create().get()
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        val text = visibleText(root).joinToString("\n")

        assertFalse(activity.isFinishing)
        assertTrue(
            text.contains(
                activity.getString(R.string.wireless_carlife_p2p_connection_mode),
            ),
        )
        assertTrue(text.contains(activity.getString(R.string.wireless_carlife_p2p_preparing)))
        assertTrue(text.contains("蓝牙") || text.contains("Bluetooth"))

        controller.destroy()
    }

    @Test
    fun carLifeRepairIntentBypassesNormalWirelessPreferences() {
        val application = RuntimeEnvironment.getApplication()
        installGkuiSystemApp(application)
        application.getSharedPreferences("e01_goc_firmware", Context.MODE_PRIVATE).edit()
            .putString("repair_protocol", E01GocRepairProtocol.CARLIFE.name)
            .putString("repair_stage", E01GocRepairStage.CANDIDATE_READY.name)
            .putString("repair_bluetooth_address", "AA:BB:CC:DD:EE:02")
            .commit()

        val intent = CarLifeHostActivity.wirelessDirectRepairIntent(
            context = application,
            bluetoothAddress = "AA:BB:CC:DD:EE:02",
            validation = true,
        )
        val controller = Robolectric.buildActivity(CarLifeHostActivity::class.java, intent)
        val activity = controller.create().get()

        assertFalse(activity.isFinishing)
        assertEquals(
            E01GocRepairProtocol.CARLIFE.name,
            intent.getStringExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL),
        )
        assertTrue(intent.getBooleanExtra(EXTRA_E01_GOC_REPAIR_TEST, false))
        val back = findButton(
            activity.findViewById(android.R.id.content),
            activity.getString(R.string.back_to_geekplay),
        )
        assertEquals(View.GONE, back.visibility)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "returnToHome")
        assertFalse(activity.isFinishing)

        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onNewIntent",
            ReflectionHelpers.ClassParameter.from(
                Intent::class.java,
                attachIntent(UsbProjectionDeviceClassifier.OPPO_VENDOR_ID, 0xff96),
            ),
        )
        assertEquals(
            E01GocRepairProtocol.CARLIFE.name,
            activity.intent.getStringExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL),
        )
        controller.destroy()
    }

    @Test
    fun onlyWifiDirectGocFailureShowsCarLifeRepairAction() {
        val application = RuntimeEnvironment.getApplication()
        installGkuiSystemApp(application)
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessProjectionMode(application, WirelessProjectionMode.CARLIFE)
        AirPlayPersistence.saveWirelessCarLifeNetworkMode(
            application,
            WirelessHotspotMode.WIFI_P2P,
        )
        AirPlayPersistence.saveWirelessCarLifeBluetoothAddress(
            application,
            "AA:BB:CC:DD:EE:02",
        )
        AirPlayPersistence.saveWirelessCarLifeBluetoothName(application, "Honor")
        val controller = Robolectric.buildActivity(
            CarLifeHostActivity::class.java,
            CarLifeHostActivity.wirelessDirectIntent(application),
        )
        val activity = controller.create().start().resume().visible().get()

        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onStatus",
            ReflectionHelpers.ClassParameter.from(
                CarLifeStatus::class.java,
                CarLifeStatus.WaitingForWirelessSpp,
            ),
        )
        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onStatus",
            ReflectionHelpers.ClassParameter.from(
                CarLifeStatus::class.java,
                CarLifeStatus.Failed(
                    CarLifeFailure(
                        CarLifeFailureKind.GOC_SPP_UNAVAILABLE,
                        "SPP unavailable",
                    ),
                ),
            ),
        )

        val repair = findButton(
            activity.findViewById(android.R.id.content),
            activity.getString(R.string.open_goc_firmware_management),
        )
        assertTrue(repair.isShown)
        val retry = findButton(
            activity.findViewById(android.R.id.content),
            activity.getString(R.string.retry_now),
        )
        assertEquals(Color.WHITE, retry.currentTextColor)
        assertEquals(Color.BLACK, repair.currentTextColor)
        assertTrue(
            visibleText(activity.findViewById(android.R.id.content)).contains(
                "!  ${activity.getString(R.string.carlife_step_protocol)}",
            ),
        )
        saveScreenshot(
            activity.findViewById(android.R.id.content),
            "wireless-carlife-goc-repair",
        )
        repair.performClick()
        val launched = shadowOf(activity).nextStartedActivity
        assertEquals(E01GocRepairActivity::class.java.name, launched.component?.className)
        assertEquals(
            E01GocRepairProtocol.CARLIFE.name,
            launched.getStringExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL),
        )
        assertEquals(
            "AA:BB:CC:DD:EE:02",
            launched.getStringExtra(EXTRA_E01_GOC_REPAIR_ADDRESS),
        )
        controller.pause().stop().destroy()
    }

    @Test
    fun runningCarLifeCompletesOnlyCarLifeReconnect() {
        val application = RuntimeEnvironment.getApplication()
        installGkuiSystemApp(application)
        application.getSharedPreferences("e01_goc_firmware", Context.MODE_PRIVATE).edit()
            .putString("repair_protocol", E01GocRepairProtocol.CARLIFE.name)
            .putString("repair_stage", E01GocRepairStage.RECONNECTING.name)
            .putString("repair_bluetooth_address", "AA:BB:CC:DD:EE:02")
            .commit()
        AirPlayPersistence.saveWirelessCarLifeBluetoothName(application, "Honor")
        val intent = CarLifeHostActivity.wirelessDirectRepairIntent(
            context = application,
            bluetoothAddress = "AA:BB:CC:DD:EE:02",
            validation = false,
        )
        val controller = Robolectric.buildActivity(CarLifeHostActivity::class.java, intent)
        val activity = controller.create().get()

        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onStatus",
            ReflectionHelpers.ClassParameter.from(
                CarLifeStatus::class.java,
                CarLifeStatus.Running,
            ),
        )

        val progress = E01GocFirmwareManager.repairProgress(activity)
        assertEquals(E01GocRepairStage.COMPLETED, progress.stage)
        assertEquals("wireless-carlife-active", progress.detail)
        assertEquals(
            listOf(WirelessCarLifeDevice("AA:BB:CC:DD:EE:02", "Honor")),
            AirPlayPersistence.loadWirelessCarLifeDevices(activity),
        )
        controller.destroy()
    }

    @Test
    fun failedCarLifeReconnectReturnsToRepairWithTerminalFailure() {
        val application = RuntimeEnvironment.getApplication()
        installGkuiSystemApp(application)
        application.getSharedPreferences("e01_goc_firmware", Context.MODE_PRIVATE).edit()
            .putString("repair_protocol", E01GocRepairProtocol.CARLIFE.name)
            .putString("repair_stage", E01GocRepairStage.RECONNECTING.name)
            .putString("repair_bluetooth_address", "AA:BB:CC:DD:EE:02")
            .commit()
        val controller = Robolectric.buildActivity(
            CarLifeHostActivity::class.java,
            CarLifeHostActivity.wirelessDirectRepairIntent(
                context = application,
                bluetoothAddress = "AA:BB:CC:DD:EE:02",
                validation = false,
            ),
        )
        val activity = controller.create().get()

        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onStatus",
            ReflectionHelpers.ClassParameter.from(
                CarLifeStatus::class.java,
                CarLifeStatus.Failed(
                    CarLifeFailure(
                        CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT,
                        "post-install phone discovery timed out",
                    ),
                ),
            ),
        )

        val progress = E01GocFirmwareManager.repairProgress(activity)
        assertEquals(E01GocRepairStage.FAILED, progress.stage)
        assertEquals(E01GocRepairStage.RECONNECTING, progress.failedStage)
        assertEquals("post-install phone discovery timed out", progress.failure)
        assertEquals(
            E01GocRepairActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className,
        )
        assertTrue(activity.isFinishing)
        controller.destroy()
    }

    @Test
    fun wiredIntentCannotDisplaceWifiDirectRepairReconnect() {
        val application = RuntimeEnvironment.getApplication()
        installGkuiSystemApp(application)
        application.getSharedPreferences("e01_goc_firmware", Context.MODE_PRIVATE).edit()
            .putString("repair_protocol", E01GocRepairProtocol.CARLIFE.name)
            .putString("repair_stage", E01GocRepairStage.RECONNECTING.name)
            .putString("repair_bluetooth_address", "AA:BB:CC:DD:EE:02")
            .commit()
        val controller = Robolectric.buildActivity(
            CarLifeHostActivity::class.java,
            CarLifeHostActivity.wirelessDirectRepairIntent(
                context = application,
                bluetoothAddress = "AA:BB:CC:DD:EE:02",
                validation = false,
            ),
        )
        val activity = controller.create().get()

        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onNewIntent",
            ReflectionHelpers.ClassParameter.from(
                Intent::class.java,
                attachIntent(UsbProjectionDeviceClassifier.OPPO_VENDOR_ID, 0xff96),
            ),
        )

        assertEquals(
            E01GocRepairProtocol.CARLIFE.name,
            activity.intent.getStringExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL),
        )
        assertEquals(
            CarLifeTransport.WIFI_DIRECT,
            ReflectionHelpers.getField(activity, "transport"),
        )
        assertEquals(
            E01GocRepairStage.RECONNECTING,
            E01GocFirmwareManager.repairProgress(activity).stage,
        )
        controller.destroy()
    }

    @Test
    fun returningToRepairReusesExistingActivity() {
        val application = RuntimeEnvironment.getApplication()
        installGkuiSystemApp(application)
        val controller = Robolectric.buildActivity(
            CarLifeHostActivity::class.java,
            CarLifeHostActivity.wirelessDirectRepairIntent(
                context = application,
                bluetoothAddress = "AA:BB:CC:DD:EE:02",
                validation = true,
            ),
        )
        val activity = controller.create().get()

        ReflectionHelpers.callInstanceMethod<Unit>(activity, "showGocRepairAndFinish")

        val launched = shadowOf(activity).nextStartedActivity
        assertEquals(E01GocRepairActivity::class.java.name, launched.component?.className)
        assertTrue(launched.flags and Intent.FLAG_ACTIVITY_REORDER_TO_FRONT != 0)
        controller.destroy()
    }

    @Test
    fun disabledWirelessCarLifeLaunchFinishesWithoutStartingUsbFallback() {
        val application = RuntimeEnvironment.getApplication()
        installGkuiSystemApp(application)
        AirPlayPersistence.saveWirelessProjectionMode(
            application,
            WirelessProjectionMode.CARLIFE,
        )
        val activity = Robolectric.buildActivity(
            CarLifeHostActivity::class.java,
            CarLifeHostActivity.wirelessHotspotIntent(application),
        ).create().get()

        assertTrue(activity.isFinishing)
    }

    @Test
    fun globalCarPlayOnlyModeRejectsWirelessCarLifeLaunch() {
        val application = RuntimeEnvironment.getApplication()
        installGkuiSystemApp(application)
        AirPlayPersistence.saveProjectionProtocolMode(
            application,
            ProjectionProtocolMode.CARPLAY_ONLY,
        )
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessProjectionMode(
            application,
            WirelessProjectionMode.CARLIFE,
        )
        val activity = Robolectric.buildActivity(
            CarLifeHostActivity::class.java,
            CarLifeHostActivity.wirelessHotspotIntent(application),
        ).create().get()

        assertTrue(activity.isFinishing)
    }

    private fun attachIntent(vendorId: Int, productId: Int): Intent =
        attachIntent(usbDevice(vendorId, productId))

    private fun attachIntent(device: UsbDevice): Intent =
        Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            .putExtra(UsbManager.EXTRA_DEVICE, device)

    private fun usbDevice(vendorId: Int, productId: Int): UsbDevice =
        Shadow.newInstanceOf(UsbDevice::class.java).also { device ->
            ReflectionHelpers.setField(device, "mName", "test-usb")
            ReflectionHelpers.setField(device, "mVendorId", vendorId)
            ReflectionHelpers.setField(device, "mProductId", productId)
        }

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
        return findButtonOrNull(root, label) ?: error("Button not found: $label")
    }

    private fun findButtonOrNull(root: View, label: String): Button? {
        if (root is Button && root.text.toString() == label) return root
        if (root !is ViewGroup) return null
        for (index in 0 until root.childCount) {
            findButtonOrNull(root.getChildAt(index), label)?.let { return it }
        }
        return null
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
