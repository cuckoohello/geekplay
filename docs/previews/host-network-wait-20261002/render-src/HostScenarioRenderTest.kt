package com.shilapi.xcertplay

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.provider.Settings
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.network.WirelessBluetoothBackendType
import com.shilapi.xcertplay.network.WirelessBluetoothFailureKind
import com.shilapi.xcertplay.network.WirelessNetworkBlocker
import com.shilapi.xcertplay.orchestration.CarPlayStatus
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.io.File

/**
 * Production Host renders, loaded only by render.gradle.
 *
 * The Activity lifecycle and connection stack are not started. Each frame builds the production
 * view, owns a process-local request, and invokes the production status renderer.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HostScenarioRenderTest {
    private val output = File(requireNotNull(System.getProperty("geekplay.preview.output")))
    private val background = Color.rgb(15, 17, 18)

    private data class Scenario(
        val id: String,
        val status: CarPlayStatus? = null,
        val blocker: WirelessNetworkBlocker? = null,
        val hotspotMode: WirelessHotspotMode = WirelessHotspotMode.WIFI_P2P,
        val settingsUnavailable: Boolean = false,
        val permissionRequested: Boolean = false,
        val cleanup: Boolean = false,
        val gocRepair: Boolean = false,
        val wired: Boolean = false,
    )

    @Test
    @Config(sdk = [28], qualifiers = "zh-rCN-w1920dp-h720dp-land-mdpi")
    fun renderChineseProductionStates() {
        renderLanguage("zh-CN", AppLanguage.SIMPLIFIED_CHINESE)
    }

    @Test
    @Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
    fun renderEnglishProductionStates() {
        renderLanguage("en", AppLanguage.ENGLISH)
    }

    @After
    fun resetGlobalState() {
        val application = RuntimeEnvironment.getApplication()
        CarPlayBackgroundSession.cancel(application)
        ReflectionHelpers.setStaticField(CarPlayBackgroundSession::class.java, "cleaning", false)
        CarPlayBackgroundSession.disconnected(CarPlayBackgroundSession.suppressedDevices())
        removeGkuiSystemApp(application)
    }

    private fun renderLanguage(directory: String, language: AppLanguage) {
        val geometry = JSONArray()
        for (scenario in scenarios()) {
            val (activity, root) = newHost(language, scenario)
            applyScenario(activity, scenario)
            capture(directory, scenario.id, root, geometry)
            ReflectionHelpers.setStaticField(
                CarPlayBackgroundSession::class.java,
                "cleaning",
                false,
            )
            CarPlayBackgroundSession.cancel(RuntimeEnvironment.getApplication())
        }
        val destination = File(output, "$directory/geometry.json")
        requireNotNull(destination.parentFile).mkdirs()
        destination.writeText(geometry.toString(2))
    }

    private fun scenarios() = listOf(
        Scenario("01-network-preparing", status = CarPlayStatus.AttachingNetwork),
        Scenario("02-wifi-required", blocker = WirelessNetworkBlocker.WIFI_DISABLED),
        Scenario(
            "03-hotspot-required",
            blocker = WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE,
            hotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
        ),
        Scenario(
            "04-wifi-no-shortcut",
            blocker = WirelessNetworkBlocker.WIFI_DISABLED,
            settingsUnavailable = true,
        ),
        Scenario(
            "05-hotspot-no-shortcut",
            blocker = WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE,
            hotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            settingsUnavailable = true,
        ),
        Scenario("06-permission-required", blocker = WirelessNetworkBlocker.PERMISSION),
        Scenario(
            "07-permission-settings",
            blocker = WirelessNetworkBlocker.PERMISSION,
            permissionRequested = true,
        ),
        Scenario("08-config-incomplete", blocker = WirelessNetworkBlocker.CONFIGURATION),
        Scenario("09-mode-unsupported", blocker = WirelessNetworkBlocker.UNSUPPORTED),
        Scenario("10-cleanup-pending", cleanup = true),
        Scenario(
            "11-transient-failure",
            status = CarPlayStatus.Failed("temporary transport failure"),
        ),
        Scenario(
            "12-goc-repair",
            status = CarPlayStatus.Failed(
                "GOC transport failure",
                wirelessBackend = WirelessBluetoothBackendType.GOC,
                wirelessFailure = WirelessBluetoothFailureKind.TRANSPORT_CONNECT,
            ),
            gocRepair = true,
        ),
        Scenario("13-wired-waiting", status = CarPlayStatus.WaitingForIphone, wired = true),
        Scenario("14-authenticating", status = CarPlayStatus.Pairing),
        Scenario("15-starting-video", status = CarPlayStatus.RunningControl),
    )

    private fun newHost(
        language: AppLanguage,
        scenario: Scenario,
    ): Pair<CarPlayHostActivity, ViewGroup> {
        val application = RuntimeEnvironment.getApplication()
        CarPlayBackgroundSession.cancel(application)
        ReflectionHelpers.setStaticField(CarPlayBackgroundSession::class.java, "cleaning", false)
        installGkuiSystemApp(application)
        installSettingsHandlers()
        AirPlayPersistence.saveAppLanguage(application, language)
        AirPlayPersistence.saveWiredEnabled(application, true)
        AirPlayPersistence.saveWirelessEnabled(application, !scenario.wired)
        AirPlayPersistence.saveWirelessHotspotMode(application, scenario.hotspotMode)
        AirPlayPersistence.saveWirelessBluetoothAddress(application, "02:00:00:00:00:01")
        AirPlayPersistence.saveManualHotspotSsid(application, "GEELY-CARPLAY")
        AirPlayPersistence.saveManualHotspotPassphrase(application, "geekplay123")
        AirPlayPersistence.saveManualHotspotSecurity(application, ManualHotspotSecurity.WPA2)
        AirPlayPersistence.saveMediaMetricsEnabled(application, false)

        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        activity.setTheme(R.style.Theme_Xcertplay)
        assertEquals(1f, activity.resources.displayMetrics.density)
        val root =
            ReflectionHelpers.callInstanceMethod<ViewGroup>(activity, "buildContentView")
        walk(root).forEach { view ->
            if (view is TextureView) view.surfaceTextureListener = null
            if (view is Button) view.setOnClickListener(null)
        }
        val request = HostConnectionRequest(
            targetAddress = "02:00:00:00:00:01",
            launchMode = if (scenario.wired) CarPlayLaunchMode.WIRED else CarPlayLaunchMode.WIRELESS,
            hotspotMode = scenario.hotspotMode,
        )
        CarPlayBackgroundSession.claim(
            context = application,
            candidate = activity,
            initial = { request },
            onChanged = {},
            stop = { it() },
        )
        return activity to root
    }

    private fun applyScenario(activity: CarPlayHostActivity, scenario: Scenario) {
        val request = requireNotNull(CarPlayBackgroundSession.request)
        request.settingsUnavailable = scenario.settingsUnavailable
        request.permissionRequested = scenario.permissionRequested
        request.step = if (scenario.blocker in setOf(
                WirelessNetworkBlocker.WIFI_DISABLED,
                WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE,
            )) 1 else 0
        if (scenario.cleanup) {
            request.resumeAfterCleanup = true
            ReflectionHelpers.setStaticField(
                CarPlayBackgroundSession::class.java,
                "cleaning",
                true,
            )
        }
        if (scenario.gocRepair) {
            ReflectionHelpers.setField(activity, "gocSppFailureDetected", true)
        }
        if (scenario.blocker != null || scenario.cleanup) {
            request.blocker = scenario.blocker
            ReflectionHelpers.callInstanceMethod<Unit>(activity, "renderConnectionWait")
        } else {
            ReflectionHelpers.callInstanceMethod<Unit>(
                activity,
                "setConnectionStatus",
                ReflectionHelpers.ClassParameter.from(
                    CarPlayStatus::class.java,
                    requireNotNull(scenario.status),
                ),
            )
        }
    }

    private fun capture(
        language: String,
        id: String,
        root: ViewGroup,
        geometry: JSONArray,
    ) {
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, 1920, 720)
        val columns = ((root.getChildAt(root.childCount - 1) as ViewGroup).getChildAt(0) as ViewGroup)
        val left = columns.getChildAt(0) as ViewGroup
        val center = columns.getChildAt(1) as ViewGroup
        val right = columns.getChildAt(2) as ViewGroup
        val activity = requireNotNull(root.context as? CarPlayHostActivity)
        val retry = field<Button>(activity, "connectionRetryButton")
        val recommended = field<Button>(activity, "gocFirmwareButton")
        val backLabel = activity.getString(R.string.back_to_geekplay)
        val cancelLabel = activity.getString(R.string.host_cancel_connection)
        val retryLabel = activity.getString(R.string.retry_now)

        assertTrue("$language/$id: retry left the right column", retry.parent === right)
        assertTrue("$language/$id: recommended action left the center column", recommended.parent === center)
        assertEquals(
            listOf("GEELY"),
            visibleViews(left).filterIsInstance<TextView>().map { it.text.toString() }.toList(),
        )
        val rightButtons = visibleViews(right).filterIsInstance<Button>()
            .map { it.text.toString() }.toList()
        assertEquals(1, rightButtons.count { it == backLabel })
        assertTrue(rightButtons.all { it in setOf(backLabel, cancelLabel, retryLabel) })
        assertFalse(
            visibleViews(center).filterIsInstance<Button>()
                .any { it.text.toString() == retryLabel },
        )

        val textGeometry = JSONArray()
        val boundsByView = mutableListOf<Pair<String, Rect>>()
        for (textView in visibleViews(root).filterIsInstance<TextView>()) {
            val bounds = Rect()
            textView.getDrawingRect(bounds)
            root.offsetDescendantRectToMyCoords(textView, bounds)
            val text = textView.text.toString()
            assertTrue(
                "$language/$id: out of viewport: $text $bounds",
                Rect(0, 0, 1920, 720).contains(bounds),
            )
            val layout = requireNotNull(textView.layout)
            assertTrue(
                "$language/$id: vertical clipping: $text",
                layout.height <=
                    textView.height - textView.compoundPaddingTop - textView.compoundPaddingBottom,
            )
            for (line in 0 until layout.lineCount) {
                assertEquals("$language/$id: ellipsized: $text", 0, layout.getEllipsisCount(line))
                assertTrue(
                    "$language/$id: horizontal clipping: $text",
                    layout.getLineWidth(line) <=
                        textView.width - textView.compoundPaddingLeft -
                        textView.compoundPaddingRight + 1,
                )
            }
            boundsByView += text to bounds
            textGeometry.put(
                JSONObject()
                    .put("text", text)
                    .put("bounds", JSONArray(listOf(bounds.left, bounds.top, bounds.right, bounds.bottom)))
                    .put("lines", layout.lineCount)
                    .put("isButton", textView is Button)
                    .put("column", when {
                        isDescendant(textView, left) -> "left"
                        isDescendant(textView, center) -> "center"
                        else -> "right"
                    }),
            )
        }
        for (index in boundsByView.indices) {
            for (otherIndex in index + 1 until boundsByView.size) {
                val first = boundsByView[index]
                val second = boundsByView[otherIndex]
                assertFalse(
                    "$language/$id: text overlaps: ${first.first} / ${second.first}",
                    Rect.intersects(first.second, second.second),
                )
            }
        }

        val bitmap = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val image = File(output, "$language/images/$id.png")
        requireNotNull(image.parentFile).mkdirs()
        image.outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        assertEquals(background, bitmap.getPixel(1000, 0))
        bitmap.recycle()
        geometry.put(
            JSONObject()
                .put("id", id)
                .put("language", language)
                .put("kind", "production-state-render")
                .put("image", "$language/images/$id.png")
                .put("width", 1920)
                .put("height", 720)
                .put("text", textGeometry),
        )
    }

    private fun installSettingsHandlers() {
        val packageManager = RuntimeEnvironment.getApplication().packageManager
        val shadow = shadowOf(packageManager)
        listOf(
            Settings.ACTION_WIFI_SETTINGS,
            "android.settings.AP_SETTINGS",
            Settings.ACTION_WIRELESS_SETTINGS,
            Settings.ACTION_SETTINGS,
        ).forEachIndexed { index, action ->
            shadow.addResolveInfoForIntent(
                Intent(action),
                ResolveInfo().apply {
                    activityInfo = ActivityInfo().apply {
                        packageName = "android.settings"
                        name = "Settings$index"
                        exported = true
                        enabled = true
                    }
                },
            )
        }
    }

    private fun isDescendant(view: View, parent: ViewGroup): Boolean {
        var current: View? = view
        while (current != null) {
            if (current === parent) return true
            current = current.parent as? View
        }
        return false
    }

    private inline fun <reified T> field(activity: CarPlayHostActivity, name: String): T =
        ReflectionHelpers.getField(activity, name)

    private fun walk(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) yieldAll(walk(view.getChildAt(index)))
        }
    }

    private fun visibleViews(view: View): Sequence<View> = sequence {
        if (view.visibility != View.VISIBLE) return@sequence
        yield(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) yieldAll(visibleViews(view.getChildAt(index)))
        }
    }
}
