package com.geekplay

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.media.ProjectionMediaEvidence
import com.geekplay.platform.android.network.ProjectionNetworkEvidence
import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.ui.geekplay.geekPlayHostPalette
import com.geekplay.ui.host.HostConnectionCapability
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionStep
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostHeadUnitCheckView
import com.geekplay.ui.host.HostWiredConnectionSettings
import com.geekplay.ui.host.R as HostR
import com.geekplay.ui.host.showHostCheckDownload
import com.geekplay.vehicle.profiles.ShippedHeadUnitProfiles
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.net.Inet4Address
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23], application = Application::class)
class HeadUnitCheckReportTest {
    @Test
    fun localCheckDoesNotNeedAnActivePhoneOrSession() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val result = report(activity, HostConnectionUiState(), selected = CarLifeConnectionMethods.USB)
        assertTrue(result.screen.local)
        assertFalse(result.screen.connected)
        assertTrue(result.screen.secondary.rows.any { it.value == activity.getString(HostR.string.host_check_connect_phone) })
    }

    @Test
    fun anUnmatchedVehicleStillShowsBuildIdentityButNotAnAdaptationResult() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val raw = HeadUnitBuildIdentity("NewMaker", "NewBrand", "NewModel", "NewProduct", "NewDevice",
            "NewBrand/NewDevice/private-fingerprint-tail", "private-build-display", 23)
        val result = report(activity, HostConnectionUiState(), device = headUnitInformation(activity, raw, null))
        val fields = result.screen.details.map { it.value }
        assertTrue(fields.containsAll(listOf("android.standard", raw.manufacturer, raw.brand, raw.model, raw.product, raw.device, "newbrand")))
        assertFalse(fields.any { it.contains("private-") })
        assertTrue(result.screen.primary.rows.any { it.value == activity.getString(HostR.string.host_device_generic) })
    }

    @Test
    fun wideLocalCheckShowsTheVehicleProfileInTechnicalDetails() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val raw = HeadUnitBuildIdentity("alps", "NEUSOFT", "E01", "ge13", "GE13QJ",
            "NEUSOFT/ge13/GE13QJ:5.1/demo", "E01 demo", 22)
        val device = headUnitInformation(activity, raw, requireNotNull(ShippedHeadUnitProfiles.profileFor(raw)))
        val result = report(activity, HostConnectionUiState(), device = device)
        assertTrue(result.screen.primary.rows.any { it.value.contains("E01") })
        assertTrue(result.screen.details.any { it.value == "GE13QJ" })

        val page = HostHeadUnitCheckView(activity, geekPlayHostPalette(dark = true), result.screen,
            onBack = {}, onExport = {})
        activity.setContentView(page)
        val width = (1920 * activity.resources.displayMetrics.density).toInt()
        val height = (720 * activity.resources.displayMetrics.density).toInt()
        page.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        page.layout(0, 0, width, height)
        shadowOf(Looper.getMainLooper()).idle()
        val details = page.viewsWithText(activity.getString(HostR.string.host_check_details)).filterIsInstance<Button>().single()
        assertTrue(page.viewsWithText(activity.getString(HostR.string.host_check_export)).isNotEmpty())
        details.performClick()
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue(dialog.window!!.decorView.viewsWithText("GE13QJ").isNotEmpty())
        page.dismissDetails()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w576dp-h1024dp-port-300dpi")
    fun portraitCheckKeepsBothActionsOnTheSameRowWithAVisibleGap() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val screen = report(activity, HostConnectionUiState()).screen
        val page = HostHeadUnitCheckView(activity, geekPlayHostPalette(dark = true), screen,
            onBack = {}, onRefresh = {}, onConfigure = {})
        activity.setContentView(page)
        repeat(2) {
            page.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY))
            page.layout(0, 0, 1080, 1920)
            shadowOf(Looper.getMainLooper()).idle()
        }
        val refresh = page.viewsWithText("重新检查").filterIsInstance<Button>().single()
        val configure = page.viewsWithText("配置车机").filterIsInstance<Button>().single()
        assertEquals(refresh.parent, configure.parent)
        assertEquals(refresh.top, configure.top)
        assertEquals(1, refresh.lineCount)
        assertEquals(1, configure.lineCount)
        assertTrue(configure.left - refresh.right >= (activity.resources.displayMetrics.density * 12).toInt())
    }

    @Test
    @Config(qualifiers = "zh-rCN-w598dp-h360dp-land-xxhdpi")
    fun landscapeCheckUsesTwoPanelsWhenTheActualPhoneWindowCanFitThem() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val screen = report(activity, HostConnectionUiState()).screen
        val page = HostHeadUnitCheckView(activity, geekPlayHostPalette(dark = true), screen, onBack = {}, onExport = {})
        activity.setContentView(page)
        repeat(2) {
            page.measure(View.MeasureSpec.makeMeasureSpec(1793, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
            page.layout(0, 0, 1793, 1080)
            shadowOf(Looper.getMainLooper()).idle()
        }
        val left = page.viewsWithText(screen.primary.title).single().parent as View
        val right = page.viewsWithText(screen.secondary.title).single().parent as View
        assertEquals(left.top, right.top)
        assertTrue(left.right < right.left)
        assertTrue(page.viewsWithText(activity.getString(HostR.string.host_check_export)).isNotEmpty())
    }

    @Test
    fun phoneDownloadDialogShowsTheSameAddressInTheQrCodeAndAsText() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val address = "http://192.168.0.12:41234/a2b3c"
        val bitmap = qrBitmap(address)
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val decoded = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bitmap.width, bitmap.height, pixels))))
        assertEquals(address, decoded.text)
        val dialog = showHostCheckDownload(activity, geekPlayHostPalette(dark = true), bitmap, address) {}
        try {
            val visibleAddress = dialog.window!!.decorView.viewsWithText(address).filterIsInstance<TextView>().single()
            assertEquals(address, visibleAddress.text.toString())
            assertTrue(visibleAddress.isTextSelectable)
        } finally { dialog.dismiss() }
    }

    @Test
    fun carLifeAccessoryTimeoutUsesActualFailedMethodAndKnownEvidence() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val usb = CarLifeConnectionMethods.USB
        val result = report(activity, HostConnectionUiState(
            phase = HostConnectionPhase.FAILED,
            failedMethod = usb,
            status = "private device label and Wi-Fi password",
            detail = "private socket trace",
            capabilities = listOf(capability(usb, "CarLife", ConnectionMethodKind.USB)),
            problem = ProjectionProblem(usb.protocol, ProjectionProblemCategory.DEVICE, "device.cl-103", retryable = true),
        ), selected = CarPlayConnectionMethods.WIRELESS, accessory = HeadUnitUsbAccessoryFailure.SWITCH_TIMEOUT)

        assertTrue(result.screen.subtitle.contains("CarLife"))
        assertTrue(result.screen.primary.rows.any { it.label == "CarLife handshake" && it.value == "Not started" })
        assertTrue(result.screen.primary.rows.any { it.label == "USB device permission" && it.value == "Granted" })
        assertFalse(result.screen.showConnectionSettings)
        assertTrue(result.screen.details.any { it.value == "device.cl-103" })
        assertFalse(result.screen.toString().contains("private"))
    }

    @Test
    fun carPlayNetworkFailureDoesNotFabricateRadioMeasurements() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val wireless = CarPlayConnectionMethods.WIRELESS
        val address = InetAddress.getByName("192.168.0.12") as Inet4Address
        val result = report(activity, HostConnectionUiState(
            phase = HostConnectionPhase.FAILED,
            failedMethod = wireless,
            step = HostConnectionStep.NETWORK,
            capabilities = listOf(capability(wireless, "CarPlay", ConnectionMethodKind.WIRELESS)),
            problem = ProjectionProblem(wireless.protocol, ProjectionProblemCategory.NETWORK, "network.setup", retryable = true),
        ), network = ProjectionNetworkEvidence(null, null, address, false))

        assertTrue(result.screen.showConnectionSettings)
        assertTrue(result.screen.primary.rows.any { it.value == activity.getString(HostR.string.host_check_unknown_frequency) })
        assertTrue(result.screen.details.any { it.value == "IPv4" })
        assertFalse(result.screen.toString().contains("192.168.0.12"))
    }

    @Test
    fun measuredZeroIsNotConfusedWithAnUnobservedCounterForEitherProtocol() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        for (method in listOf(CarPlayConnectionMethods.USB, CarLifeConnectionMethods.USB)) {
            val connected = HostConnectionUiState(phase = HostConnectionPhase.CONNECTED, activeMethod = method)
            val unobserved = report(activity, connected, media = ProjectionMediaEvidence())
            val zero = report(activity, connected, media = ProjectionMediaEvidence(mediaUnderruns = 0))
            assertTrue(unobserved.screen.connected)
            val label = activity.getString(HostR.string.host_check_media_underruns)
            assertEquals(activity.getString(HostR.string.host_check_not_sampled),
                unobserved.screen.secondary.rows.single { it.label == label }.value)
            assertEquals(activity.getString(HostR.string.host_check_underrun_value, 0),
                zero.screen.secondary.rows.single { it.label == label }.value)
        }
    }

    @Test
    fun smoothnessOptimizationAppearsInVideoAndAudioOnlyForAReadySession() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val connected = HostConnectionUiState(phase = HostConnectionPhase.CONNECTED, activeMethod = CarPlayConnectionMethods.WIRELESS)
        val connecting = report(activity, connected.copy(phase = HostConnectionPhase.CONNECTING), canOptimizeSmoothness = true).screen
        var requests = 0
        val page = HostHeadUnitCheckView(activity, geekPlayHostPalette(dark = true), connecting,
            onBack = {}, onOptimizeSmoothness = { requests++ })
        activity.setContentView(page)
        val label = activity.getString(HostR.string.host_optimize_video_smoothness)
        assertTrue(page.viewsWithText(label).isEmpty())

        page.render(report(activity, connected, canOptimizeSmoothness = true).screen)
        val button = page.viewsWithText(label).filterIsInstance<Button>().single()
        assertTrue((button.parent as View).viewsWithText(activity.getString(HostR.string.host_check_video_audio)).isNotEmpty())
        button.performClick()
        assertEquals(1, requests)

        page.render(report(activity, connected.copy(activeMethod = CarLifeConnectionMethods.USB)).screen)
        assertTrue(page.viewsWithText(label).isEmpty())
    }

    @Test
    fun groupPreparationTimeoutIsNotReportedAsPhoneJoinFailure() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        for (method in listOf(CarPlayConnectionMethods.WIRELESS, CarLifeConnectionMethods.WIFI_DIRECT)) {
            val result = headUnitCheckReport(activity, "test", null, method, HostConnectionUiState(
                phase = HostConnectionPhase.FAILED,
                failedMethod = method,
                capabilities = listOf(capability(method, method.protocol.value, ConnectionMethodKind.WIRELESS)),
                problem = ProjectionProblem(method.protocol, ProjectionProblemCategory.NETWORK, "network.prepare-timeout", retryable = true),
            ), null, networkMode = WirelessHotspotMode.WIFI_P2P, media = null, wirelessPermissionsGranted = true,
                mixingSupported = false, mixing = null)
            assertEquals(activity.getString(HostR.string.host_check_direct_prepare_failed), result.screen.primary.title)
            assertTrue(result.screen.primary.rows.any {
                it.label == activity.getString(HostR.string.host_check_phone_join) && it.value == activity.getString(HostR.string.host_check_not_started)
            })
        }
    }

    private fun report(
        activity: Activity,
        connection: HostConnectionUiState,
        selected: ConnectionMethodKey? = null,
        accessory: HeadUnitUsbAccessoryFailure? = null,
        media: ProjectionMediaEvidence? = null,
        network: ProjectionNetworkEvidence? = null,
        device: HeadUnitInformation? = null,
        canOptimizeSmoothness: Boolean = false,
    ) = headUnitCheckReport(activity, "0.9.3", device, selected, connection, network,
        networkMode = WirelessHotspotMode.WIFI_P2P.takeIf { network != null }, accessoryFailure = accessory,
        media = media, wirelessPermissionsGranted = null, mixingSupported = false, mixing = null,
        canOptimizeSmoothness = canOptimizeSmoothness)

    private fun View.viewsWithText(text: String): List<View> = arrayListOf<View>().apply {
        findViewsWithText(this, text, View.FIND_VIEWS_WITH_TEXT)
    }

    private fun capability(method: ConnectionMethodKey, protocol: String, kind: ConnectionMethodKind) = HostConnectionCapability(
        kind = kind, available = true, methodKey = method,
        initiation = if (kind == ConnectionMethodKind.USB) ConnectionInitiation.USB_ATTACH else ConnectionInitiation.SELECT_DEVICE,
        protocolDisplayName = protocol, methodDisplayName = kind.name, connectionDisplayName = "${kind.name} $protocol",
        wiredSettings = if (kind == ConnectionMethodKind.USB) HostWiredConnectionSettings("USB", "Plug in the phone") else null,
        connectionHelp = "Connect the phone",
    )
}
