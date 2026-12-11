package com.geekplay.ui.host

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Looper
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.TextView
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.RequiredUserAction
import com.geekplay.ui.geekplay.GeekPlayHostUi
import com.geekplay.ui.geekplay.GeekPlayWaitingUi
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class HostAdaptiveViewportMatrixTest {
    private data class Viewport(
        val label: String,
        val widthPixels: Int,
        val heightPixels: Int,
        val densityDpi: Int,
        val style: HostHomeStyle,
    )

    private val headUnitSpecs = listOf(
        Viewport("720x1280@160", 720, 1280, 160, HostHomeStyle.VEHICLE),
        Viewport("960x1280@160", 960, 1280, 160, HostHomeStyle.VEHICLE),
        Viewport("960x1280@240", 960, 1280, 240, HostHomeStyle.VEHICLE),
        Viewport("1080x1920@160", 1080, 1920, 160, HostHomeStyle.VEHICLE),
        Viewport("1080x1920@240", 1080, 1920, 240, HostHomeStyle.VEHICLE),
        Viewport("1080x1920@320", 1080, 1920, 320, HostHomeStyle.VEHICLE),
        Viewport("1080x2400@240", 1080, 2400, 240, HostHomeStyle.VEHICLE),
        Viewport("1280x720@160", 1280, 720, 160, HostHomeStyle.VEHICLE),
        Viewport("1728x1888@240", 1728, 1888, 240, HostHomeStyle.VEHICLE),
        Viewport("1920x720@160", 1920, 720, 160, HostHomeStyle.VEHICLE),
        Viewport("1920x1080@160", 1920, 1080, 160, HostHomeStyle.VEHICLE),
        Viewport("1920x1080@200", 1920, 1080, 200, HostHomeStyle.VEHICLE),
        Viewport("1920x1080@240", 1920, 1080, 240, HostHomeStyle.VEHICLE),
        Viewport("2400x1200@240", 2400, 1200, 240, HostHomeStyle.VEHICLE),
        Viewport("2560x1440@240", 2560, 1440, 240, HostHomeStyle.VEHICLE),
        Viewport("2880x1620@320", 2880, 1620, 320, HostHomeStyle.VEHICLE),
        Viewport("3072x1920@320", 3072, 1920, 320, HostHomeStyle.VEHICLE),
    )

    private val phoneSpecs = listOf(
        Viewport("720x1280@320", 720, 1280, 320, HostHomeStyle.HANDHELD),
        Viewport("720x1600@320", 720, 1600, 320, HostHomeStyle.HANDHELD),
        Viewport("1080x1920@480", 1080, 1920, 480, HostHomeStyle.HANDHELD),
        Viewport("1080x2400@420", 1080, 2400, 420, HostHomeStyle.HANDHELD),
        Viewport("1080x2400@480", 1080, 2400, 480, HostHomeStyle.HANDHELD),
        Viewport("1220x2712@480", 1220, 2712, 480, HostHomeStyle.HANDHELD),
        Viewport("1260x2800@480", 1260, 2800, 480, HostHomeStyle.HANDHELD),
        Viewport("1440x3200@560", 1440, 3200, 560, HostHomeStyle.HANDHELD),
    )

    private val phoneRotations = phoneSpecs.flatMap { spec ->
        listOf(
            spec,
            spec.copy(
                label = "${spec.label} landscape",
                widthPixels = spec.heightPixels,
                heightPixels = spec.widthPixels,
            ),
        )
    }

    private val allViewports = headUnitSpecs + phoneRotations
    private val carPlay = ProtocolId("carplay")
    private val carLife = ProtocolId("carlife")
    private val wireless = ConnectionMethodKey(carPlay, ConnectionMethodId("bluetooth-bootstrap"))
    private val usb = ConnectionMethodKey(carPlay, ConnectionMethodId("usb"))

    @Test
    fun homeAndConnectionScreensFitEveryHeadUnitAndPhoneViewport() {
        allViewports.forEach { viewport ->
            val context = context(viewport)
            val home = GeekPlayWaitingUi(
                context = context,
                homeStyle = viewport.style,
                onOpenSettings = {},
                onConnectionCommand = {},
            )
            try {
                renderHome(home, viewport, HostConnectionPhase.IDLE)
                assertHome(viewport, home.view)

                renderHome(home, viewport, HostConnectionPhase.CONNECTING)
                assertConnection(viewport, home.view, HostConnectionPhase.CONNECTING)

                renderHome(home, viewport, HostConnectionPhase.FAILED)
                assertConnection(viewport, home.view, HostConnectionPhase.FAILED)

                renderHome(home, viewport, HostConnectionPhase.FAILED, repairing = true)
                assertRepair(viewport, home.view)

                renderHome(home, viewport, HostConnectionPhase.CONNECTED, connectedStatus = true)
                assertConnection(viewport, home.view, HostConnectionPhase.CONNECTED)
            } finally {
                home.close()
            }
        }
    }

    @Test
    fun settingsScreensFitEveryHeadUnitAndPhoneViewport() {
        allViewports.forEach { viewport ->
            val context = context(viewport)
            val settings = GeekPlayHostUi.createSettingsView(
                context = context,
                initialState = settingsState(context),
                commands = HostCommandCallbacks({}, {}, {}, {}, {}),
            )
            try {
                settings.view.layoutAt(viewport.widthPixels, viewport.heightPixels)
                assertSettingsChrome(viewport, settings.view)
                listOf("CONNECTION", "DRIVING", "DISPLAY", "SOUND", "SYSTEM").forEach { category ->
                    val item = requireNotNull(settings.view.findViewWithTag<View>(category)) {
                        "${viewport.label}: missing settings category $category"
                    }
                    item.performClick()
                    settings.view.layoutAt(viewport.widthPixels, viewport.heightPixels)
                    shadowOf(Looper.getMainLooper()).idle()
                    settings.view.layoutAt(viewport.widthPixels, viewport.heightPixels)
                    assertSettingsWorkspace(viewport, category, settings.view)
                }
            } finally {
                settings.close()
            }
        }
    }

    @Test
    fun headUnitCheckAndSetupScreensFitEveryHeadUnitAndPhoneViewport() {
        allViewports.forEach { viewport ->
            val context = context(viewport)
            val palette = com.geekplay.ui.geekplay.geekPlayHostPalette(dark = false)
            val check = HostHeadUnitCheckView(
                context = context,
                palette = palette,
                state = checkState(),
                onBack = {},
                onRefresh = {},
                onExport = {},
                onConfigure = {},
            )
            check.layoutAt(viewport.widthPixels, viewport.heightPixels)
            assertRoot(viewport, check)
            assertNoHorizontalOverflow(viewport, check, check)
            check.visibleTexts().forEach { text -> assertReadable(viewport, text) }
            check.visibleButtons().forEach { button -> assertTouchTarget(viewport, button, check) }
            val back = check.descendants().firstOrNull {
                it.contentDescription?.toString() == context.getString(R.string.host_check_back)
            }
            assertNotNull("${viewport.label}: check back is missing", back)
            assertTrue(
                "${viewport.label}: check back touch target ${back!!.width}x${back.height}",
                back.width >= check.dp(44) && back.height >= check.dp(44),
            )
            check.dismissDetails()

            val setup = HostHeadUnitSetupView(context, palette)
            setup.show(
                title = "配对手机",
                subtitle = "检查当前配置",
                backLabel = "返回",
                onBack = {},
                footer = "配置完成后返回首页。",
                actions = listOf(HeadUnitSetupAction("完成", primary = true, run = {})),
            ) {
                title("设备")
                reading("状态", "正常")
            }
            setup.layoutAt(viewport.widthPixels, viewport.heightPixels)
            assertRoot(viewport, setup)
            assertNoHorizontalOverflow(viewport, setup, setup)
            setup.visibleTexts().forEach { text -> assertReadable(viewport, text) }
            val setupActions = setup.visibleButtons()
            assertTrue("${viewport.label}: setup action is missing", setupActions.isNotEmpty())
            setupActions.forEach { button -> assertTouchTarget(viewport, button, setup) }
        }
    }

    private fun renderHome(
        home: GeekPlayWaitingUi,
        viewport: Viewport,
        phase: HostConnectionPhase,
        repairing: Boolean = false,
        connectedStatus: Boolean = false,
    ) {
        home.render(homeState(phase, repairing, connectedStatus))
        home.view.layoutAt(viewport.widthPixels, viewport.heightPixels)
        shadowOf(Looper.getMainLooper()).idle()
        home.view.layoutAt(viewport.widthPixels, viewport.heightPixels)
    }

    private fun assertHome(viewport: Viewport, root: View) {
        assertRoot(viewport, root)
        val wirelessCard = requireNotNull(root.findViewWithTag<View>(HOST_WIRELESS_PATH_CARD_TAG))
        val wiredCard = requireNotNull(root.findViewWithTag<View>(HOST_WIRED_PATH_CARD_TAG))
        val wirelessBounds = wirelessCard.boundsIn(root)
        val wiredBounds = wiredCard.boundsIn(root)
        assertTrue("${viewport.label}: wireless card has no width", wirelessBounds.width() > 0)
        assertTrue("${viewport.label}: wired card has no width", wiredBounds.width() > 0)
        val sideBySide = wirelessBounds.top == wiredBounds.top && wirelessBounds.bottom == wiredBounds.bottom
        val stacked = wirelessBounds.bottom <= wiredBounds.top
        assertTrue("${viewport.label}: connection cards overlap", sideBySide || stacked)
        if (sideBySide) {
            assertEquals("${viewport.label}: paired cards differ in height", wirelessBounds.height(), wiredBounds.height())
        }
        listOf(wirelessCard, wiredCard).forEach { card ->
            assertContentsWithin(viewport, card, card.boundsIn(root), "connection card")
            card.visibleTexts().forEach { text -> assertReadable(viewport, text) }
        }
        val actions = root.visibleButtons()
        assertTrue("${viewport.label}: no home action", actions.isNotEmpty())
        actions.forEach { action ->
            assertTouchTarget(viewport, action, root)
        }
        val selector = root.findViewWithTag<View>(HOST_PROTOCOL_SELECTOR_TAG)
            ?: root.findViewWithTag<View>(HOST_PROTOCOL_DROPDOWN_TAG)
        assertNotNull("${viewport.label}: protocol selector is missing", selector)
        assertTrue("${viewport.label}: protocol selector is outside the window", root.bounds().contains(selector!!.boundsIn(root)))
    }

    private fun assertConnection(viewport: Viewport, root: View, phase: HostConnectionPhase) {
        assertRoot(viewport, root)
        val title = root.visibleTexts().firstOrNull { it.text.toString().contains("iPhone") }
        assertNotNull("${viewport.label}: connection title is missing", title)
        assertReadable(viewport, title!!)
        val actionLabels = when (phase) {
            HostConnectionPhase.CONNECTING -> listOf(
                root.context.getString(R.string.host_ui_cancel_connection),
            )
            else -> listOf(
                root.context.getString(R.string.host_ui_repair_controller),
                root.context.getString(R.string.host_ui_retry_connection),
                root.context.getString(R.string.host_settings_disconnect),
            )
        }
        val cancel = root.visibleButtons().firstOrNull { it.text.toString() in actionLabels }
        assertNotNull(
            "${viewport.label}: connection action is missing; buttons=${root.visibleButtons().map { it.text }}; " +
                "texts=${root.visibleTexts().map { it.text }}",
            cancel,
        )
        assertTouchTarget(viewport, cancel!!, root)
        assertTrue(
            "${viewport.label}: connection action is below the window",
            cancel.boundsIn(root).bottom <= root.height + 1,
        )
        if (phase == HostConnectionPhase.CONNECTING) {
            val stage = root.visibleTexts().firstOrNull {
                it.text.toString().contains(root.context.getString(R.string.host_ui_step_network))
            }
            assertNotNull("${viewport.label}: connection stage is missing", stage)
            assertReadable(viewport, stage!!)
        }
    }

    private fun assertRepair(viewport: Viewport, root: View) {
        assertRoot(viewport, root)
        val repair = root.visibleTexts().firstOrNull { it.text == "等待手机重新连接" }
        assertNotNull("${viewport.label}: repair stage is missing", repair)
        assertReadable(viewport, repair!!)
        val step = root.visibleTexts().firstOrNull { it.text == "校验" || it.text.toString().startsWith("1/6") }
        assertNotNull("${viewport.label}: repair ladder is missing", step)
        assertReadable(viewport, step!!)
        val disconnect = root.visibleButtons().firstOrNull {
            it.text.toString() == root.context.getString(R.string.host_settings_disconnect)
        }
        assertNotNull("${viewport.label}: repair action is missing", disconnect)
        assertTouchTarget(viewport, disconnect!!, root)
        assertTrue("${viewport.label}: repair action is below the window", disconnect.boundsIn(root).bottom <= root.height + 1)
    }

    private fun assertSettingsChrome(viewport: Viewport, root: View) {
        assertRoot(viewport, root)
        val back = requireNotNull(root.findViewById<View>(R.id.host_settings_back))
        val backBounds = back.boundsIn(root)
        assertTrue("${viewport.label}: settings back is outside the window", root.bounds().contains(backBounds))
        assertTrue("${viewport.label}: settings back touch target", back.width >= root.dp(44) && back.height >= root.dp(44))
        assertTrue("${viewport.label}: settings navigation is missing", root.findViewWithTag<View>("CONNECTION") != null)
    }

    private fun assertSettingsWorkspace(viewport: Viewport, category: String, root: View) {
        val workspace = requireNotNull(root.findViewById<View>(R.id.host_settings_workspace)) {
            "${viewport.label}: settings workspace is missing"
        }
        assertTrue("${viewport.label}: $category workspace is not measured", workspace.measuredWidth > 0 && workspace.measuredHeight > 0)
        val visible = workspace.visibleTexts()
        assertTrue("${viewport.label}: $category has no visible text", visible.isNotEmpty())
        visible.forEach { text ->
            assertReadable(viewport, text)
            assertNoHorizontalOverflow(viewport, text, root)
        }
        val selected = requireNotNull(root.findViewWithTag<View>(category))
        assertTrue("${viewport.label}: $category is not selected", selected.isSelected)
        assertNoHorizontalOverflow(viewport, workspace, root)
    }

    private fun assertRoot(viewport: Viewport, root: View) {
        assertEquals("${viewport.label}: root width", viewport.widthPixels, root.width)
        assertEquals("${viewport.label}: root height", viewport.heightPixels, root.height)
        assertNoHorizontalOverflow(viewport, root, root)
    }

    private fun assertContentsWithin(viewport: Viewport, container: View, bounds: Rect, label: String) {
        container.descendants().filter { it.visibility == View.VISIBLE }.forEach { child ->
            val childBounds = child.boundsIn(container)
            assertTrue(
                "${viewport.label}: $label ${child.javaClass.simpleName} is outside its container: $childBounds",
                childBounds.left >= -1 && childBounds.right <= container.width + 1 &&
                    childBounds.top >= -1 && childBounds.bottom <= container.height + 1,
            )
        }
        assertTrue("${viewport.label}: $label is outside the window", bounds.left >= -1 && bounds.right <= viewport.widthPixels + 1)
    }

    private fun assertNoHorizontalOverflow(viewport: Viewport, view: View, root: View) {
        if (view.visibility != View.VISIBLE || view.width <= 0 || isInsideHorizontalScroll(view, root)) return
        val bounds = view.boundsIn(root)
        assertTrue(
            "${viewport.label}: ${view.javaClass.simpleName} overflows horizontally: $bounds",
            bounds.left >= -1 && bounds.right <= viewport.widthPixels + 1,
        )
    }

    private fun isInsideHorizontalScroll(view: View, root: View): Boolean {
        var parent = view.parent
        while (parent is View && parent !== root) {
            if (parent is HorizontalScrollView) return true
            parent = parent.parent
        }
        return false
    }

    private fun assertReadable(viewport: Viewport, text: TextView) {
        val layout = requireNotNull(text.layout) { "${viewport.label}: '${text.text}' was not laid out" }
        assertTrue("${viewport.label}: '${text.text}' has no lines", layout.lineCount > 0)
        for (line in 0 until layout.lineCount) {
            assertEquals("${viewport.label}: '${text.text}' is ellipsized", 0, layout.getEllipsisCount(line))
        }
    }

    private fun assertTouchTarget(viewport: Viewport, button: Button, root: View) {
        val bounds = button.boundsIn(root)
        assertTrue("${viewport.label}: '${button.text}' is horizontally outside the window: $bounds", bounds.left >= -1 && bounds.right <= root.width + 1)
        assertTrue("${viewport.label}: '${button.text}' touch target is ${button.width}x${button.height}", button.width >= root.dp(44) && button.height >= root.dp(44))
    }

    private fun homeState(
        phase: HostConnectionPhase,
        repairing: Boolean,
        connectedStatus: Boolean,
    ): HostUiState {
        val method = if (phase == HostConnectionPhase.IDLE) null else wireless
        return HostUiState(
            settingsOpen = false,
            safeAreaEditorOpen = false,
            debugLogsEnabled = false,
            projection = testProjectionSettings(),
            connection = HostConnectionUiState(
                phase = phase,
                activeMethod = method,
                failedMethod = method,
                status = if (phase == HostConnectionPhase.CONNECTING) "正在连接 iPhone" else "CarPlay 连接失败",
                detail = "请保持 iPhone 解锁并按手机提示操作。",
                retryAvailable = phase == HostConnectionPhase.FAILED,
                problem = if (phase == HostConnectionPhase.FAILED) ProjectionProblem(
                    protocolId = carPlay,
                    category = ProjectionProblemCategory.PLATFORM,
                    diagnosticCode = "protocol.iap2-ready",
                    requiredAction = RequiredUserAction.REPAIR_PROJECTION_CONTROLLER,
                    retryable = true,
                ) else null,
                capabilities = capabilities(),
                connectEnabled = phase == HostConnectionPhase.IDLE,
                disconnectEnabled = phase != HostConnectionPhase.IDLE,
                returnToProjectionEnabled = connectedStatus,
                step = if (phase == HostConnectionPhase.CONNECTING) HostConnectionStep.NETWORK else null,
                discovery = HostConnectionDiscoveryUiState(
                    candidates = listOf(HostWirelessProjectionCandidate("phone", "iPhone", "已配对", wireless)),
                ),
                repair = if (repairing) HostRepairProgressUiState(
                    stageCode = "waiting-phone",
                    stageLabel = "等待手机重新连接",
                    stepIndex = -1,
                ) else null,
            ),
            connectionStatusOpen = connectedStatus,
        )
    }

    private fun settingsState(context: Context): HostSettingsUiState = HostSettingsUiState(
        productIdentity = com.geekplay.configuration.ProductIdentity("GeekPlay", "geekplay"),
        draft = testProductSettings(),
        availableHotspotModes = listOf(
            com.geekplay.configuration.WirelessHotspotMode.WIFI_P2P,
            com.geekplay.configuration.WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
        ),
        hotspotSummary = "Stopped",
        manualHotspotError = null,
        appVersionName = "test",
        canExitApplication = true,
        connection = HostConnectionUiState(capabilities = capabilities()),
    )

    private fun checkState(): HostHeadUnitCheckUiState = HostHeadUnitCheckUiState(
        subtitle = "检查结果",
        primary = HostHeadUnitCheckPanel(
            title = "连接",
            note = "当前连接正常",
            rows = listOf(HostDiagnosticRow("状态", "正常")),
        ),
        secondary = HostHeadUnitCheckPanel(
            title = "显示",
            note = "显示输出正常",
            rows = listOf(HostDiagnosticRow("分辨率", "1920×720")),
        ),
        footer = "如需反馈，请导出脱敏日志。",
        details = listOf(HostDiagnosticRow("诊断", "无异常")),
        local = true,
        connected = true,
        showConnectionSettings = true,
        showSmoothnessOptimization = true,
    )

    private fun capabilities(): List<HostConnectionCapability> = listOf(
        testHostConnectionCapability(
            protocol = carPlay,
            kind = ConnectionMethodKind.WIRELESS,
            available = true,
            methodKey = wireless,
            initiation = ConnectionInitiation.SELECT_DEVICE,
            protocolDisplayName = "CarPlay",
            connectionDisplayName = "Wireless CarPlay",
        ),
        testHostConnectionCapability(
            protocol = carPlay,
            kind = ConnectionMethodKind.USB,
            available = true,
            methodKey = usb,
            initiation = ConnectionInitiation.USB_ATTACH,
            protocolDisplayName = "CarPlay",
            connectionDisplayName = "Wired CarPlay",
            wiredSettingsTitle = "CarPlay 有线连接",
            wiredSettingsDescription = "USB 接入受支持的手机时，自动启动 CarPlay。",
        ),
        testHostConnectionCapability(
            protocol = carLife,
            kind = ConnectionMethodKind.WIRELESS,
            available = true,
            methodKey = ConnectionMethodKey(carLife, ConnectionMethodId("wifi-direct")),
            protocolDisplayName = "CarLife",
            connectionDisplayName = "Wireless CarLife",
        ),
        testHostConnectionCapability(
            protocol = carLife,
            kind = ConnectionMethodKind.USB,
            available = true,
            methodKey = ConnectionMethodKey(carLife, ConnectionMethodId("usb")),
            protocolDisplayName = "CarLife",
            connectionDisplayName = "Wired CarLife",
        ),
    )

    private fun context(viewport: Viewport): Context {
        val app = RuntimeEnvironment.getApplication()
        val configuration = Configuration(app.resources.configuration).apply {
            densityDpi = viewport.densityDpi
            fontScale = 1f
            screenWidthDp = viewport.widthPixels * DisplayMetrics.DENSITY_DEFAULT / viewport.densityDpi
            screenHeightDp = viewport.heightPixels * DisplayMetrics.DENSITY_DEFAULT / viewport.densityDpi
            smallestScreenWidthDp = minOf(screenWidthDp, screenHeightDp)
            orientation = if (viewport.widthPixels > viewport.heightPixels) {
                Configuration.ORIENTATION_LANDSCAPE
            } else {
                Configuration.ORIENTATION_PORTRAIT
            }
            setLocale(Locale.SIMPLIFIED_CHINESE)
        }
        return app.createConfigurationContext(configuration).also { sized ->
            sized.resources.displayMetrics.widthPixels = viewport.widthPixels
            sized.resources.displayMetrics.heightPixels = viewport.heightPixels
        }
    }

    private fun View.layoutAt(width: Int, height: Int) {
        repeat(2) {
            measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            layout(0, 0, width, height)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun View.visibleTexts(): List<TextView> = descendants()
        .filterIsInstance<TextView>()
        .filter { it.text.isNotBlank() && it.effectivelyVisible() }
        .toList()

    private fun View.visibleButtons(): List<Button> = descendants()
        .filterIsInstance<Button>()
        .filter { it.effectivelyVisible() && it.width > 0 && it.height > 0 }
        .toList()

    private fun View.effectivelyVisible(): Boolean =
        visibility == View.VISIBLE && ((parent as? View)?.effectivelyVisible() ?: true)

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
        }
    }

    private fun View.boundsIn(root: View): Rect = Rect(0, 0, width, height).also {
        (root as ViewGroup).offsetDescendantRectToMyCoords(this, it)
    }

    private fun View.bounds(): Rect = Rect(0, 0, width, height)
    private fun View.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
