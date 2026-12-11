package com.geekplay.ui.host

import android.content.Context
import com.geekplay.ui.geekplay.geekPlayHostPalette
import com.geekplay.ui.geekplay.GeekPlayHostUiShell
import com.geekplay.ui.geekplay.GeekPlayHostUi
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.util.DisplayMetrics
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.core.widget.TextViewCompat
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsChange
import com.geekplay.projection.ProtocolSettingsKey
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.projection.ProtocolSettingsValue
import com.geekplay.ui.geekplay.GeekPlayWaitingUi
import com.geekplay.ui.geekplay.HostSettingsScrollSnapshot
import com.geekplay.ui.geekplay.HostSettingsScrollState
import com.geekplay.ui.geekplay.horizontalScrollToReveal
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.HeadUnitOrientation
import com.geekplay.vehicle.profiles.ShippedHeadUnitProfiles
import java.util.Locale
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class HostSettingsViewContractTest {
    @Test
    fun e01AudioChannelValuesFitOneLineWithoutStealingTheSelectButtonSpace() {
        val profile = LayoutCase(1920, 720, DisplayMetrics.DENSITY_DEFAULT, LinearLayout.VERTICAL, 160, true)
        for (locale in listOf(Locale.SIMPLIFIED_CHINESE, Locale.US)) {
            val base = sizedContext(profile)
            val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
            val viewContext = base.createConfigurationContext(config)
            val initial = state().let { initial -> initial.copy(draft = initial.draft.copy(audio = initial.draft.audio.copy(
                outputs = com.geekplay.vehicle.audio.AudioOutputSettings(3, com.geekplay.vehicle.audio.AudioOutputRoute(3, true))))) }
            val (settings, _) = createSettingsView(viewContext, initial)
            try {
                settings.view.layoutAt(1920, 720)
                shadowOf(Looper.getMainLooper()).idle()
                settings.restoreNavigationDestination("SOUND#audio-output")
                settings.view.layoutAt(1920, 720)
                settings.view.layoutAt(1920, 720)
                val defaultLabel = viewContext.getString(R.string.host_audio_channel_system_default)
                val values = settings.view.descendants().filterIsInstance<TextView>()
                    .filter { it.text.toString() == defaultLabel && it.effectivelyVisible() }.toList()
                assertEquals(2, values.size)
                values.forEach { value ->
                    assertEquals("$locale: $defaultLabel must fit on one line", 1, value.lineCount)
                    assertTrue(value.width - value.compoundPaddingLeft - value.compoundPaddingRight >=
                        kotlin.math.ceil(value.paint.measureText(defaultLabel)).toInt())
                }
                val chooseLabel = viewContext.getString(R.string.host_audio_channel_choose)
                val buttons = settings.view.descendants().filterIsInstance<Button>()
                    .filter { it.text.toString() == chooseLabel && it.effectivelyVisible() }.toList()
                assertEquals(4, buttons.size)
                assertEquals(1, buttons.map { it.rightIn(settings.view) }.distinct().size)
                assertWorkspaceWithinHorizontalBounds(settings.view, "E01 audio channels $locale")
            } finally { settings.close() }
        }
    }

    @Test
    @Config(sdk = [23, 28])
    fun protocolDeviceListsAreSeparateAndForgettingKeepsTheWorkspaceStable() {
        val profile = LayoutCase(1920, 720, DisplayMetrics.DENSITY_DEFAULT, LinearLayout.VERTICAL, 160, true)
        val viewContext = sizedContext(profile)
        val carplay = ProtocolId("carplay")
        val carlife = ProtocolId("carlife")
        val iphone = com.geekplay.configuration.WirelessAutoConnectDevice("AA:BB:CC:DD:EE:01", "My iPhone", wirelessMethod(carplay))
        val androidPhone = com.geekplay.configuration.WirelessAutoConnectDevice("AA:BB:CC:DD:EE:02", "My Android", wirelessMethod(carlife))
        val initial = state().copy(
            autoConnectDevices = listOf(iphone, androidPhone),
            autoConnectDescriptions = mapOf(carplay to "Known wireless CarPlay devices", carlife to "Known Wi-Fi Direct devices"),
            autoConnectEmptyDescriptions = mapOf(carplay to "Connect manually to add a device", carlife to "Connect with Wi-Fi Direct to add a device"),
        )
        val (settings, commands) = createSettingsView(viewContext, initial)
        try {
            settings.view.layoutAt(1920, 720)
            shadowOf(Looper.getMainLooper()).idle()
            settings.restoreNavigationDestination("CONNECTION#protocol-carplay")
            settings.view.layoutAt(1920, 720)
            assertTrue(settings.view.visibleText().contains(iphone.name))
            assertFalse(settings.view.visibleText().contains(androidPhone.name))
            val address = settings.view.descendants().filterIsInstance<TextView>().single {
                it.effectivelyVisible() && it.text.contains(iphone.bluetoothAddress)
            }
            assertEquals(1, address.lineCount)
            assertEquals(0, address.layout.getEllipsisCount(0))
            assertTrue(address.width >= kotlin.math.ceil(address.paint.measureText(address.text.toString())).toInt())
            val workspace = settings.view.findViewById<View>(R.id.host_settings_workspace)
            settings.view.findButton(viewContext.getString(R.string.host_settings_auto_devices_forget)).performClick()
            val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()
            assertTrue(commands.none { it is HostSettingsCommand.ForgetAutoConnectDevice })
            settings.view.findButton(viewContext.getString(R.string.host_settings_auto_devices_forget)).performClick()
            org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                .getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(HostSettingsCommand.ForgetAutoConnectDevice(carplay, iphone.bluetoothAddress),
                commands.filterIsInstance<HostSettingsCommand.ForgetAutoConnectDevice>().single())
            settings.render(initial.copy(autoConnectDevices = listOf(androidPhone)))
            assertTrue(workspace === settings.view.findViewById<View>(R.id.host_settings_workspace))
            assertTrue(settings.view.visibleText().contains(viewContext.getString(R.string.host_settings_auto_devices_empty)))
            settings.restoreNavigationDestination("CONNECTION#protocol-carlife")
            settings.view.layoutAt(1920, 720)
            assertTrue(settings.view.visibleText().contains(androidPhone.name))
            assertFalse(settings.view.visibleText().contains(iphone.name))
            assertTrue(settings.view.visibleText().contains(androidPhone.bluetoothAddress))
            assertWorkspaceWithinHorizontalBounds(settings.view, "auto-connect devices")
        } finally { settings.close() }
    }

    @Test
    fun forgettingAnActiveDeviceIsAllowedWithoutUnlockingConnectionSettings() {
        val protocol = ProtocolId("carplay")
        val connection = state().connection.copy(phase = HostConnectionPhase.CONNECTED, disconnectEnabled = true)
        assertTrue(connection.allowsSettingsChange(HostSettingsCommand.ForgetAutoConnectDevice(protocol, "AA:BB:CC:DD:EE:01"), testHostSettings()))
        assertFalse(connection.allowsSettingsChange(HostSettingsCommand.SetProtocolEnabled(protocol, false), testHostSettings()))
    }

    private val productIdentity = ProductIdentity("Test Product", "test-product")
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun voiceKeyTakeoverIsEditableOnTheSharedDrivingPageAndUsesThePublicSetting() {
        val initial = state()
        val (settings, commands) = createSettingsView(initialState = initial)
        settings.view.findTagged("DRIVING").performClick()
        val label = context.getString(R.string.host_settings_voice_key_takeover)
        val toggle = settings.view.findSwitch(label)
        assertTrue(toggle.isChecked)
        toggle.performClick()
        val change = commands.filterIsInstance<HostSettingsCommand.ChangeHost>().single()
        assertFalse(change.value.voiceKeyTakeoverEnabled)
        settings.render(initial.copy(draft = initial.draft.copy(host = change.value)))
        assertFalse(settings.view.findSwitch(label).isChecked)
        settings.close()
    }

    @Test
    fun optionalShippedReferenceSizesDriveHomeAndEverySettingsCategoryRegression() {
        val catalog = ShippedHeadUnitProfiles.catalog
        for (variant in catalog.variants) {
            val profile = requireNotNull(catalog.byId(variant.id))
            val reference = profile.display.referenceSize ?: continue
            val sizes = buildList {
                add(reference)
                if (profile.display.orientation == HeadUnitOrientation.ADAPTIVE) {
                    add(DisplaySize(reference.heightPixels, reference.widthPixels))
                }
            }.distinct()
            for (size in sizes) {
                for (density in listOf(DisplayMetrics.DENSITY_DEFAULT, DisplayMetrics.DENSITY_HIGH)) {
                    val config = Configuration(context.resources.configuration).apply {
                        densityDpi = density
                        screenWidthDp = size.widthPixels * DisplayMetrics.DENSITY_DEFAULT / density
                        screenHeightDp = size.heightPixels * DisplayMetrics.DENSITY_DEFAULT / density
                        orientation = if (size.widthPixels >= size.heightPixels) {
                            Configuration.ORIENTATION_LANDSCAPE
                        } else {
                            Configuration.ORIENTATION_PORTRAIT
                        }
                    }
                    val viewContext = context.createConfigurationContext(config).also {
                        it.resources.displayMetrics.widthPixels = size.widthPixels
                        it.resources.displayMetrics.heightPixels = size.heightPixels
                    }
                    val label = "${profile.id.value} ${size.widthPixels}x${size.heightPixels} density=$density"
                    val settingsState = state().copy(productIdentity = ProductIdentity("GeekPlay", "geekplay"))
                    val (settings, intents) = createSettingsView(viewContext, settingsState)
                    for (category in categoryNames()) {
                        settings.view.findTagged(category).performClick()
                        settings.view.layoutAt(size.widthPixels, size.heightPixels)
                        assertWorkspaceHasMeasuredText(settings.view, "$label $category")
                        val brand = settings.view.findViewById<View>(R.id.host_settings_back)
                        val bounds = Rect().also {
                            brand.getDrawingRect(it)
                            (settings.view as ViewGroup).offsetDescendantRectToMyCoords(brand, it)
                        }
                        assertTrue("$label brand outside window: $bounds", bounds.left >= 0 && bounds.top >= 0 &&
                            bounds.right <= size.widthPixels && bounds.bottom <= size.heightPixels)
                        assertTrue("$label brand touch target", brand.width >= viewContext.dp(44) && brand.height >= viewContext.dp(44))
                    }
                    settings.view.findViewById<View>(R.id.host_settings_back).performClick()
                    assertEquals(listOf(HostSettingsCommand.Save), intents.filter {
                        it != HostSettingsCommand.EndTransientInteraction && it !is HostSettingsCommand.ObserveLocationPage
                    })
                    settings.close()

                    val home = GeekPlayWaitingUi(viewContext, onOpenSettings = {}, onConnectionCommand = {})
                    home.render(HostUiState(
                        settingsOpen = false,
                        safeAreaEditorOpen = false,
                        debugLogsEnabled = false,
                        projection = settingsState.draft.projection,
                        connection = settingsState.connection,
                    ))
                    home.view.layoutAt(size.widthPixels, size.heightPixels)
                    val actions = home.view.descendants().filterIsInstance<Button>()
                        .filter { it.width > 0 && it.height > 0 }.toList()
                    assertTrue("$label missing home actions", actions.isNotEmpty())
                    actions.forEach { action ->
                        val bounds = Rect().also {
                            action.getDrawingRect(it)
                            (home.view as ViewGroup).offsetDescendantRectToMyCoords(action, it)
                        }
                        assertTrue("$label home action outside window: $bounds", bounds.left >= 0 && bounds.top >= 0 &&
                            bounds.right <= size.widthPixels && bounds.bottom <= size.heightPixels)
                    }
                    home.close()
                }
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "mdpi")
    fun wiredConnectionIconIncludesItsArrowAndLeftUsbBranch() {
        val icon = requireNotNull(androidx.core.content.ContextCompat.getDrawable(context, R.drawable.ic_connection_usb))
        val bitmap = android.graphics.Bitmap.createBitmap(24, 24, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            icon.setBounds(0, 0, 24, 24)
            icon.draw(android.graphics.Canvas(bitmap))
            assertTrue("USB arrow is missing", android.graphics.Color.alpha(bitmap.getPixel(11, 2)) > 200)
            assertTrue("USB left branch is missing", android.graphics.Color.alpha(bitmap.getPixel(6, 8)) > 200)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun geekPlayKeepsItsFiveSettingsCategories() {
        val geekPlay = createSettingsView().first

        assertEquals(
            setOf("CONNECTION", "DRIVING", "DISPLAY", "SOUND", "SYSTEM"),
            geekPlay.view.categoryTags(),
        )
        assertTrue(geekPlay.view.findTagged("CONNECTION").isSelected)
        geekPlay.close()
    }

    @Test
    fun systemBarInsetsDoNotShrinkTheWindowProvidedSettingsAreaAgain() {
        val settings = createSettingsView().first
        val shell = GeekPlayHostUiShell(
            context = context, productIdentity = productIdentity, settingsView = settings,
            callbacks = noOpCallbacks(), palette = geekPlayHostPalette(dark = true), videoOutput = HostVideoOutput.TEXTURE,
        )
        shell.render(HostUiState(settingsOpen = true, safeAreaEditorOpen = false, debugLogsEnabled = false, projection = testProjectionSettings()))
        val chrome = settings.view.parent as View
        val insets = androidx.core.view.WindowInsetsCompat.Builder()
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars(), androidx.core.graphics.Insets.of(0, 50, 0, 80))
            .build()
        val noInsets = androidx.core.view.WindowInsetsCompat.Builder()
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars(), androidx.core.graphics.Insets.NONE).build()
        for (availableHeight in listOf(590, 640, 670, 720)) {
            for (dispatchedInsets in listOf(insets, noInsets, insets)) {
                androidx.core.view.ViewCompat.dispatchApplyWindowInsets(chrome, dispatchedInsets)
                shell.root.layoutAt(1920, availableHeight)
                assertEquals(1920, settings.view.width)
                assertEquals(availableHeight, settings.view.height)
                assertEquals(0, settings.view.top)
                assertEquals(0, chrome.paddingTop)
                assertEquals(0, chrome.paddingBottom)
            }
        }
        shell.close()
    }

    @Test
    @Config(sdk = [23])
    fun settingsRenderOnTheOldestRobolectricSdk() {
        val settingsView = createSettingsView().first
        settingsView.view.layoutAt(1_280, 720)
        categoryNames().forEach { category ->
            assertTrue(settingsView.view.findTagged(category).performClick())
            settingsView.view.layoutAt(1_280, 720)
        }
        assertWorkspaceHasMeasuredText(settingsView.view, "GeekPlay on API 21")
        settingsView.close()
    }

    @Test
    fun standardReturnSavesTheCurrentDraftDirectly() {
        val (settingsView, intents) = createSettingsView(

        )

        settingsView.view.findSwitch(
            context.getString(
                R.string.host_settings_protocol_enabled,
                "CarLife",
            ),
        ).performClick()
        settingsView.view.findViewById<View>(R.id.host_settings_back)
            .performClick()
        assertTrue(settingsView.navigateBack())

        assertEquals(
            HostSettingsCommand.SetProtocolEnabled(
                ProtocolId("carlife"),
                false,
            ),
            intents.filterIsInstance<HostSettingsCommand.SetProtocolEnabled>().single(),
        )
        assertEquals(2, intents.count { it == HostSettingsCommand.Save })
        assertFalse(intents.contains(HostSettingsCommand.Cancel))
        assertTrue(
            settingsView.view.descendants()
                .filterIsInstance<Button>()
                .none {
                    it.text == context.getString(R.string.host_settings_save) ||
                        it.text == context.getString(R.string.host_settings_cancel)
                },
        )

        settingsView.close()
    }

    @Test
    @Config(qualifiers = "w1920dp-h720dp-land-mdpi")
    fun clickingTheReturnArrowOrSettingsLabelUsesTheSameBackAction() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java)
            .setup()
        val (settingsView, intents) = createSettingsView(activity.get())
        activity.get().setContentView(settingsView.view)
        settingsView.view.layoutAt(1_920, 720)
        val brand = settingsView.view.findViewById<ViewGroup>(R.id.host_settings_back)
        assertTrue(brand.isClickable)
        assertTrue(brand.isFocusable)
        assertEquals(
            context.getString(R.string.host_settings_return_previous),
            brand.contentDescription,
        )
        assertFalse(brand.descendants().any { it is ImageButton })
        val logo = brand.descendants().filterIsInstance<ImageView>().single()
        val title = brand.descendants().filterIsInstance<TextView>().single()
        assertEquals(context.getString(R.string.host_settings_title), title.text.toString())
        for (target in listOf(logo, title)) {
            val bounds = Rect()
            target.getDrawingRect(bounds)
            brand.offsetDescendantRectToMyCoords(target, bounds)
            assertTrue(bounds.width() > 0 && bounds.height() > 0)
            val x = bounds.exactCenterX()
            val y = bounds.exactCenterY()
            val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, y, 0)
            val up = MotionEvent.obtain(0, 1, MotionEvent.ACTION_UP, x, y, 0)
            assertTrue(brand.dispatchTouchEvent(down))
            assertTrue(brand.dispatchTouchEvent(up))
            shadowOf(Looper.getMainLooper()).idle()
            down.recycle()
            up.recycle()
        }
        assertEquals(listOf(HostSettingsCommand.EndTransientInteraction, HostSettingsCommand.Save, HostSettingsCommand.EndTransientInteraction, HostSettingsCommand.Save), intents)
        settingsView.close()
        activity.pause().stop().destroy()
    }

    @Test
    fun connectionPagesPresentProtocolsInParallelWithoutAProtocolSelector() {
        val (geekPlay, _) = createSettingsView()
        val geekPlayLabels = geekPlay.view.descendants()
            .filterIsInstance<TextView>()
            .map { it.text.toString() }
            .toList()
        assertTrue(geekPlayLabels.contains("CarPlay"))
        assertTrue(geekPlayLabels.contains("CarLife"))
        assertEquals(2, geekPlayLabels.count { it == context.getString(R.string.host_settings_wired_label) })
        assertEquals(2, geekPlayLabels.count { it == context.getString(R.string.host_settings_wireless_label) })
        val switches = geekPlay.view.descendants().filterIsInstance<Switch>().toList()
        for (protocol in listOf("CarPlay", "CarLife")) {
            assertTrue(switches.any { it.contentDescription == context.getString(R.string.host_settings_protocol_wired_enabled, protocol) })
            assertTrue(switches.any { it.contentDescription == context.getString(R.string.host_settings_protocol_wireless_enabled, protocol) })
        }
        assertTrue(
            geekPlay.view.descendants()
                .filterIsInstance<Button>()
                .none { it.text == "CarPlay" || it.text == "CarLife" },
        )
        geekPlay.close()

    }

    @Test
    fun settingsShowCurrentConnectionOnlyWhenRuntimeOwnsAConnection() {
        val connected = state().copy(
            connection = state().connection.copy(
                phase = HostConnectionPhase.CONNECTED,
                activeMethod = wirelessMethod(ProtocolId("carplay")),
                connectEnabled = false,
                disconnectEnabled = true,
            ),
        )
        val settingsView = createSettingsView( initialState = connected).first

        assertTrue(
            settingsView.view.descendants()
                .filterIsInstance<TextView>()
                .any {
                    it.text == context.getString(R.string.host_settings_current_connection)
                },
        )
        assertTrue(
            settingsView.view.descendants()
                .filterIsInstance<Button>()
                .any {
                    it.text == context.getString(R.string.host_settings_disconnect)
                },
        )
        settingsView.close()
    }

    @Test
    fun homeRendersAndSelectsAThirdRegisteredProtocolFromCapabilities() {
        val future = ProtocolId("android-auto")
        val intents = mutableListOf<HostConnectionCommand>()
        val home = HostConnectionHomeUi(
            context = context,
            productDisplayName = productIdentity.displayName,
            palette = geekPlayHostPalette(dark = true),
            onOpenSettings = {},
            onRetryConnection = {},
            onConnectionCommand = intents::add,
        )
        val capabilities = listOf(
            ProtocolId("carplay"),
            ProtocolId("carlife"),
            future,
        ).map { protocol ->
            testHostConnectionCapability(
                protocol,
                ConnectionMethodKind.WIRELESS,
                available = true,
                methodKey = wirelessMethod(protocol),
            )
        }
        val idle = HostUiState(
            settingsOpen = false,
            safeAreaEditorOpen = false,
            debugLogsEnabled = false,
            projection = testProjectionSettings(
                selectedMethodByProtocol =
                    testProjectionSettings().selectedMethodByProtocol +
                        (future to ConnectionMethodId("wireless")),
            ),
            connection = HostConnectionUiState(
                capabilities = capabilities,
                status = "Ready",
            ),
        )

        home.render(idle)
        home.view.layoutAt(1_080, 1_920)
        val futureButton = home.view.findTagged(future.value) as Button
        val protocolButtons = listOf(
            ProtocolId("carplay"),
            ProtocolId("carlife"),
            future,
        ).map { home.view.findTagged(it.value) }

        assertEquals("Android Auto", futureButton.text.toString())
        assertTrue(futureButton.isEnabled)
        assertEquals(1, protocolButtons.map { it.topIn(home.view) }.distinct().size)
        futureButton.performClick()
        assertEquals(
            HostConnectionCommand.SelectProtocol(future),
            intents.filterIsInstance<HostConnectionCommand.SelectProtocol>().single(),
        )

        home.render(
            idle.copy(
                connection = idle.connection.copy(
                    phase = HostConnectionPhase.CONNECTING,
                    connectEnabled = false,
                    disconnectEnabled = true,
                ),
            ),
        )
        listOf(
            ProtocolId("carplay").value,
            ProtocolId("carlife").value,
            future.value,
        ).forEach { tag ->
            assertFalse(home.view.findTagged(tag).isEnabled)
        }
        home.close()
    }

    @Test
    @Suppress("DEPRECATION")
    fun connectingSettingsDisableControlsAndExplainDisabledTaps() {
        val connecting = state().copy(
            connection = HostConnectionUiState(
                phase = HostConnectionPhase.CONNECTING,
                connectEnabled = false,
                disconnectEnabled = true,
                capabilities = allConnectionCapabilities(),
                status = "Connecting",
            ),
        )
        val (settingsView, _) = createSettingsView(initialState = connecting)
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java)
            .setup()
            .get()
        activity.setContentView(settingsView.view)
        settingsView.view.layoutAt(1_280, 720)

        val toggle = settingsView.view.findSwitch(
            context.getString(
                R.string.host_settings_protocol_enabled,
                "CarPlay",
            ),
        )
        assertFalse(toggle.isEnabled)
        assertEquals(0.55f, toggle.alpha)
        val row = toggle.parent as View
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(
                0,
                16,
                action,
                toggle.left + toggle.width / 2f,
                toggle.top + toggle.height / 2f,
                0,
            )
            try {
                row.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
        val toastMessage = ShadowToast.getLatestToast().view as TextView
        assertEquals(
            context.getString(R.string.host_settings_session_locked_tap),
            toastMessage.text.toString(),
        )
        settingsView.close()
    }

    @Test
    @Suppress("DEPRECATION")
    fun connectingWirelessNetworkModeExplainsDisabledTap() {
        val connecting = state().copy(
            connection = HostConnectionUiState(
                phase = HostConnectionPhase.CONNECTING,
                connectEnabled = false,
                disconnectEnabled = true,
                capabilities = allConnectionCapabilities().map { capability ->
                    if (capability.kind == ConnectionMethodKind.WIRELESS) {
                        capability.copy(
                            networkModes = setOf(
                                WirelessHotspotMode.WIFI_P2P,
                                WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
                                WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                            ),
                        )
                    } else {
                        capability
                    }
                },
                status = "Connecting",
            ),
        )
        val (settingsView, _) = createSettingsView(initialState = connecting)
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java)
            .setup()
            .get()
        activity.setContentView(settingsView.view)
        settingsView.view.layoutAt(1_280, 720)

        val wirelessMode = settingsView.view.descendants()
            .filterIsInstance<Spinner>()
            .first {
                it.contentDescription == context.getString(
                    R.string.host_settings_wifi_session,
                )
            }
        assertFalse(wirelessMode.isEnabled)
        val x = wirelessMode.leftIn(settingsView.view) + wirelessMode.width / 2f
        val y = wirelessMode.topIn(settingsView.view) + wirelessMode.height / 2f
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(0, 16, action, x, y, 0)
            try {
                settingsView.view.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
        val toastMessage = ShadowToast.getLatestToast().view as TextView
        assertEquals(
            context.getString(R.string.host_settings_session_locked_tap),
            toastMessage.text.toString(),
        )
        settingsView.close()
    }

    @Test
    fun settingsRenderAThirdRegisteredProtocolAsAnotherParallelSection() {
        val future = ProtocolId("android-auto")
        val futureMethod = ConnectionMethodKey(
            future,
            ConnectionMethodId("wifi-aware"),
        )
        val futureCapability = testHostConnectionCapability(
            protocol = future,
            kind = ConnectionMethodKind.WIRELESS,
            available = true,
            methodKey = futureMethod,
        )
        val initial = state().copy(
            draft = testProductSettings(
                projection = testProjectionSettings(
                    selectedMethodByProtocol =
                        testProjectionSettings().selectedMethodByProtocol +
                            (future to futureMethod.method),
                ),
            ),
            connection = HostConnectionUiState(
                capabilities = allConnectionCapabilities() + futureCapability,
            ),
        )
        val (settingsView, intents) = createSettingsView( initialState = initial)

        assertTrue(
            settingsView.view.descendants()
                .filterIsInstance<TextView>()
                .any { it.text == "Android Auto" },
        )
        val toggle = settingsView.view.findSwitch(
            context.getString(
                R.string.host_settings_protocol_enabled,
                "Android Auto",
            ),
        )
        assertTrue(toggle.isEnabled)
        toggle.performClick()
        assertEquals(
            HostSettingsCommand.SetProtocolEnabled(future, false),
            intents.filterIsInstance<
                HostSettingsCommand.SetProtocolEnabled
                >().single(),
        )
        settingsView.close()
    }

    @Test
    fun settingsRenderUsbToggleForAThirdRegisteredProtocol() {
        val future = ProtocolId("android-auto")
        val futureUsb = ConnectionMethodKey(future, ConnectionMethodId("usb"))
        val futureCapability = testHostConnectionCapability(
            protocol = future,
            kind = ConnectionMethodKind.USB,
            available = true,
            methodKey = futureUsb,
            initiation = ConnectionInitiation.USB_ATTACH,
        )
        val initial = state().copy(
            draft = testProductSettings(
                projection = testProjectionSettings(
                    selectedProtocol = future,
                    selectedMethodByProtocol =
                        testProjectionSettings().selectedMethodByProtocol +
                            (future to ConnectionMethodId("wireless")),
                ),
            ),
            connection = HostConnectionUiState(
                capabilities = allConnectionCapabilities() +
                    futureCapability +
                    testHostConnectionCapability(
                        protocol = future,
                        kind = ConnectionMethodKind.WIRELESS,
                        available = true,
                        methodKey = ConnectionMethodKey(
                            future,
                            ConnectionMethodId("wireless"),
                        ),
                    ),
            ),
        )
        val (settingsView, intents) = createSettingsView( initialState = initial)

        val toggle = settingsView.view.descendants()
            .filterIsInstance<Switch>()
            .single {
                it.contentDescription ==
                    context.getString(
                        R.string.host_settings_protocol_wired_enabled,
                        "Android Auto",
                    )
            }
        assertTrue(toggle.isEnabled)
        toggle.performClick()
        assertEquals(
            HostSettingsCommand.SetConnectionKindEnabled(
                future,
                ConnectionMethodKind.USB,
                false,
            ),
            intents.filterIsInstance<
                HostSettingsCommand.SetConnectionKindEnabled
                >().last(),
        )
        settingsView.close()
    }

    @Test
    fun geekPlayRenderThirdProtocolDisplayAndAudioContributions() {
        val future = ProtocolId("future-projection")
        val key = ProtocolSettingsKey(future, FutureProtocolSettings::class.java)
        val initialSettings = FutureProtocolSettings()
        val contribution = FakeProtocolSettingsContribution(key)
        val initial = state().copy(
            settingsProtocol = future,
            draft = testProductSettings(
                projection = testProjectionSettings(
                    selectedProtocol = future,
                    selectedMethodByProtocol =
                        mapOf(future to ConnectionMethodId("usb")),
                ),
            ),
            protocolSettings =
                ProtocolSettingsSnapshot.EMPTY.with(key, initialSettings),
            protocolSettingsContributions =
                HostProtocolSettingsContributionCatalog(listOf(contribution)),
            connection = HostConnectionUiState(
                capabilities = listOf(
                    testHostConnectionCapability(
                        protocol = future,
                        kind = ConnectionMethodKind.USB,
                        available = true,
                        methodKey = ConnectionMethodKey(
                            future,
                            ConnectionMethodId("usb"),
                        ),
                    ),
                ),
            ),
        )
        val (settingsView, intents) = createSettingsView( initialState = initial)

        assertTrue(
            "USB-only protocols must not expose a wireless Connect action",
            settingsView.view.descendants()
                .filterIsInstance<Button>()
                .none {
                    it.text == context.getString(R.string.host_ui_connect_now)
                },
        )
        settingsView.view.findTagged("DISPLAY").performClick()
        val displayWorkspace = settingsView.view.findViewById<View>(
            R.id.host_settings_workspace,
        )
        settingsView.view.findSwitch("Future display option").performClick()
        assertEquals(
            HostSettingsCommand.ChangeProtocolSettings(
                ProtocolSettingsChange(
                    key,
                    FutureProtocolSettings(displayEnabled = true),
                ),
            ),
            intents.filterIsInstance<HostSettingsCommand.ChangeProtocolSettings>().last(),
        )
        assertTrue(
            displayWorkspace === settingsView.view.findViewById<View>(
                R.id.host_settings_workspace,
            ),
        )
        assertTrue(settingsView.view.findSwitch("Future display option").isChecked)

        settingsView.view.findTagged("SOUND").performClick()
        settingsView.view.findSwitch("Future audio option").performClick()
        assertEquals(
            HostSettingsCommand.ChangeProtocolSettings(
                ProtocolSettingsChange(
                    key,
                    FutureProtocolSettings(
                        displayEnabled = true,
                        audioEnabled = true,
                    ),
                ),
            ),
            intents.filterIsInstance<HostSettingsCommand.ChangeProtocolSettings>().last(),
        )
        settingsView.close()
    }

    @Test
    fun dynamicProtocolStatusRefreshKeepsTheSettingsWorkspace() {
        val future = ProtocolId("future-projection")
        val contribution = DynamicStatusContribution(future)
        val initial = state().copy(
            settingsProtocol = future,
            draft = testProductSettings(
                projection = testProjectionSettings(
                    selectedProtocol = future,
                    selectedMethodByProtocol =
                        mapOf(future to ConnectionMethodId("usb")),
                ),
            ),
            protocolSettingsContributions =
                HostProtocolSettingsContributionCatalog(listOf(contribution)),
            protocolUiState = DynamicStatusUiState("Waiting"),
            connection = HostConnectionUiState(
                capabilities = listOf(
                    testHostConnectionCapability(
                        protocol = future,
                        kind = ConnectionMethodKind.USB,
                        available = true,
                        methodKey = ConnectionMethodKey(
                            future,
                            ConnectionMethodId("usb"),
                        ),
                    ),
                ),
            ),
        )
        val (settingsView, _) = createSettingsView( initialState = initial)
        settingsView.view.findTagged("DISPLAY").performClick()
        val workspace = settingsView.view.findViewById<View>(
            R.id.host_settings_workspace,
        )

        settingsView.render(
            initial.copy(protocolUiState = DynamicStatusUiState("Ready")),
        )

        assertTrue(
            workspace === settingsView.view.findViewById<View>(
                R.id.host_settings_workspace,
            ),
        )
        assertTrue(
            settingsView.view.descendants()
                .filterIsInstance<TextView>()
                .any { it.text == "Ready" },
        )
        settingsView.close()
    }

    @Test
    fun changingWirelessModeEmitsOneAtomicSettingsSelection() {
        val wifiDirect = wirelessMethod(ProtocolId("carlife"))
        val hotspot = ConnectionMethodKey(
            ProtocolId("carlife"),
            ConnectionMethodId("hotspot"),
        )
        val hotspotCapability = testHostConnectionCapability(
            protocol = hotspot.protocol,
            kind = ConnectionMethodKind.WIRELESS,
            available = true,
            methodKey = hotspot,
            initiation = ConnectionInitiation.WAIT_FOR_PHONE,
            protocolDisplayName = "CarLife",
            methodDisplayName = "Hotspot",
            networkModes = setOf(
                WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
                WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            ),
        )
        val wifiDirectCapability = allConnectionCapabilities()
            .single { it.methodKey == wifiDirect }
            .copy(networkModes = setOf(WirelessHotspotMode.WIFI_P2P))
        val initial = state().copy(
            draft = testProductSettings(
                projection = testProjectionSettings(
                    selectedProtocol = ProtocolId("carlife"),
                ),
            ),
            connection = HostConnectionUiState(
                capabilities = allConnectionCapabilities()
                    .filterNot { it.methodKey == wifiDirect } +
                    wifiDirectCapability +
                    hotspotCapability,
            ),
        )
        val (settingsView, intents) = createSettingsView( initialState = initial)

        val selection = settingsView.view.descendants().filterIsInstance<Spinner>()
            .single { it.contentDescription == context.getString(R.string.host_settings_wifi_session) }
        assertEquals(3, selection.count)
        selection.setSelection(1)
        shadowOf(Looper.getMainLooper()).idle()

        val change = HostSettingsCommand.ChangeConnectionPreferences(
            methodKey = hotspot,
            network = ProjectionNetworkSettings(
                wirelessHotspotMode =
                    WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
            ),
        )
        assertEquals(
            listOf(change, HostSettingsCommand.Persist),
            intents,
        )
        settingsView.close()
    }

    @Test
    fun settingsNavigationHasNoProductBrandingAtAnySize() {
        val orientations = listOf(
            // The rail is the persistent navigation chrome, so its header owns the product logo
            // at every window size.
            LayoutCase(
                widthPixels = 1_080,
                heightPixels = 1_920,
                densityDpi = DisplayMetrics.DENSITY_XXHIGH,
                expectedNavigationOrientation = LinearLayout.VERTICAL,
                expectedRailWidthDp = 72,
                expectsColumns = false,
                expectsIconOnlyNavigation = true,
            ) to 0,
            LayoutCase(
                widthPixels = 1_920,
                heightPixels = 1_080,
                densityDpi = DisplayMetrics.DENSITY_XXHIGH,
                expectedNavigationOrientation = LinearLayout.VERTICAL,
                expectedRailWidthDp = 96,
                expectsColumns = false,
                expectsIconOnlyNavigation = false,
            ) to 0,
        )

        orientations.forEach { (profile, expectedLogoCount) ->
            val sizedContext = sizedContext(profile)
            val (settingsView, _) =
                createSettingsView( sizedContext)
            val productLogoDescription = sizedContext.getString(
                R.string.host_ui_product_logo,
                productIdentity.displayName,
            )
            val settingsSubtitle =
                sizedContext.getString(R.string.host_settings_title)

            settingsView.view.layoutAt(profile.widthPixels, profile.heightPixels)
            assertEquals(
                expectedLogoCount,
                settingsView.view.descendants()
                    .count { it.contentDescription == productLogoDescription },
            )
            assertNotNull(settingsView.view.findViewById<View>(R.id.host_settings_back))
            settingsView.render(
                state().copy(
                    protocolUiState = carPlayUiState(
                        safeAreaEditor = HostSafeAreaEditorUiState(
                            sourceSize = DisplaySize(1_920, 1_080),
                            area = DisplayArea(100, 80, 1_800, 1_000),
                        ),
                    ),
                ),
            )
            settingsView.view.layoutAt(profile.widthPixels, profile.heightPixels)
            assertEquals(
                expectedLogoCount,
                settingsView.view.descendants()
                    .count { it.contentDescription == productLogoDescription },
            )

            settingsView.close()
        }
    }

    @Test
    fun settingsInterfaceCarriesNoAndroidViews() {
        val stateTypes = HostSettingsUiState::class.java.declaredFields.map { it.type }
        val commandFieldTypes = listOf(
            HostSettingsCommand::class.java,
            HostConnectionCommand::class.java,
            HostProtocolCommand::class.java,
            HostVehicleCommand::class.java,
            HostMaintenanceCommand::class.java,
        ).flatMap { it.declaredClasses.toList() }
            .flatMap { type -> type.declaredFields.map { it.type } }

        assertFalse(stateTypes.any(View::class.java::isAssignableFrom))
        assertFalse(commandFieldTypes.any(View::class.java::isAssignableFrom))
    }

    @Test
    fun safeAreaEditorUsesTheWholeWindowWithControlsOverlaid() {
        val (settingsView, _) = createSettingsView()
        settingsView.render(state().copy(protocolUiState = carPlayUiState(
            HostSafeAreaEditorUiState(DisplaySize(1920, 720), DisplayArea(0, 0, 1920, 720)),
        )))
        settingsView.view.layoutAt(1920, 720)
        val editor = settingsView.view.descendants().filterIsInstance<HostSafeAreaEditorView>().single()
        assertTrue(editor.parent is android.widget.FrameLayout)
        assertEquals(0, editor.left)
        assertEquals(0, editor.top)
        assertEquals(settingsView.view.width, editor.width)
        assertEquals(settingsView.view.height, editor.height)
        settingsView.close()
    }

    @Test
    fun safeAreaReturnClosesOnlyTheEditor() {
        var closeCount = 0
        val (settingsView, intents) = createSettingsView()
        settingsView.render(
            state().copy(
                protocolUiState = carPlayUiState(
                    safeAreaEditor = HostSafeAreaEditorUiState(
                        sourceSize = DisplaySize(1_920, 1_080),
                        area = DisplayArea(100, 80, 1_800, 1_000),
                        onClose = { closeCount += 1 },
                    ),
                ),
            ),
        )
        settingsView.view.layoutAt(320, 640)
        val brand = settingsView.view.findViewById<ViewGroup>(R.id.host_settings_back)
        val title = brand.descendants().filterIsInstance<TextView>().single()
        assertEquals(context.getString(R.string.host_settings_safe_area), title.text.toString())
        assertTrue(title.width > 0 && title.height > 0)
        assertTrue(brand.width >= context.dp(44) && brand.height >= context.dp(44))
        assertFalse(settingsView.view.descendants().any { it is ImageButton })
        assertTrue(settingsView.view.descendants().filterIsInstance<TextView>().any {
            it.text == context.getString(R.string.host_settings_safe_area) && it.width > 0
        })
        assertTrue(brand.performClick())
        assertEquals(1, closeCount)
        assertTrue(intents.isEmpty())
        settingsView.close()
    }

    @Test
    fun geekPlaySafeAreaCommitsWhenTheDragEnds() {
        var changedArea: DisplayArea? = null
        var saveCount = 0
        var cancelCount = 0
        val (settingsView, intents) = createSettingsView()
        settingsView.render(
            state().copy(
                protocolUiState = carPlayUiState(
                    safeAreaEditor = HostSafeAreaEditorUiState(
                        sourceSize = DisplaySize(1_000, 600),
                        area = DisplayArea(100, 60, 900, 540),
                        onChange = { changedArea = it },
                        onSave = { saveCount += 1 },
                        onCancel = { cancelCount += 1 },
                    ),
                ),
            ),
        )
        settingsView.view.layoutAt(1_000, 600)
        val editor = settingsView.view.descendants()
            .filterIsInstance<HostSafeAreaEditorView>()
            .single()
        assertTrue(editor.width > 0)
        assertTrue(editor.height > 0)
        editor.setArea(
            DisplayArea(100, 60, 900, 540),
            DisplaySize(1_000, 600),
        )
        val startX = editor.width * 0.1f
        val movedX = editor.width * 0.15f
        val centerY = editor.height * 0.5f

        editor.onTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, startX, centerY, 0))
        editor.onTouchEvent(MotionEvent.obtain(0, 1, MotionEvent.ACTION_MOVE, movedX, centerY, 0))
        editor.onTouchEvent(MotionEvent.obtain(0, 2, MotionEvent.ACTION_UP, movedX, centerY, 0))

        assertTrue(requireNotNull(changedArea).left > 100)
        assertEquals(0, saveCount)
        assertEquals(0, cancelCount)
        assertTrue(intents.none { it is HostProtocolCommand })
        settingsView.close()
    }

    @Test
    fun safeAreaDraftRefreshKeepsTheEditorInstance() {
        lateinit var settingsView: HostSettingsView
        val sourceSize = DisplaySize(1_000, 600)
        val initialArea = DisplayArea(100, 60, 900, 540)
        fun editorState(area: DisplayArea): HostSafeAreaEditorUiState =
            HostSafeAreaEditorUiState(
                sourceSize = sourceSize,
                area = area,
                onChange = { changed ->
                    settingsView.render(
                        state().copy(
                            protocolUiState = carPlayUiState(
                                safeAreaEditor = editorState(changed),
                            ),
                        ),
                    )
                },
            )

        settingsView = createSettingsView().first
        settingsView.render(
            state().copy(
                protocolUiState = carPlayUiState(
                    safeAreaEditor = editorState(initialArea),
                ),
            ),
        )
        settingsView.view.layoutAt(1_000, 600)
        val editor = settingsView.view.descendants()
            .filterIsInstance<HostSafeAreaEditorView>()
            .single()
        editor.setArea(initialArea, sourceSize)
        val boundsBefore = Rect(editor.left, editor.top, editor.right, editor.bottom)
        val startX = editor.width * 0.1f
        val movedX = editor.width * 0.15f
        val centerY = editor.height * 0.5f

        editor.onTouchEvent(
            MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, startX, centerY, 0),
        )
        editor.onTouchEvent(
            MotionEvent.obtain(0, 1, MotionEvent.ACTION_MOVE, movedX, centerY, 0),
        )
        editor.onTouchEvent(
            MotionEvent.obtain(0, 2, MotionEvent.ACTION_UP, movedX, centerY, 0),
        )
        settingsView.view.layoutAt(1_000, 600)

        assertEquals(
            editor,
            settingsView.view.descendants()
                .filterIsInstance<HostSafeAreaEditorView>()
                .single(),
        )
        assertEquals(
            boundsBefore,
            Rect(editor.left, editor.top, editor.right, editor.bottom),
        )
        assertTrue(requireNotNull(editor.currentAreaForSource()).left > initialArea.left)
        settingsView.close()
    }

    @Test
    fun sharedSettingsChromeIsLocalized() {
        val english = localizedContext(Locale.ENGLISH)
        val chinese = localizedContext(Locale.SIMPLIFIED_CHINESE)

        assertEquals("Save", english.getString(R.string.host_settings_save))
        assertEquals("保存", chinese.getString(R.string.host_settings_save))
        assertEquals("Settings", english.getString(R.string.host_settings_title))
        assertEquals("设置", chinese.getString(R.string.host_settings_title))
        assertEquals("Close settings", english.getString(R.string.host_settings_close))
        assertEquals("关闭设置", chinese.getString(R.string.host_settings_close))
        assertNotEquals(
            english.getString(
                R.string.host_settings_screen,
                productIdentity.displayName,
                "GeekPlay",
            ),
            chinese.getString(
                R.string.host_settings_screen,
                productIdentity.displayName,
                "GeekPlay",
            ),
        )
    }

    @Test
    fun targetDisplaysUseExpectedNavigationAndContentGeometry() {
        targetProfiles.forEach { profile ->
            val sizedContext = sizedContext(profile)
            val (geekPlay, _) = createSettingsView( sizedContext)
            geekPlay.view.layoutAt(profile.widthPixels, profile.heightPixels)

            val navigation = geekPlay.view.findViewById<LinearLayout>(
                R.id.host_settings_navigation,
            )
            assertEquals(
                "GeekPlay at $profile",
                profile.expectedNavigationOrientation,
                navigation.orientation,
            )
            val density = sizedContext.resources.displayMetrics.density
            val rail = geekPlay.view.findViewById<View?>(R.id.host_settings_navigation_rail)
            if (profile.expectedRailWidthDp == null) {
                assertEquals(null, rail)
            } else {
                assertNotNull(rail)
                val railWidth = rail!!.layoutParams.width
                if (profile.expectsIconOnlyNavigation || profile.expectedRailWidthDp == 160) {
                    assertEquals((profile.expectedRailWidthDp * density + 0.5f).toInt(), railWidth)
                } else {
                    assertTrue("rail stays within its usable bounds at $profile", railWidth in sizedContext.dp(72)..sizedContext.dp(160))
                }
                navigation.descendants().filterIsInstance<TextView>().forEach { label ->
                    assertEquals("category labels must fit at $profile", 0, label.layout?.getEllipsisCount(0) ?: 0)
                }
            }
            // A window wide enough for the three-pane settings layout replaces the two-column
            // content area with a group list plus one detail pane.
            val expectedThreePane =
                HostLayoutSpec.resolve(
                    widthPixels = profile.widthPixels,
                    heightPixels = profile.heightPixels,
                    density = density,
                ).usesThreePaneContent
            if (expectedThreePane) {
                val groupList = geekPlay.view.findViewById<View?>(R.id.host_settings_group_list)
                val detailPane = geekPlay.view.findViewById<View?>(R.id.host_settings_detail_pane)
                assertNotNull("GeekPlay group list at $profile", groupList)
                assertNotNull("GeekPlay detail pane at $profile", detailPane)
                val threePaneSpec =
                    HostLayoutSpec.resolve(
                        widthPixels = profile.widthPixels,
                        heightPixels = profile.heightPixels,
                        density = density,
                    )
                assertEquals(
                    "GeekPlay group list width at $profile",
                    (threePaneSpec.listPaneWidthDp * density + 0.5f).toInt(),
                    groupList!!.layoutParams.width,
                )
                assertEquals(
                    "GeekPlay detail pane takes the remaining width at $profile",
                    1f,
                    (detailPane!!.layoutParams as LinearLayout.LayoutParams).weight,
                )
                assertTrue(
                    "GeekPlay group list has rows at $profile",
                    groupList.descendants().any { it.id == R.id.host_settings_group_row },
                )
                assertEquals(
                    "GeekPlay keeps one detail column at $profile",
                    null,
                    geekPlay.view.findViewById<View?>(R.id.host_settings_content_columns),
                )
                assertWorkspaceWithinHorizontalBounds(
                    geekPlay.view,
                    "GeekPlay detail workspace at $profile",
                )
            } else {
                assertEquals(
                    "GeekPlay two-column content at $profile",
                    profile.expectsColumns,
                    geekPlay.view.findViewById<View?>(R.id.host_settings_content_columns) != null,
                )
                assertWorkspaceWithinHorizontalBounds(
                    geekPlay.view,
                    "GeekPlay workspace at $profile",
                )
            }
            geekPlay.close()

        }
    }

    @Test
    fun everySettingsAreaRemainsReachableAtEveryTargetGeometry() {
        targetProfiles.forEach { profile ->
            val (geekPlay, _) = createSettingsView( sizedContext(profile))
            geekPlay.view.layoutAt(profile.widthPixels, profile.heightPixels)
            categoryNames().forEach { category ->
                geekPlay.view.findTagged(category).performClick()
                geekPlay.view.layoutAt(profile.widthPixels, profile.heightPixels)
                assertTrue(geekPlay.view.findTagged(category).isSelected)
                assertWorkspaceHasMeasuredText(geekPlay.view, "GeekPlay $category at $profile")
            }
            geekPlay.close()

        }
    }

    @Test
    fun returnMethodUsesTheSameDefaultAndCommandsForCarPlayAndCarLife() {
        for (protocol in listOf("carplay", "carlife")) {
            val (view, commands) = createSettingsView(initialState = state().copy(settingsProtocol = ProtocolId(protocol)))
            view.view.findTagged("DRIVING").performClick()
            val button = view.view.descendants().filterIsInstance<Button>().single {
                it.contentDescription == context.getString(R.string.host_settings_return_button)
            }
            val gesture = view.view.descendants().filterIsInstance<Button>().single {
                it.contentDescription == context.getString(R.string.host_settings_return_three_finger)
            }
            assertTrue(button.isSelected)
            assertFalse(gesture.isSelected)
            gesture.performClick()
            assertTrue(gesture.isSelected)
            assertFalse(button.isSelected)
            assertEquals(
                com.geekplay.configuration.ProjectionReturnMethod.THREE_FINGER_SWIPE,
                commands.filterIsInstance<HostSettingsCommand.ChangeHost>().last().value.returnMethod,
            )
            button.performClick()
            assertEquals(
                com.geekplay.configuration.ProjectionReturnMethod.SCREEN_BUTTON,
                commands.filterIsInstance<HostSettingsCommand.ChangeHost>().last().value.returnMethod,
            )
            view.close()
        }
    }

    @Test
    fun carLifeDisplayShowsSharedPerformanceWithoutCarPlayOnlyControls() {
        val initial = state().copy(
            draft = testProductSettings(
                projection = testProjectionSettings(
                    selectedProtocol = ProtocolId("carlife"),
                    selectedMethodByProtocol = mapOf(
                        ProtocolId("carlife") to ConnectionMethodId("wifi-direct"),
                    ),
                ),
            ),
        )
        val (settingsView, _) = createSettingsView(

            initialState = initial,
        )

        settingsView.view.findTagged("DISPLAY").performClick()
        val text = settingsView.view.visibleText()

        assertTrue(text.contains(context.getString(R.string.host_settings_frame_rate)))
        assertFalse(text.contains("Resolution scale"))
        assertFalse(
            text,
            text.contains("CarPlay dock"),
        )
        assertFalse(text.contains("HEVC video"))
        assertFalse(text.contains(context.getString(R.string.host_settings_safe_area)))
        settingsView.close()
    }

    @Test
    fun directVideoKeepsCanvasAndTouchBoundsAlignedAcrossRotation() {
        val shell = GeekPlayHostUi.createShell(

            context = context,

            settingsState = state(),
            videoOutput = HostVideoOutput.DIRECT_SURFACE,
            callbacks = noOpCallbacks(),
        )
        shell.root.layoutAt(1080, 1920)
        shell.setVideoGeometry(HostVideoGeometry(1920, 1920, 0, 0, 1080, 1920))
        shell.root.layoutAt(1080, 1920)
        val surface = (shell.videoView as ViewGroup).getChildAt(0)
        assertEquals(1920, surface.width)
        assertEquals(1920, surface.height)
        assertEquals(1920f, shell.videoContentBounds!!.width(), 0f)
        assertEquals(1920f, shell.videoContentBounds!!.height(), 0f)
        assertEquals(1080, shell.videoView.width)

        shell.setVideoGeometry(HostVideoGeometry(1920, 1920, 0, 0, 1920, 1080))
        shell.root.layoutAt(1920, 1080)
        assertTrue(surface === (shell.videoView as ViewGroup).getChildAt(0))
        assertEquals(1920, surface.width)
        assertEquals(1920, surface.height)
        assertEquals(1080, shell.videoView.height)
        assertEquals(1920f, shell.videoContentBounds!!.height(), 0f)
        shell.close()
    }

    @Test
    fun fitVideoLetterboxesLandscapeContentInsidePortraitViewport() {
        val shell = GeekPlayHostUi.createShell(

            context = context,

            settingsState = state(),
            videoOutput = HostVideoOutput.DIRECT_SURFACE,
            callbacks = noOpCallbacks(),
        )
        shell.root.layoutAt(1080, 1920)
        shell.setVideoGeometry(
            HostVideoGeometry(
                canvasWidth = 768,
                canvasHeight = 432,
                areaLeft = 0,
                areaTop = 0,
                areaWidth = 768,
                areaHeight = 432,
                scaleMode = HostVideoScaleMode.FIT,
            ),
        )
        shell.root.layoutAt(1080, 1920)

        val surface = (shell.videoView as ViewGroup).getChildAt(0)
        assertEquals(1080, surface.width)
        assertEquals(608, surface.height)
        assertEquals(1080f, shell.videoContentBounds!!.width(), 0f)
        assertEquals(608f, shell.videoContentBounds!!.height(), 0f)
        assertEquals(656f, shell.videoContentBounds!!.top, 0f)
        shell.close()
    }

    @Test
    fun logCollapseSurvivesTheActualUiMountReplacementUsedWhenCancellingSettings() {
        val mount = com.geekplay.ui.geekplay.GeekPlayUiMountController(context)
        val uiState = HostUiState(
            settingsOpen = false,
            safeAreaEditorOpen = false,
            debugLogsEnabled = true,
            projection = testProjectionSettings(),
            connection = HostConnectionUiState(capabilities = allConnectionCapabilities()),
        )
        val first = mount.mount(state(), HostVideoOutput.TEXTURE, noOpCallbacks())
        first.render(uiState)
        first.root.layoutAt(800, 480)
        first.root.descendants().single {
            it.contentDescription == context.getString(R.string.host_ui_logs_collapse)
        }.performClick()
        assertTrue(first.debugLogsCollapsed)

        val replacement = mount.mount(state(HostAppearance.DARK), HostVideoOutput.TEXTURE, noOpCallbacks())
        replacement.render(uiState)
        replacement.root.layoutAt(480, 800)
        assertTrue(replacement.debugLogsCollapsed)
        val panel = replacement.root.descendants().single {
            it.contentDescription == context.getString(R.string.host_ui_logs_expand)
        }
        assertEquals(context.dp(72), panel.width)
        assertEquals(context.dp(48), panel.height)
        panel.performClick()
        assertFalse(replacement.debugLogsCollapsed)
        mount.close()
    }

    @Test
    fun geekPlayNavigationDestinationSurvivesHostUiRemount() {
        val first = GeekPlayHostUi.createShell(

            context = context,

            settingsState = state(),
            callbacks = noOpCallbacks(),
        )
        first.render(
            HostUiState(
                settingsOpen = true,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                                connection = (HostConnectionUiState(
                    capabilities = allConnectionCapabilities(),
                )).copy(status = "Waiting"),
            ),
        )
        first.root.findTagged("SYSTEM").performClick()
        assertEquals("SYSTEM", first.settingsNavigationDestination())

        val restored = GeekPlayHostUi.createShell(

            context = context,

            settingsState = state(HostAppearance.DARK),
            settingsNavigationDestination = first.settingsNavigationDestination(),
            callbacks = noOpCallbacks(),
        )

        assertEquals("SYSTEM", restored.settingsNavigationDestination())
        assertTrue(restored.root.findTagged("SYSTEM").isSelected)
        first.close()
        restored.close()
    }

    @Test
    fun compactGeekPlaySettingsRetainNavigationAndPerCategoryWorkspacePositions() {
        val scrollState = HostSettingsScrollState<String>()
        scrollState.capture(
            destination = "SYSTEM",
            navigationX = 160,
            workspaceY = 180,
        )
        scrollState.capture(
            destination = "DISPLAY",
            navigationX = null,
            workspaceY = 72,
        )

        assertEquals(
            HostSettingsScrollSnapshot(navigationX = 160, workspaceY = 180),
            scrollState.snapshot("SYSTEM"),
        )
        assertEquals(
            HostSettingsScrollSnapshot(navigationX = 160, workspaceY = 72),
            scrollState.snapshot("DISPLAY"),
        )
        assertEquals(
            580,
            horizontalScrollToReveal(
                currentScrollX = 160,
                viewportWidth = 320,
                contentWidth = 900,
                itemLeft = 760,
                itemRight = 900,
            ),
        )
    }

    @Test
    fun geekPlayValueRefreshDoesNotReplaceScrollableSettingsTree() {
        val profile = LayoutCase(
            widthPixels = 1_080,
            heightPixels = 2_340,
            densityDpi = DisplayMetrics.DENSITY_XXHIGH,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 72,
            expectsColumns = false,
            expectsIconOnlyNavigation = true,
        )
        val viewContext = sizedContext(profile)
        val initial = state().let { baseline ->
            baseline.copy(
                connection = baseline.connection.copy(
                    phase = HostConnectionPhase.CONNECTED,
                    activeMethod = wirelessMethod(ProtocolId("carplay")),
                    connectEnabled = false,
                    disconnectEnabled = true,
                ),
            )
        }
        val (settingsView, _) = createSettingsView(

            viewContext = viewContext,
            initialState = initial,
        )
        settingsView.view.layoutAt(profile.widthPixels, profile.heightPixels)
        val workspace = settingsView.view.findViewById<View>(
            R.id.host_settings_workspace,
        )

        settingsView.render(
            initial.copy(
                connection = initial.connection.copy(
                    status = "Updated connection status",
                ),
                hotspotSummary = "Updated hotspot status",
            ),
        )

        assertTrue(
            workspace === settingsView.view.findViewById<View>(
                R.id.host_settings_workspace,
            ),
        )
        assertTrue(
            settingsView.view.descendants()
                .filterIsInstance<TextView>()
                .any { it.text == "Updated connection status" },
        )
        assertTrue(
            settingsView.view.descendants()
                .filterIsInstance<TextView>()
                .any { it.text == "Updated hotspot status" },
        )

        settingsView.view.findTagged("SYSTEM").performClick()
        settingsView.view.layoutAt(profile.widthPixels, profile.heightPixels)
        val settingsWorkspace = settingsView.view.findViewById<View>(
            R.id.host_settings_workspace,
        )
        val autoStart = settingsView.view.findSwitch(
            context.getString(R.string.host_settings_auto_start),
        )
        val autoStartBounds = Rect().also { autoStart.getDrawingRect(it) }
        (settingsView.view as ViewGroup).offsetDescendantRectToMyCoords(
            autoStart,
            autoStartBounds,
        )
        settingsView.render(
            initial.copy(
                draft = initial.draft.copy(
                    host = initial.draft.host.copy(
                        autoStartOnBoot = !initial.draft.host.autoStartOnBoot,
                    ),
                ),
            ),
        )
        assertTrue(
            settingsWorkspace === settingsView.view.findViewById<View>(
                R.id.host_settings_workspace,
            ),
        )
        val refreshedAutoStart = settingsView.view.findSwitch(
            context.getString(R.string.host_settings_auto_start),
        )
        val refreshedBounds = Rect().also { refreshedAutoStart.getDrawingRect(it) }
        (settingsView.view as ViewGroup).offsetDescendantRectToMyCoords(
            refreshedAutoStart,
            refreshedBounds,
        )
        assertTrue(refreshedAutoStart.isChecked)
        assertEquals(autoStartBounds, refreshedBounds)
        settingsView.close()
    }

    @Test
    fun geekPlayExposeOneSharedAppearancePreference() {
        val (settingsView, intents) = createSettingsView(

            initialState = state(HostAppearance.DARK),
        )
        settingsView.view.findTagged(
            "DISPLAY",
        ).performClick()
        val appearanceSection = settingsView.view.findSection(
            context.getString(R.string.host_settings_appearance),
        )

        listOf(
            R.string.host_settings_appearance_auto,
            R.string.host_settings_appearance_light,
            R.string.host_settings_appearance_dark,
        ).forEach { label ->
            assertNotNull(appearanceSection.findButton(context.getString(label)))
        }
        appearanceSection.findButton(
            context.getString(R.string.host_settings_appearance_light),
        ).performClick()

        assertEquals(
            HostAppearance.LIGHT,
            intents.filterIsInstance<HostSettingsCommand.ChangeHost>()
                .last()
                .value
                .appearance,
        )
        settingsView.close()
    }

    @Test
    fun firstDropdownCallbackMayAlreadyBeTheUsersNewSelection() {
        val selected = mutableListOf<String>()
        val controls = HostSettingsControls(context, geekPlayHostPalette(dark = true))
        val dropdown = controls.dropdown(
            label = "Interface",
            options = listOf("first" to "First", "second" to "Second"),
            selected = "first",
            onSelected = selected::add,
        )
        val spinner = dropdown.descendants().filterIsInstance<Spinner>().single()
        val listener = requireNotNull(spinner.onItemSelectedListener)
        listener.onItemSelected(spinner, null, 1, 1)
        listener.onItemSelected(spinner, null, 1, 1)
        listener.onItemSelected(spinner, null, 0, 0)
        assertEquals(listOf("second", "first"), selected)
        clearHostSettingsListeners(dropdown)
    }

    @Test
    fun changedDropdownStateStillAppliesWithoutReportingAUserEdit() {
        val selected = mutableListOf<String>()
        val controls = HostSettingsControls(context, geekPlayHostPalette(dark = true))
        val dropdown = controls.dropdown(
            label = "Interface",
            options = listOf("first" to "First", "second" to "Second"),
            selected = "first",
            onSelected = selected::add,
        )
        val spinner = dropdown.descendants().filterIsInstance<HostSettingsSpinner>().single()
        spinner.updateSelection(1)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, spinner.selectedItemPosition)
        assertTrue(selected.isEmpty())
        requireNotNull(spinner.onItemSelectedListener).onItemSelected(spinner, null, 0, 0)
        assertEquals(listOf("first"), selected)
        clearHostSettingsListeners(dropdown)
    }

    @Test
    @Config(qualifiers = "w360dp-h320dp-land-mdpi")
    fun choosingAThemeRecolorsTheExistingSettingsViewImmediatelyAndKeepsItsPosition() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val viewContext = activity
        val (settings, commands) = createSettingsView(viewContext, state(HostAppearance.DARK))
        val originalView = settings.view
        activity.setContentView(originalView)
        settings.view.findTagged("DISPLAY").performClick()
        settings.view.layoutAt(360, 320)
        val destination = settings.navigationDestination()
        val workspace = settings.view.findViewById<ScrollView>(R.id.host_settings_workspace)
        workspace.scrollTo(0, 60)
        val position = workspace.scrollY
        assertTrue(position > 0)
        for (appearance in listOf(HostAppearance.LIGHT, HostAppearance.DARK, HostAppearance.LIGHT)) {
            val label = if (appearance == HostAppearance.DARK) R.string.host_settings_appearance_dark else R.string.host_settings_appearance_light
            settings.view.findButton(viewContext.getString(label)).performClick()
            settings.view.layoutAt(360, 320)
            assertTrue(originalView === settings.view)
            assertEquals(geekPlayHostPalette(appearance == HostAppearance.DARK).background,
                (settings.view.background as ColorDrawable).color)
            val title = settings.view.descendants().filterIsInstance<TextView>().single {
                it.text.toString() == viewContext.getString(R.string.host_settings_appearance)
            }
            assertEquals(geekPlayHostPalette(appearance == HostAppearance.DARK).primaryText, title.currentTextColor)
            assertEquals(destination, settings.navigationDestination())
            assertEquals(position, settings.view.findViewById<ScrollView>(R.id.host_settings_workspace).scrollY)
            assertEquals(appearance, commands.filterIsInstance<HostSettingsCommand.ChangeHost>().last().value.appearance)
        }
        settings.close()
        activity.finish()
    }

    @Test
    fun automaticAndLightSelectionsRefreshEvenWhenTheyResolveToTheSameColors() {
        val (settings, _) = createSettingsView(initialState = state(HostAppearance.LIGHT))
        settings.view.findTagged("DISPLAY").performClick()
        settings.render(state(HostAppearance.AUTO))
        assertTrue(settings.view.findButton(context.getString(R.string.host_settings_appearance_auto)).isSelected)
        assertFalse(settings.view.findButton(context.getString(R.string.host_settings_appearance_light)).isSelected)
        settings.close()
    }

    @Test
    fun applyingHostThemesUpdatesHomeButKeepsTheSameShellAndVideoView() {
        val mount = com.geekplay.ui.geekplay.GeekPlayUiMountController(context)
        val shell = mount.mount(state(HostAppearance.DARK), HostVideoOutput.DIRECT_SURFACE, noOpCallbacks())
        val video = shell.videoView
        val surface = (video as ViewGroup).getChildAt(0)
        val home = HostUiState(
            settingsOpen = false, safeAreaEditorOpen = false, debugLogsEnabled = false,
            projection = testProjectionSettings(),
            connection = HostConnectionUiState(capabilities = allConnectionCapabilities()),
        )
        for (appearance in listOf(HostAppearance.LIGHT, HostAppearance.DARK, HostAppearance.LIGHT)) {
            mount.render(home, appearance)
            shell.root.layoutAt(800, 480)
            assertTrue(shell === mount.current)
            assertTrue(video === shell.videoView)
            assertTrue(surface === (shell.videoView as ViewGroup).getChildAt(0))
            val card = shell.root.findTagged(HOST_WIRED_PATH_CARD_TAG)
            val homeView = generateSequence(card as View) { it.parent as? View }
                .first { (it.background as? ColorDrawable)?.color == geekPlayHostPalette(appearance == HostAppearance.DARK).background }
            assertTrue(homeView.width > 0)
        }
        mount.close()
    }

    @Test
    fun geekPlaySupportsLightAndDarkThemes() {
        val geekPlayDark = createSettingsView(

            initialState = state(HostAppearance.DARK),
        ).first
        val geekPlayLight = createSettingsView(

            initialState = state(HostAppearance.LIGHT),
        ).first
        assertNotEquals(
            (geekPlayDark.view.background as ColorDrawable).color,
            (geekPlayLight.view.background as ColorDrawable).color,
        )

        geekPlayDark.close()
        geekPlayLight.close()
    }

    @Test
    fun hostPalettesUseMaterial3RolesWithAccessibleCoreContrast() {
        val geekPlayLight = geekPlayHostPalette(dark = false)
        val geekPlayDark = geekPlayHostPalette(dark = true)

        assertEquals(0xFF1497F5.toInt(), geekPlayLight.accent)
        assertEquals(0xFF3CBBFF.toInt(), geekPlayDark.accent)
        assertEquals(0xFFFFFFFF.toInt(), geekPlayLight.background)
        assertEquals(0xFF151515.toInt(), geekPlayDark.background)

        listOf(geekPlayLight, geekPlayDark).forEach { palette ->
            assertContrastAtLeast(palette.primaryText, palette.background, 4.5)
            assertContrastAtLeast(palette.secondaryText, palette.background, 4.5)
            assertContrastAtLeast(palette.buttonText, palette.accent, 4.5)
            assertContrastAtLeast(palette.accentSurfaceText, palette.accentSurface, 4.5)
            assertContrastAtLeast(palette.warning, palette.background, 4.5)
        }
    }

    @Test
    fun productLogoPrefersTheTransparentApplicationLogoResource() {
        val logoContext = object : ContextWrapper(context) {
            override fun getApplicationInfo(): ApplicationInfo =
                ApplicationInfo().apply {
                    logo = 123
                    icon = 456
                }
        }
        val iconFallbackContext = object : ContextWrapper(context) {
            override fun getApplicationInfo(): ApplicationInfo =
                ApplicationInfo().apply {
                    logo = 0
                    icon = 456
                }
        }

        assertEquals(123, logoContext.hostProductLogoResource())
        assertEquals(456, iconFallbackContext.hostProductLogoResource())
    }

    @Test
    fun compactHomeKeepsItsProductLogo() {
        val shortProfile = LayoutCase(
            widthPixels = 320,
            heightPixels = 432,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.HORIZONTAL,
            expectedRailWidthDp = null,
            expectsColumns = false,
        )
        val shortContext = sizedContext(shortProfile)
        val geekPlay = GeekPlayWaitingUi(
            shortContext,
            productDisplayName = productIdentity.displayName,
            onOpenSettings = {},
        )
        geekPlay.view.layoutAt(shortProfile.widthPixels, shortProfile.heightPixels)
        val geekPlayLogo = geekPlay.view.productLogo(shortContext)
        assertEquals(shortContext.dp(28), geekPlayLogo.width)
        assertEquals(shortContext.dp(28), geekPlayLogo.height)

        geekPlay.close()
    }

    @Test
    fun idleHomesChooseProtocolBeforePresentingItsConnectionPaths() {
        val waiting: HostWaitingUi = GeekPlayWaitingUi(
                context = context,
                onOpenSettings = {},
            )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                connection = HostConnectionUiState(
                    capabilities = allConnectionCapabilities(),
                    status = "Ready",
                ),
            ),
        )
        waiting.view.layoutAt(1_080, 1_920)

        val action = waiting.view.descendants()
            .filterIsInstance<Button>()
            .single {
                it.contentDescription ==
                    context.getString(R.string.host_settings_refresh_devices)
            }
        val firstProtocol = waiting.view.findTagged(ProtocolId("carplay").value)

        assertTrue(
            "GeekPlay must choose the protocol before presenting its connection paths",
            firstProtocol.topIn(waiting.view) < action.topIn(waiting.view),
        )
        assertFalse(
            "GeekPlay should not repeat an idle-state eyebrow on the connection card",
            waiting.view.descendants()
                .filterIsInstance<TextView>()
                .any {
                    it.visibility == View.VISIBLE &&
                        it.text.toString().equals(
                            context.getString(R.string.host_settings_next_connection),
                            ignoreCase = true,
                        )
                },
        )
        waiting.close()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun honorLandscapeKeepsWiredAndWirelessPathsVisibleTogether() {
        val profile = LayoutCase(
            widthPixels = 2_340,
            heightPixels = 1_080,
            densityDpi = DisplayMetrics.DENSITY_XXHIGH,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 72,
            expectsColumns = false,
            expectsIconOnlyNavigation = true,
        )
        val viewContext = sizedContext(profile)
        var settingsOpened = false
        val waiting = GeekPlayWaitingUi(
            context = viewContext,
            onOpenSettings = { settingsOpened = true },
        )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                connection = HostConnectionUiState(
                    capabilities = allConnectionCapabilities(),
                    status = "Ready",
                ),
            ),
        )
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)

        val wired = waiting.view.descendants()
            .filterIsInstance<TextView>()
            .single { it.text == viewContext.getString(R.string.host_ui_wired_connection) }
        val wireless = waiting.view.descendants()
            .filterIsInstance<TextView>()
            .single { it.text == viewContext.getString(R.string.host_ui_wireless_connection) }
        val selectedProtocol = waiting.view.findTagged(ProtocolId("carplay").value)
        val brand = waiting.view.descendants()
            .filterIsInstance<TextView>()
            .single { it.text == "GeekPlay" }
        val wiredCard = waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG)
        val wirelessCard = waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG)
        val settings = waiting.view.descendants()
            .filterIsInstance<ImageButton>()
            .single {
                it.contentDescription ==
                    viewContext.getString(R.string.host_ui_open_connection_settings)
            }

        assertEquals(View.VISIBLE, wired.visibility)
        assertEquals(View.VISIBLE, wireless.visibility)
        assertTrue(wireless.leftIn(waiting.view) < wired.leftIn(waiting.view))
        // Brand, protocol and settings share one toolbar row, so the two paths get the whole
        // remaining width instead of sharing it with a protocol rail.
        assertTrue(brand.rightIn(waiting.view) < selectedProtocol.leftIn(waiting.view))
        assertTrue(selectedProtocol.rightIn(waiting.view) < settings.leftIn(waiting.view))
        assertTrue(selectedProtocol.topIn(waiting.view) < brand.bottomIn(waiting.view))
        assertTrue(brand.topIn(waiting.view) < selectedProtocol.bottomIn(waiting.view))
        assertTrue(
            "The toolbar must not consume a quarter of the ultrawide home",
            wirelessCard.leftIn(waiting.view) <= profile.widthPixels * 0.05f,
        )
        assertEquals(wiredCard.topIn(waiting.view), wirelessCard.topIn(waiting.view))
        assertEquals(wiredCard.bottomIn(waiting.view), wirelessCard.bottomIn(waiting.view))
        assertTrue(
            kotlin.math.abs(wiredCard.measuredWidth - wirelessCard.measuredWidth) <= 1,
        )
        assertTrue(wiredCard.measuredHeight > 0)
        assertTrue(wirelessCard.measuredHeight > 0)
        settings.performClick()
        assertTrue(settingsOpened)
        waiting.close()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun ultraWideHomeUsesToolbarAlignedPathsAndContentSizedActions() {
        val profile = LayoutCase(
            widthPixels = 1_920,
            heightPixels = 720,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 160,
            expectsColumns = true,
        )
        val viewContext = sizedContext(profile)
        val commands = mutableListOf<HostConnectionCommand>()
        var settingsOpened = false
        var pairRequests = 0
        val waiting = GeekPlayWaitingUi(
            context = viewContext,
            homeStyle = HostHomeStyle.VEHICLE,
            onOpenSettings = { settingsOpened = true },
            onConnectionCommand = commands::add,
            onSetupAction = { action ->
                assertEquals(
                    HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS,
                    action,
                )
                pairRequests++
            },
        )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                connection = HostConnectionUiState(
                    capabilities = allConnectionCapabilities(
                        setupAction =
                            HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS,
                    ),
                    status = "Ready",
                ),
            ),
        )
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)

        val wiredCard = waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG)
        val wirelessCard = waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG)
        val primaryAction = waiting.view.descendants()
            .filterIsInstance<Button>()
            .single {
                it.contentDescription ==
                    viewContext.getString(R.string.host_settings_refresh_devices)
            }
        val protocol = waiting.view.findTagged(ProtocolId("carplay").value)
        val settings = waiting.view.descendants().filterIsInstance<ImageButton>().single {
            it.contentDescription == viewContext.getString(R.string.host_ui_open_connection_settings)
        }
        val wiredTitle = wiredCard.descendants().filterIsInstance<TextView>().single {
            it.text == viewContext.getString(R.string.host_ui_wired_connection)
        }
        val wirelessTitle = wirelessCard.descendants().filterIsInstance<TextView>().single {
            it.text == viewContext.getString(R.string.host_ui_wireless_connection)
        }
        val explanation = wirelessCard.descendants().filterIsInstance<TextView>().first {
            it.text == viewContext.getString(R.string.host_ui_refresh_devices_help) &&
                it.visibility == View.VISIBLE
        }
        // Test useful relationships, not the arbitrary sizes of two empty boxes.
        assertNotNull(wiredCard.background)
        assertNotNull(wirelessCard.background)
        assertEquals(wiredTitle.topIn(waiting.view), wirelessTitle.topIn(waiting.view))
        assertTrue(protocol.bottomIn(waiting.view) < wiredTitle.topIn(waiting.view))
        assertTrue(settings.bottomIn(waiting.view) < wirelessTitle.topIn(waiting.view))
        assertTrue(kotlin.math.abs(
            protocol.topIn(waiting.view) + protocol.height / 2 -
                (settings.topIn(waiting.view) + settings.height / 2),
        ) <= 4)
        assertTrue(kotlin.math.abs(wirelessCard.width - wiredCard.width) <= 1)
        assertEquals(wirelessCard.height, wiredCard.height)
        assertEquals(28, profile.heightPixels - wiredCard.bottomIn(waiting.view))
        assertTrue(wirelessCard.leftIn(waiting.view) < wiredCard.leftIn(waiting.view))
        assertEquals(272, primaryAction.width)
        assertEquals(60, primaryAction.height)
        assertTrue(explanation.bottomIn(waiting.view) <= primaryAction.topIn(waiting.view))
        assertTrue(primaryAction.bottomIn(waiting.view) < profile.heightPixels - 48)
        val pair = waiting.view.findButton(viewContext.getString(R.string.host_ui_pair_phone))
        assertEquals(primaryAction.width, pair.width)
        assertEquals(primaryAction.height, pair.height)
        pair.performClick()
        assertEquals(1, pairRequests)
        assertTrue(commands.isEmpty())
        assertEquals(pair.topIn(waiting.view), primaryAction.topIn(waiting.view))
        assertTrue(pair.rightIn(waiting.view) < primaryAction.leftIn(waiting.view))
        assertTrue(pair.bottomIn(waiting.view) >= wirelessCard.bottomIn(waiting.view) - 44)
        assertTrue(primaryAction.bottomIn(waiting.view) >= wirelessCard.bottomIn(waiting.view) - 44)
        primaryAction.performClick()
        assertEquals(
            HostConnectionCommand.RefreshCandidates(wirelessMethod(ProtocolId("carplay"))),
            commands.single(),
        )
        settings.performClick()
        assertTrue(settingsOpened)
        waiting.close()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun ultraWideHomeDoesNotAssumeEverySelectableDeviceUsesBluetoothPairing() {
        val profile = LayoutCase(
            widthPixels = 1_920,
            heightPixels = 720,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 160,
            expectsColumns = true,
        )
        val viewContext = sizedContext(profile)
        val protocol = ProtocolId("android-auto")
        val method = ConnectionMethodKey(protocol, ConnectionMethodId("wireless"))
        val commands = mutableListOf<HostConnectionCommand>()
        val setupActions = mutableListOf<HostConnectionSetupAction>()
        val waiting = GeekPlayWaitingUi(
            context = viewContext,
            onOpenSettings = {},
            onConnectionCommand = commands::add,
            onSetupAction = setupActions::add,
        )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = ProjectionSettings(
                    selectedProtocol = protocol,
                    selectedMethodByProtocol = mapOf(protocol to method.method),
                ),
                connection = HostConnectionUiState(
                    capabilities = listOf(
                        testHostConnectionCapability(
                            protocol = protocol,
                            kind = ConnectionMethodKind.WIRELESS,
                            available = true,
                            methodKey = method,
                            initiation = ConnectionInitiation.SELECT_DEVICE,
                            protocolDisplayName = "Android Auto",
                            connectionDisplayName = "Wireless Android Auto",
                        ),
                    ),
                ),
            ),
        )
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)

        assertTrue(
            waiting.view.descendants().filterIsInstance<Button>().none {
                it.visibility == View.VISIBLE &&
                    it.text == viewContext.getString(R.string.host_ui_pair_phone)
            },
        )
        waiting.view.findButton(
            viewContext.getString(R.string.host_settings_refresh_devices),
        ).performClick()
        assertEquals(listOf(HostConnectionCommand.RefreshCandidates(method)), commands)
        assertTrue(setupActions.isEmpty())
        waiting.close()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun ultraWideFailureKeepsItsFailureCopyInsteadOfOfferingPairing() {
        val profile = LayoutCase(
            widthPixels = 1_920,
            heightPixels = 720,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 160,
            expectsColumns = true,
        )
        val viewContext = sizedContext(profile)
        val setupActions = mutableListOf<HostConnectionSetupAction>()
        val waiting = GeekPlayWaitingUi(
            context = viewContext,
            onOpenSettings = {},
            onSetupAction = setupActions::add,
        )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                connection = HostConnectionUiState(
                    phase = HostConnectionPhase.FAILED,
                    status = "This phone is unsupported",
                    problem = com.geekplay.projection.ProjectionProblem(
                        protocolId = ProtocolId("carplay"),
                        category = com.geekplay.projection.ProjectionProblemCategory.PROTOCOL,
                        diagnosticCode = "protocol.phone-unsupported",
                        retryable = false,
                    ),
                    capabilities = allConnectionCapabilities(
                        setupAction =
                            HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS,
                    ),
                ),
            ),
        )
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)

        assertTrue(waiting.view.visibleText().contains("This phone is unsupported"))
        assertTrue(
            waiting.view.descendants().filterIsInstance<Button>().none {
                it.visibility == View.VISIBLE &&
                    it.text == viewContext.getString(R.string.host_ui_pair_phone)
            },
        )
        assertTrue(setupActions.isEmpty())
        waiting.close()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun ultraWideDiscoveryFailureKeepsRetryCopyInsteadOfOfferingPairing() {
        val profile = LayoutCase(
            widthPixels = 1_920,
            heightPixels = 720,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 160,
            expectsColumns = true,
        )
        val viewContext = sizedContext(profile)
        val method = wirelessMethod(ProtocolId("carplay"))
        val commands = mutableListOf<HostConnectionCommand>()
        val setupActions = mutableListOf<HostConnectionSetupAction>()
        val waiting = GeekPlayWaitingUi(
            context = viewContext,
            onOpenSettings = {},
            onConnectionCommand = commands::add,
            onSetupAction = setupActions::add,
        )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                connection = HostConnectionUiState(
                    capabilities = allConnectionCapabilities(
                        setupAction =
                            HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS,
                    ),
                    discovery = HostConnectionDiscoveryUiState(
                        failedMethods = setOf(method),
                    ),
                    status = "Ready",
                ),
            ),
        )
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)

        assertTrue(
            waiting.view.visibleText().contains(
                viewContext.getString(R.string.host_ui_wireless_device_refresh_failed),
            ),
        )
        assertTrue(
            waiting.view.visibleText().contains(
                viewContext.getString(R.string.host_ui_wireless_device_refresh_failed_help),
            ),
        )
        assertTrue(
            waiting.view.descendants().filterIsInstance<Button>().none {
                it.visibility == View.VISIBLE &&
                    it.text == viewContext.getString(R.string.host_ui_pair_phone)
            },
        )
        waiting.view.findButton(
            viewContext.getString(R.string.host_settings_refresh_devices),
        ).performClick()
        assertEquals(listOf(HostConnectionCommand.RefreshCandidates(method)), commands)
        assertTrue(setupActions.isEmpty())
        waiting.close()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun ultraWideRetainedDeviceStillShowsDiscoveryFailureCopy() {
        val profile = LayoutCase(
            widthPixels = 1_920,
            heightPixels = 720,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 160,
            expectsColumns = true,
        )
        val viewContext = sizedContext(profile)
        val method = wirelessMethod(ProtocolId("carplay"))
        val candidate = HostWirelessProjectionCandidate(
            id = "phone",
            name = "Driver phone",
            detail = "Paired",
            methodKey = method,
        )
        val commands = mutableListOf<HostConnectionCommand>()
        val waiting = GeekPlayWaitingUi(
            context = viewContext,
            onOpenSettings = {},
            onConnectionCommand = commands::add,
        )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                connection = HostConnectionUiState(
                    capabilities = allConnectionCapabilities(),
                    discovery = HostConnectionDiscoveryUiState(
                        candidates = listOf(candidate),
                        selectedCandidateIds = mapOf(method to candidate.id),
                        failedMethods = setOf(method),
                    ),
                    status = "Ready",
                ),
            ),
        )
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)

        val visible = waiting.view.visibleText()
        assertTrue(
            visible.contains(
                viewContext.getString(R.string.host_ui_wireless_device_refresh_failed),
            ),
        )
        waiting.view.findButton(
            viewContext.getString(R.string.host_ui_connect_now),
        ).performClick()
        assertEquals(
            listOf(HostConnectionCommand.Start(method, candidate.id)),
            commands,
        )
        waiting.close()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wideHomeSurvivesPhaseAndViewportChangesWithoutLosingActionsOrHelp() {
        val profile = LayoutCase(
            widthPixels = 1_920,
            heightPixels = 720,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.HORIZONTAL,
            expectedRailWidthDp = null,
            expectsColumns = true,
        )
        val viewContext = sizedContext(profile)
        val commands = mutableListOf<HostConnectionCommand>()
        var retries = 0
        val waiting = GeekPlayWaitingUi(
            context = viewContext,
            homeStyle = HostHomeStyle.VEHICLE,
            onOpenSettings = {},
            onRetryConnection = { retries++ },
            onConnectionCommand = commands::add,
        )
        for (protocol in listOf(ProtocolId("carplay"), ProtocolId("carlife"))) {
            val method = wirelessMethod(protocol)
            val candidate = HostWirelessProjectionCandidate("phone", "Driver phone", "Paired", method)
            val ready = HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(selectedProtocol = protocol),
                connection = HostConnectionUiState(
                    capabilities = allConnectionCapabilities(),
                    discovery = HostConnectionDiscoveryUiState(candidates = listOf(candidate)),
                ),
            )
            for ((width, height) in listOf(1_920 to 720, 720 to 1_920, 800 to 400, 1_920 to 720)) {
                waiting.render(ready)
                waiting.view.layoutAt(width, height)
                val connect = waiting.view.findButton(
                    viewContext.getString(R.string.host_ui_connect_now),
                )
                assertTrue(connect.isEnabled)
                assertTrue(connect.width > 0)
                connect.performClick()
                assertEquals(HostConnectionCommand.Start(method, candidate.id), commands.last())

                val failed = ready.copy(connection = ready.connection.copy(
                    phase = HostConnectionPhase.FAILED,
                    activeMethod = method,
                    status = "Phone unavailable",
                    retryAvailable = true,
                    disconnectEnabled = true,
                ))
                waiting.render(failed)
                waiting.view.layoutAt(width, height)
                waiting.view.findButton(viewContext.getString(R.string.host_ui_retry_connection))
                    .performClick()
                waiting.view.findButton(viewContext.getString(R.string.host_settings_disconnect))
                    .performClick()
                assertEquals(HostConnectionCommand.Disconnect, commands.last())
                assertTrue(waiting.view.visibleText().contains("Phone unavailable"))
                if (width == 1_920) {
                    val retry = waiting.view.findButton(
                        viewContext.getString(R.string.host_ui_retry_connection),
                    )
                    assertEquals(
                        "protocol=$protocol viewport=${waiting.view.width}x${waiting.view.height} " +
                            "density=${viewContext.resources.displayMetrics.density} " +
                            "params=${retry.layoutParams.width}",
                        272,
                        retry.width,
                    )
                    assertTrue(retry.bottomIn(waiting.view) < height)
                    val help = waiting.view.descendants().filterIsInstance<TextView>().first {
                        it.text == viewContext.getString(R.string.host_ui_manual_retry_help) &&
                            it.visibility == View.VISIBLE
                    }
                    assertTrue(help.bottomIn(waiting.view) <= retry.topIn(waiting.view))
                }
            }
        }
        assertEquals(8, retries)
        waiting.close()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun ultraWideActiveUsbPathDoesNotClaimToBeWireless() {
        val profile = LayoutCase(
            widthPixels = 1_920,
            heightPixels = 720,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 160,
            expectsColumns = true,
        )
        val viewContext = sizedContext(profile)
        val usb = ConnectionMethodKey(
            ProtocolId("carplay"),
            ConnectionMethodId("usb"),
        )
        val waiting = GeekPlayWaitingUi(
            context = viewContext,
            onOpenSettings = {},
        )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                connection = HostConnectionUiState(
                    phase = HostConnectionPhase.CONNECTING,
                    activeMethod = usb,
                    status = "Connecting by USB",
                    connectEnabled = false,
                    disconnectEnabled = true,
                    capabilities = allConnectionCapabilities(),
                ),
            ),
        )
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)

        assertTrue(
            waiting.view.descendants().filterIsInstance<TextView>().any {
                it.effectivelyVisible() &&
                    it.text == "Wired CarPlay" &&
                    it.contentDescription == "Wired CarPlay"
            },
        )
        assertTrue(
            waiting.view.descendants().filterIsInstance<TextView>().none {
                it.effectivelyVisible() &&
                    it.contentDescription ==
                    viewContext.getString(R.string.host_ui_wireless_connection)
            },
        )
        assertFalse(waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG).effectivelyVisible())
        waiting.close()
    }

    @Test
    fun displaySummaryNamesAppearanceAndProtocolLayout() {
        val english = localizedContext(Locale.ENGLISH)
            .getString(R.string.host_settings_summary_display)
        val chinese = localizedContext(Locale.SIMPLIFIED_CHINESE)
            .getString(R.string.host_settings_summary_display)

        assertTrue(english.contains("Appearance"))
        assertTrue(english.contains("protocol layout"))
        assertTrue(chinese.contains("外观主题"))
        assertTrue(chinese.contains("协议布局"))
    }

    @Test
    fun manualConnectionFailureShowsOneExplicitRetryActionOnGeekPlayHome() {
        var retries = 0
        val waiting: HostWaitingUi = GeekPlayWaitingUi(
                context = context,
                onOpenSettings = {},
                onRetryConnection = { retries += 1 },
            )
        waiting.render(
            HostUiState(
                connection = HostConnectionUiState(
                    phase = HostConnectionPhase.FAILED,
                    status = "Wi-Fi P2P is busy",
                    retryAvailable = true,
                    capabilities = allConnectionCapabilities(),
                ),
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
            ),
        )

        val retry = waiting.view.descendants()
            .filterIsInstance<Button>()
            .single {
                it.contentDescription ==
                    context.getString(R.string.host_ui_retry_connection)
            }
        assertEquals(View.VISIBLE, retry.visibility)
        retry.performClick()
        assertEquals(1, retries)
        waiting.close()
    }

    @Test
    fun shippedShellsRevealTheReturnButtonOnATapDuringProjection() {
        var settingsRequests = 0
        val connectionCommands = mutableListOf<HostUiCommand>()
        val settingsView = createSettingsView().first
        val callbacks = HostUiCallbacks(
            onTouch = { _, _ -> false },
            onOpenSettings = { settingsRequests += 1 },
            onRetryConnection = {},
            onLayoutSizeChanged = { _, _ -> },
            commands = collectingCommands(connectionCommands),
        )
        val shell = GeekPlayHostUiShell(
            context = context,
            productIdentity = productIdentity,
            settingsView = settingsView,
            callbacks = callbacks,
            palette = geekPlayHostPalette(dark = true),
            videoOutput = HostVideoOutput.TEXTURE,
        )
        shell.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                connection = HostConnectionUiState(
                    phase = HostConnectionPhase.CONNECTED,
                    status = "Projected",
                    capabilities = allConnectionCapabilities(),
                ),
            ),
        )

        shell.root.layoutAt(360, 640)
        tapProjection(shell.root)
        val visibleReturn = shell.root.descendants()
            .filterIsInstance<ImageButton>()
            .single {
                it.contentDescription ==
                    context.getString(R.string.host_ui_return_to_geekplay) &&
                    it.visibility == View.VISIBLE
            }
        visibleReturn.performClick()

        assertEquals(0, settingsRequests)
        assertEquals(listOf(HostConnectionCommand.OpenConnectionStatus), connectionCommands)
        shell.close()
    }

    @Test
    fun shippedShellsExplainMutedAndroidMediaWithoutChangingIt() {
        val settingsView = createSettingsView().first
        val shell = GeekPlayHostUiShell(
            context = context,
            productIdentity = productIdentity,
            settingsView = settingsView,
            callbacks = HostUiCallbacks(
                onTouch = { _, _ -> false },
                onOpenSettings = {},
                onRetryConnection = {},
                onLayoutSizeChanged = { _, _ -> },
                commands = collectingCommands(mutableListOf()),
            ),
            palette = geekPlayHostPalette(dark = true),
            videoOutput = HostVideoOutput.TEXTURE,
        )
        shell.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                connection = HostConnectionUiState(
                    phase = HostConnectionPhase.CONNECTED,
                    status = "Projected",
                    capabilities = allConnectionCapabilities(),
                ),
                mediaMuted = true,
            ),
        )
        shell.root.layoutAt(360, 640)

        tapProjection(shell.root)
        val notice = shell.root.descendants()
            .filterIsInstance<TextView>()
            .single {
                it.text.contains(context.getString(R.string.host_ui_media_muted)) &&
                    it.visibility == View.VISIBLE
            }
        assertTrue(
            notice.text.contains(
                context.getString(R.string.host_ui_media_muted_description),
            ),
        )
        val returnButton = shell.root.descendants()
            .filterIsInstance<ImageButton>()
            .single {
                it.contentDescription ==
                    context.getString(R.string.host_ui_return_to_geekplay) &&
                    it.visibility == View.VISIBLE
            }
        assertTrue(notice.rightIn(shell.root) <= returnButton.leftIn(shell.root))
        assertTrue(notice.leftIn(shell.root) >= 0)

        shell.render(
            HostUiState(
                settingsOpen = true,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                mediaMuted = true,
            ),
        )
        assertEquals(View.GONE, notice.visibility)
        shell.close()
    }

    @Test
    fun geekPlayHomeEmitsOneAtomicProjectionStartCommand() {
        val intents = mutableListOf<HostConnectionCommand>()
        val waiting: HostWaitingUi = GeekPlayWaitingUi(
                context = context,
                onOpenSettings = {},
                onConnectionCommand = intents::add,
            )
        val projection = testProjectionSettings(
            selectedProtocol = ProtocolId("carlife"),
            selectedMethodByProtocol = mapOf(
                ProtocolId("carplay") to ConnectionMethodId("bluetooth-bootstrap"),
                ProtocolId("carlife") to ConnectionMethodId("wifi-direct"),
            ),
        )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = projection,
                connection = (HostConnectionUiState(
                    discovery = HostConnectionDiscoveryUiState(
                        candidates = listOf(
                            HostWirelessProjectionCandidate(
                                "phone",
                                "Phone",
                                "Paired",
                                wirelessMethod(ProtocolId("carlife")),
                            ),
                        ),
                        selectedCandidateIds = mapOf(
                            wirelessMethod(ProtocolId("carlife")) to "phone",
                        ),
                    ),
                    capabilities = allConnectionCapabilities(),
                )).copy(status = "Ready"),
            ),
        )

        waiting.view.descendants()
            .filterIsInstance<Button>()
            .single {
                it.contentDescription == context.getString(
                    R.string.host_ui_start_connection,
                    "Wireless CarLife",
                )
            }
            .performClick()

        assertEquals(
            listOf(
                HostConnectionCommand.Start(
                    wirelessMethod(ProtocolId("carlife")),
                    "phone",
                ),
            ),
            intents,
        )
        waiting.close()
    }

    @Test
    fun shippedHomesScopeCarLifeSelectionToTheExactWirelessMethod() {
        val wifiDirect = wirelessMethod(ProtocolId("carlife"))
        val hotspot = ConnectionMethodKey(
            ProtocolId("carlife"),
            ConnectionMethodId("hotspot"),
        )
        val intents = mutableListOf<HostConnectionCommand>()
        val waiting: HostWaitingUi = GeekPlayWaitingUi(
                context = context,
                onOpenSettings = {},
                onConnectionCommand = intents::add,
            )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(
                    selectedProtocol = ProtocolId("carlife"),
                    selectedMethodByProtocol = mapOf(
                        ProtocolId("carplay") to
                            ConnectionMethodId("bluetooth-bootstrap"),
                        ProtocolId("carlife") to ConnectionMethodId("wifi-direct"),
                    ),
                ),
                connection = (HostConnectionUiState(
                    discovery = HostConnectionDiscoveryUiState(
                        candidates = listOf(
                            HostWirelessProjectionCandidate(
                                "phone",
                                "Phone",
                                "Paired",
                                wifiDirect,
                            ),
                        ),
                    ),
                    capabilities = allConnectionCapabilities() +
                        testHostConnectionCapability(
                            protocol = ProtocolId("carlife"),
                            kind = ConnectionMethodKind.WIRELESS,
                            available = true,
                            methodKey = hotspot,
                            initiation = ConnectionInitiation.WAIT_FOR_PHONE,
                            protocolDisplayName = "CarLife",
                        ),
                )).copy(status = "Ready"),
            ),
        )

        assertTrue(waiting.view.descendants().none { it is Spinner && it.tag == HOST_CANDIDATE_DROPDOWN_TAG })
        assertTrue(waiting.view.descendants().filterIsInstance<TextView>().any { it.text == "Phone" })
        assertEquals(
            emptyList<HostConnectionCommand>(),
            intents,
        )

        assertTrue(
            waiting.view.descendants()
                .none { it.visibility == View.VISIBLE && it.tag == hotspot },
        )
        assertTrue(intents.isEmpty())
        waiting.close()
    }

    @Test
    fun shippedHomesRefreshWirelessDropdownWithoutReplacingIt() {
        val method = wirelessMethod(ProtocolId("carlife"))
        val projection = testProjectionSettings(
            selectedProtocol = method.protocol,
            selectedMethodByProtocol = mapOf(
                ProtocolId("carplay") to ConnectionMethodId("bluetooth-bootstrap"),
                method.protocol to method.method,
            ),
        )
        val first = HostWirelessProjectionCandidate(
            id = "phone-a",
            name = "First phone",
            detail = "Remembered",
            methodKey = method,
        )
        val second = HostWirelessProjectionCandidate(
            id = "phone-b",
            name = "Second phone",
            detail = "Remembered",
            methodKey = method,
        )
        val commands = mutableListOf<HostConnectionCommand>()
        val waiting: HostWaitingUi = GeekPlayWaitingUi(
                context = context,
                onOpenSettings = {},
                onConnectionCommand = commands::add,
            )
        val initial = HostUiState(
            settingsOpen = false,
            safeAreaEditorOpen = false,
            debugLogsEnabled = false,
            projection = projection,
            connection = HostConnectionUiState(
                status = "Ready",
                capabilities = allConnectionCapabilities(),
                discovery = HostConnectionDiscoveryUiState(
                    candidates = listOf(first, second),
                    selectedCandidateIds = mapOf(method to first.id),
                ),
            ),
        )
        waiting.render(initial)
        val protocolButton = waiting.view.descendants()
            .filterIsInstance<Button>()
            .single { it.tag == method.protocol.value }
        val selector = waiting.view.descendants()
            .filterIsInstance<Spinner>()
            .single { it.tag == HOST_CANDIDATE_DROPDOWN_TAG }

        waiting.render(
            initial.copy(
                connection = initial.connection.copy(
                    discovery = HostConnectionDiscoveryUiState(
                        candidates = listOf(
                            first.copy(name = "Renamed first"),
                            second.copy(name = "Selected second", detail = "Nearby"),
                        ),
                        selectedCandidateIds = mapOf(method to second.id),
                    ),
                ),
            ),
        )

        assertEquals(
            selector,
            waiting.view.descendants()
                .filterIsInstance<Spinner>()
                .single { it.tag == HOST_CANDIDATE_DROPDOWN_TAG },
        )
        assertEquals(
            protocolButton,
            waiting.view.descendants()
                .filterIsInstance<Button>()
                .single { it.tag == method.protocol.value },
        )
        assertEquals("Selected second · Nearby", selector.selectedItem.toString())
        selector.onItemSelectedListener!!.onItemSelected(selector, null, 0, 0L)
        assertEquals(
            HostConnectionCommand.SelectCandidate(method, first.id),
            commands.single(),
        )
        waiting.close()
    }

    @Test
    fun shippedHomesOfferDeviceRefreshWhenNoPhoneIsAvailable() {
        val method = wirelessMethod(ProtocolId("carplay"))
        val commands = mutableListOf<HostConnectionCommand>()
        val waiting: HostWaitingUi = GeekPlayWaitingUi(
                context = context,
                onOpenSettings = {},
                onConnectionCommand = commands::add,
            )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                connection = HostConnectionUiState(
                    status = "Waiting",
                    capabilities = allConnectionCapabilities(),
                ),
            ),
        )
        val refresh = waiting.view.descendants()
            .filterIsInstance<Button>()
            .single {
                it.contentDescription ==
                    context.getString(R.string.host_settings_refresh_devices)
            }

        assertTrue(
            waiting.view.descendants()
                .filterIsInstance<Spinner>()
                .none { it.tag == HOST_CANDIDATE_DROPDOWN_TAG },
        )
        assertTrue(
            waiting.view.descendants()
                .filterIsInstance<TextView>()
                .none {
                    it.visibility == View.VISIBLE &&
                        it.text ==
                        context.getString(R.string.host_ui_choose_wireless_device)
                },
        )
        assertTrue(refresh.isEnabled)
        refresh.performClick()
        assertEquals(
            HostConnectionCommand.RefreshCandidates(method),
            commands.single(),
        )
        waiting.close()
    }

    @Test
    fun shippedHomesDoNotOfferUnavailableProtocolsAsActions() {
        val unavailable = ProtocolId("hicar")
        val unavailableMethod = wirelessMethod(unavailable)
        val projection = testProjectionSettings(
            selectedMethodByProtocol = mapOf(
                ProtocolId("carplay") to ConnectionMethodId("bluetooth-bootstrap"),
                ProtocolId("carlife") to ConnectionMethodId("wifi-direct"),
                unavailable to unavailableMethod.method,
            ),
        )
        val capabilities = allConnectionCapabilities() +
            testHostConnectionCapability(
                protocol = unavailable,
                kind = ConnectionMethodKind.WIRELESS,
                available = false,
                unavailableReason = "HiCar is not available on this head unit.",
                methodKey = unavailableMethod,
            )
        val commands = mutableListOf<HostConnectionCommand>()
        val waiting: HostWaitingUi = GeekPlayWaitingUi(
                context = context,
                onOpenSettings = {},
                onConnectionCommand = commands::add,
            )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = projection,
                connection = HostConnectionUiState(
                    status = "Ready",
                    capabilities = capabilities,
                ),
            ),
        )

        val unavailableButton = waiting.view.descendants()
            .filterIsInstance<Button>()
            .single { it.tag == unavailable.value }
        assertFalse(unavailableButton.isEnabled)
        commands.clear()
        unavailableButton.performClick()
        assertTrue(commands.isEmpty())
        waiting.close()
    }

    @Test
    fun unavailableWirelessMethodDoesNotExposeDeviceDiscoveryActions() {
        val method = wirelessMethod(ProtocolId("carplay"))
        val initial = state().copy(
            connection = HostConnectionUiState(
                capabilities = allConnectionCapabilities().map { capability ->
                    if (capability.methodKey == method) {
                        capability.copy(
                            available = false,
                            unavailableReason = "Bluetooth is disabled.",
                        )
                    } else {
                        capability
                    }
                },
            ),
        )
        val (settingsView, intents) = createSettingsView(

            initialState = initial,
        )

        assertTrue(
            settingsView.view.descendants()
                .filterIsInstance<Spinner>()
                .none { it.tag == HOST_CANDIDATE_DROPDOWN_TAG },
        )
        assertTrue(
            settingsView.view.descendants()
                .filterIsInstance<Button>()
                .none { it.text == context.getString(R.string.host_settings_refresh_devices) },
        )
        assertTrue(
            settingsView.view.descendants()
                .filterIsInstance<Button>()
                .none {
                    it.text == context.getString(R.string.host_ui_connect_now)
                },
        )
        assertTrue(intents.isEmpty())
        settingsView.close()
    }

    @Test
    fun shippedHomesPresentUsbAndWirelessAsParallelProtocolPaths() {
        val protocol = ProtocolId("android-auto")
        val usb = ConnectionMethodKey(protocol, ConnectionMethodId("usb"))
        val wireless = ConnectionMethodKey(protocol, ConnectionMethodId("wireless"))
        val intents = mutableListOf<HostConnectionCommand>()
        val waiting: HostWaitingUi = GeekPlayWaitingUi(
                context = context,
                onOpenSettings = {},
                onConnectionCommand = intents::add,
            )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = ProjectionSettings(
                    selectedProtocol = protocol,
                    selectedMethodByProtocol = mapOf(protocol to usb.method),
                ),
                connection = HostConnectionUiState(
                    status = "Waiting",
                    capabilities = listOf(
                        testHostConnectionCapability(
                            protocol = protocol,
                            kind = ConnectionMethodKind.USB,
                            available = true,
                            methodKey = usb,
                            initiation = ConnectionInitiation.USB_ATTACH,
                            protocolDisplayName = "Android Auto",
                            methodDisplayName = "USB",
                            connectionDisplayName = "Wired Android Auto",
                        ),
                        testHostConnectionCapability(
                            protocol = protocol,
                            kind = ConnectionMethodKind.WIRELESS,
                            available = true,
                            methodKey = wireless,
                            initiation = ConnectionInitiation.SELECT_DEVICE,
                            protocolDisplayName = "Android Auto",
                            methodDisplayName = "Wireless",
                            connectionDisplayName = "Wireless Android Auto",
                        ),
                    ),
                ),
            ),
        )

        assertFalse(
            waiting.view.descendants()
                .filterIsInstance<TextView>()
                .any {
                    it.visibility == View.VISIBLE &&
                    it.text.toString() == "Connection method"
                },
        )
        assertTrue(
            waiting.view.descendants()
                .filterIsInstance<TextView>()
                .any { it.text == context.getString(R.string.host_ui_no_wireless_devices) },
        )
        assertTrue(intents.isEmpty())
        waiting.close()
    }

    @Test
    fun geekPlayHomeLocksConnectionChoicesWhileRuntimeIsOwned() {
        val intents = mutableListOf<HostConnectionCommand>()
        val waiting: HostWaitingUi = GeekPlayWaitingUi(
                context = context,
                onOpenSettings = {},
                onConnectionCommand = intents::add,
            )
        waiting.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                                    connection = (HostConnectionUiState(
                    phase = HostConnectionPhase.CONNECTING,
                    connectEnabled = false,
                    disconnectEnabled = true,
                    capabilities = allConnectionCapabilities(),
                )).copy(status = "Connecting"),
            ),
        )

        assertFalse(
            waiting.view.findTagged(ProtocolId("carplay").value).isEnabled,
        )
        assertFalse(
            waiting.view.descendants()
                .filterIsInstance<Button>()
                .single {
                    it.contentDescription ==
                        context.getString(R.string.host_ui_connecting)
                }
                .isEnabled,
        )
        assertTrue(
            waiting.view.descendants()
                .filterIsInstance<TextView>()
                .any {
                    it.contentDescription ==
                        context.getString(R.string.host_ui_wired_connection)
                },
        )
        val cancel = waiting.view.descendants()
            .filterIsInstance<Button>()
            .single {
                it.contentDescription ==
                    context.getString(R.string.host_ui_cancel_connection)
            }
        assertEquals(View.VISIBLE, cancel.visibility)
        cancel.performClick()
        assertEquals(listOf(HostConnectionCommand.Disconnect), intents)
        waiting.close()
    }

    @Test
    fun honorLandscapeKeepsManualRecoveryActionsReadable() {
        val profile = LayoutCase(
            widthPixels = 1_920,
            heightPixels = 1_080,
            densityDpi = DisplayMetrics.DENSITY_XXHIGH,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 96,
            expectsColumns = false,
            expectsIconOnlyNavigation = false,
        )
        val viewContext = sizedContext(profile)
        val waiting = GeekPlayWaitingUi(
            context = viewContext,
            onOpenSettings = {},
            onRetryConnection = {},
        )
        val failure = "无线网络启动失败。请关闭再打开无线局域网，停止正在使用的热点或 Wi-Fi 直连。"
        waiting.render(
            HostUiState(
                connection = HostConnectionUiState(
                    phase = HostConnectionPhase.FAILED,
                    status = failure,
                    retryAvailable = true,
                    capabilities = allConnectionCapabilities(),
                ),
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
            ),
        )
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)

        val retry = waiting.view.findButton(
            viewContext.getString(R.string.host_ui_retry_connection),
        )
        val settings = waiting.view.descendants()
            .filterIsInstance<ImageButton>()
            .single {
                it.contentDescription ==
                    viewContext.getString(R.string.host_ui_open_connection_settings)
            }
        val stage = waiting.view.descendants()
            .filterIsInstance<TextView>()
            .single { it.text.toString() == failure }
        val statusTexts = waiting.view.descendants().filterIsInstance<TextView>().filter { it.effectivelyVisible() }

        assertEquals(1, retry.lineCount)
        assertEquals(
            1,
            statusTexts.count {
                it.text == "Wireless CarPlay"
            },
        )
        assertEquals(geekPlayHostPalette(dark = true).danger, stage.currentTextColor)
        assertTrue(statusTexts.none { it.text == viewContext.getString(R.string.host_ui_wired_connection) })
        assertEquals(settings.measuredWidth, settings.measuredHeight)
        assertTrue(settings.measuredWidth >= viewContext.dp(40))
        assertTrue(retry.measuredWidth >= viewContext.dp(150))
        assertCenteredImage(settings)
        assertTrue(stage.lineCount <= 4)
        @Suppress("DEPRECATION")
        val naturalLayout = StaticLayout(
            failure,
            stage.paint,
            (stage.measuredWidth - stage.paddingLeft - stage.paddingRight).coerceAtLeast(1),
            Layout.Alignment.ALIGN_NORMAL,
            stage.lineSpacingMultiplier,
            stage.lineSpacingExtra,
            stage.includeFontPadding,
        )
        assertTrue(naturalLayout.lineCount <= stage.maxLines)
        waiting.close()
    }

    @Test
    fun honorPortraitBalancesManualRecoveryActions() {
        val profile = LayoutCase(
            widthPixels = 1_080,
            heightPixels = 1_920,
            densityDpi = DisplayMetrics.DENSITY_XXHIGH,
            expectedNavigationOrientation = LinearLayout.HORIZONTAL,
            expectedRailWidthDp = null,
            expectsColumns = false,
        )
        val viewContext = sizedContext(profile)
        val waiting = GeekPlayWaitingUi(
            context = viewContext,
            onOpenSettings = {},
            onRetryConnection = {},
        )
        val failure = "无线网络启动失败。请关闭再打开无线局域网，停止正在使用的热点或 Wi-Fi 直连。"
        waiting.render(
            HostUiState(
                connection = HostConnectionUiState(
                    phase = HostConnectionPhase.FAILED,
                    status = failure,
                    retryAvailable = true,
                    capabilities = allConnectionCapabilities(),
                ),
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
            ),
        )
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)

        val retry = waiting.view.findButton(
            viewContext.getString(R.string.host_ui_retry_connection),
        )
        val settings = waiting.view.descendants()
            .filterIsInstance<ImageButton>()
            .single {
                it.contentDescription ==
                    viewContext.getString(R.string.host_ui_open_connection_settings)
            }
        val stage = waiting.view.descendants()
            .filterIsInstance<TextView>()
            .single { it.text.toString() == failure }
        val settingsBounds = Rect().also { bounds ->
            settings.getDrawingRect(bounds)
            (waiting.view as ViewGroup).offsetDescendantRectToMyCoords(settings, bounds)
        }
        val retryBounds = Rect().also { bounds ->
            retry.getDrawingRect(bounds)
            (waiting.view as ViewGroup).offsetDescendantRectToMyCoords(retry, bounds)
        }

        assertTrue(retry.measuredWidth > settings.measuredWidth)
        assertCenteredImage(settings)
        assertTrue((settings.parent as View).measuredHeight <= viewContext.dp(60))
        val scaledDensity =
            viewContext.resources.displayMetrics.density *
                viewContext.resources.configuration.fontScale
        assertTrue(stage.textSize / scaledDensity <= 24f)
        assertTrue(settingsBounds.bottom < retryBounds.top)
        assertTrue(stage.lineCount <= 5)
        assertTrue(settingsBounds.bottom <= profile.heightPixels)
        assertTrue(retryBounds.bottom <= profile.heightPixels)
        waiting.close()
    }

    @Test
    fun shortPortraitWaitingPageKeepsSettingsButtonFullyVisible() {
        val profile = LayoutCase(
            widthPixels = 320,
            heightPixels = 432,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.HORIZONTAL,
            expectedRailWidthDp = null,
            expectsColumns = false,
        )
        val viewContext = sizedContext(profile)
        val waiting = GeekPlayWaitingUi(viewContext, onOpenSettings = {})
        waiting.render(
            HostUiState(
                connection = HostConnectionUiState(status = "Waiting for Wi-Fi"),
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                            ),
        )
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)

        val button = waiting.view.descendants()
            .filterIsInstance<ImageButton>()
            .single {
                it.contentDescription ==
                    viewContext.getString(R.string.host_ui_open_connection_settings)
            }
        val visibleBounds = Rect().also { bounds ->
            button.getDrawingRect(bounds)
            (waiting.view as ViewGroup).offsetDescendantRectToMyCoords(button, bounds)
        }
        assertTrue(visibleBounds.top >= 0)
        assertTrue(visibleBounds.bottom <= profile.heightPixels)
        assertTrue(visibleBounds.height() >= 44)
        assertCenteredImage(button)

        waiting.close()
    }

    private fun createSettingsView(

        viewContext: Context = context,
        initialState: HostSettingsUiState = state(),
    ): Pair<HostSettingsView, MutableList<HostUiCommand>> {
        val intents = mutableListOf<HostUiCommand>()
        return GeekPlayHostUi.createSettingsView(

            context = viewContext,

            initialState = initialState,
            commands = collectingCommands(intents),
        ) to intents
    }

    private fun collectingCommands(
        target: MutableList<HostUiCommand>,
    ) = HostCommandCallbacks(
        settings = target::add,
        connection = target::add,
        protocol = target::add,
        vehicle = target::add,
        maintenance = target::add,
    )

    private fun noOpCallbacks(): HostUiCallbacks =
        HostUiCallbacks(
            onTouch = { _, _ -> false },
            onOpenSettings = {},
            onRetryConnection = {},
            onLayoutSizeChanged = { _, _ -> },
            commands = collectingCommands(mutableListOf()),
        )

    private fun tapProjection(root: View) {
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(0, 16, action, 180f, 200f, 0)
            try { root.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle()
        root.layoutAt(root.width, root.height)
    }

    private fun allConnectionCapabilities(
        setupAction: HostConnectionSetupAction? = null,
    ): List<HostConnectionCapability> =
        listOf(
            testHostConnectionCapability(
                ProtocolId("carplay"),
                ConnectionMethodKind.USB,
                available = true,
                methodKey = ConnectionMethodKey(
                    ProtocolId("carplay"),
                    ConnectionMethodId("usb"),
                ),
                protocolDisplayName = "CarPlay",
                connectionDisplayName = "Wired CarPlay",
                wiredSettingsTitle =
                    "Allow wired CarPlay",
                wiredSettingsDescription =
                    "Automatically start CarPlay over USB.",
            ),
            testHostConnectionCapability(
                ProtocolId("carplay"),
                ConnectionMethodKind.WIRELESS,
                available = true,
                methodKey = wirelessMethod(ProtocolId("carplay")),
                protocolDisplayName = "CarPlay",
                methodDisplayName = "Bluetooth",
                connectionDisplayName =
                    "Wireless CarPlay",
                setupAction = setupAction,
            ),
            testHostConnectionCapability(
                ProtocolId("carlife"),
                ConnectionMethodKind.USB,
                available = true,
                methodKey = ConnectionMethodKey(
                    ProtocolId("carlife"),
                    ConnectionMethodId("usb"),
                ),
                protocolDisplayName = "CarLife",
                connectionDisplayName = "Wired CarLife",
                wiredSettingsTitle =
                    "Allow wired CarLife",
                wiredSettingsDescription =
                    "Automatically start CarLife over USB.",
            ),
            testHostConnectionCapability(
                ProtocolId("carlife"),
                ConnectionMethodKind.WIRELESS,
                available = true,
                methodKey = wirelessMethod(ProtocolId("carlife")),
                protocolDisplayName = "CarLife",
                methodDisplayName = "Wi-Fi Direct",
                connectionDisplayName =
                    "Wireless CarLife",
                setupAction = setupAction,
            ),
        )

    private fun wirelessMethod(protocol: ProtocolId): ConnectionMethodKey =
        ConnectionMethodKey(
            protocol,
            when (protocol) {
                ProtocolId("carplay") -> ConnectionMethodId("bluetooth-bootstrap")
                ProtocolId("carlife") -> ConnectionMethodId("wifi-direct")
                else -> ConnectionMethodId("wireless")
            },
        )

    private fun state(
        appearance: HostAppearance = HostAppearance.AUTO,
    ): HostSettingsUiState = HostSettingsUiState(
        productIdentity = productIdentity,
        draft = testProductSettings(host = testHostSettings(appearance = appearance)),
        availableHotspotModes = listOf(
            WirelessHotspotMode.WIFI_P2P,
            WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
        ),
        hotspotSummary = "Stopped",
        manualHotspotError = null,
        protocolUiState = carPlayUiState(),
        appVersionName = "1.3.3",
        canExitApplication = true,
        connection = HostConnectionUiState(
            capabilities = allConnectionCapabilities().map { capability ->
                if (
                    capability.protocol == ProtocolId("carlife") &&
                    capability.kind == ConnectionMethodKind.WIRELESS
                ) {
                    capability.copy(available = false)
                } else {
                    capability
                }
            },
        ),
    )

    private fun carPlayUiState(
        safeAreaEditor: HostSafeAreaEditorUiState? = null,
    ): HostProtocolSettingsUiState =
        object : HostProtocolSettingsUiState {
            override val editor = safeAreaEditor
            override val structureKey: Any =
                listOf(safeAreaEditor?.sourceSize, "test-protocol-ui")
        }

    private data class FutureProtocolSettings(
        val displayEnabled: Boolean = false,
        val audioEnabled: Boolean = false,
    ) : ProtocolSettingsValue

    private data class DynamicStatusUiState(
        val value: String,
    ) : HostProtocolSettingsUiState {
        override val structureKey: Any = "dynamic-status"
    }

    private class DynamicStatusContribution(
        override val protocolId: ProtocolId,
    ) : HostProtocolSettingsContribution {
        override fun build(
            section: HostProtocolSettingsSection,
            environment: HostProtocolSettingsEnvironment,
        ): HostProtocolSettingsScreenModel =
            if (section == HostProtocolSettingsSection.DISPLAY) {
                HostProtocolSettingsScreenModel(
                    groups = listOf(
                        HostProtocolSettingsGroupModel(
                            title = "Dynamic status",
                            items = listOf(
                                HostProtocolSettingsItemModel.Status(
                                    title = "State",
                                    value = requireNotNull(
                                        environment.uiState(
                                            DynamicStatusUiState::class.java,
                                        ),
                                    ).value,
                                    dynamicId = "future.status",
                                ),
                            ),
                        ),
                    ),
                )
            } else {
                HostProtocolSettingsScreenModel.EMPTY
            }
    }

    private class FakeProtocolSettingsContribution(
        private val key: ProtocolSettingsKey<FutureProtocolSettings>,
    ) : HostProtocolSettingsContribution {
        override val protocolId: ProtocolId = key.protocolId

        override fun build(
            section: HostProtocolSettingsSection,
            environment: HostProtocolSettingsEnvironment,
        ): HostProtocolSettingsScreenModel {
            val field = when (section) {
                HostProtocolSettingsSection.DISPLAY -> "display_enabled"
                HostProtocolSettingsSection.AUDIO -> "audio_enabled"
                else -> return HostProtocolSettingsScreenModel.EMPTY
            }
            val label = when (section) {
                HostProtocolSettingsSection.DISPLAY -> "Future display option"
                HostProtocolSettingsSection.AUDIO -> "Future audio option"
                else -> error("Unsupported section")
            }
            val current = environment.state.protocolSettings.require(key)
            return HostProtocolSettingsScreenModel(
                groups = listOf(
                    HostProtocolSettingsGroupModel(
                        title = "Future protocol settings",
                        items = listOf(
                            HostProtocolSettingsItemModel.Toggle(
                                label = label,
                                description = "Synthetic protocol setting",
                                checked =
                                    if (field == "display_enabled") {
                                        current.displayEnabled
                                    } else {
                                        current.audioEnabled
                                    },
                                onChanged = { checked ->
                                    environment.change(key) { latest ->
                                        if (field == "display_enabled") {
                                            latest.copy(displayEnabled = checked)
                                        } else {
                                            latest.copy(audioEnabled = checked)
                                        }
                                    }
                                },
                            ),
                        ),
                    ),
                ),
            )
        }
    }

    private fun localizedContext(locale: Locale): Context {
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocale(locale)
        return context.createConfigurationContext(configuration)
    }

    private fun sizedContext(profile: LayoutCase): Context {
        val configuration = Configuration(context.resources.configuration)
        configuration.densityDpi = profile.densityDpi
        configuration.screenWidthDp =
            profile.widthPixels * DisplayMetrics.DENSITY_DEFAULT / profile.densityDpi
        configuration.screenHeightDp =
            profile.heightPixels * DisplayMetrics.DENSITY_DEFAULT / profile.densityDpi
        return context.createConfigurationContext(configuration).also { sized ->
            sized.resources.displayMetrics.widthPixels = profile.widthPixels
            sized.resources.displayMetrics.heightPixels = profile.heightPixels
        }
    }

    private fun View.layoutAt(widthPixels: Int, heightPixels: Int) {
        fun layoutOnce() {
            measure(
                View.MeasureSpec.makeMeasureSpec(widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPixels, View.MeasureSpec.EXACTLY),
            )
            layout(0, 0, widthPixels, heightPixels)
        }
        layoutOnce()
        shadowOf(Looper.getMainLooper()).idle()
        layoutOnce()
    }

    private fun LinearLayout.categoryViews(): List<View> =
        descendants()
            .filter { it.tag is String }
            .toList()

    private fun assertWorkspaceHasMeasuredText(root: View, label: String) {
        val workspace = root.findViewById<View>(R.id.host_settings_workspace)
        assertTrue("$label workspace width", workspace.measuredWidth > 0)
        assertTrue("$label workspace height", workspace.measuredHeight > 0)
        val visibleText = workspace.descendants()
            .filterIsInstance<TextView>()
            .filter { it.text.isNotBlank() && it.effectivelyVisible() }
            .toList()
        assertTrue("$label has no text", visibleText.isNotEmpty())
        val unmeasured = visibleText.filter { it.measuredHeight <= 0 }
        assertTrue(
            "$label has unmeasured text: " +
                unmeasured.joinToString {
                    "'${it.text}' ${it.measuredWidth}x${it.measuredHeight}"
                },
            unmeasured.isEmpty(),
        )
    }

    private fun assertWorkspaceWithinHorizontalBounds(root: View, label: String) {
        val rootGroup = root as ViewGroup
        val workspace = root.findViewById<View>(R.id.host_settings_workspace)
        val boundedViews = sequenceOf(workspace) +
            workspace.descendants().filter { it.id == R.id.host_settings_section }
        boundedViews.forEach { boundedView ->
            val bounds = Rect(0, 0, boundedView.width, boundedView.height)
            rootGroup.offsetDescendantRectToMyCoords(boundedView, bounds)
            assertTrue("$label left=${bounds.left}", bounds.left >= 0)
            assertTrue(
                "$label right=${bounds.right}, rootWidth=${root.width}",
                bounds.right <= root.width,
            )
        }
    }

    @Test
    fun maintenanceValueAndLoadingChangesRefreshWithoutReplacingWorkspace() {
        val initial = state().copy(
            projectionControllerMaintenance =
                HostProjectionControllerMaintenanceUiState(
                    supported = true,
                    status = "Before maintenance refresh",
                    rows = listOf(HostDiagnosticRow("Firmware", "Unknown")),
                    canRestoreOriginal = true,
                ),
        )
        val (settingsView, _) = createSettingsView(

            initialState = initial,
        )
        settingsView.view.findTagged("SYSTEM").performClick()
        val workspace = settingsView.view.findViewById<View>(
            R.id.host_settings_workspace,
        )

        settingsView.render(
            initial.copy(
                projectionControllerMaintenance =
                    initial.projectionControllerMaintenance.copy(
                        loading = true,
                        status = "Reading firmware",
                        rows = listOf(HostDiagnosticRow("Firmware", "Managed")),
                    ),
            ),
        )

        assertEquals(
            workspace,
            settingsView.view.findViewById<View>(R.id.host_settings_workspace),
        )
        val text = settingsView.view.visibleText()
        assertTrue(text.contains("Reading firmware"))
        assertTrue(text.contains("Managed"))
        assertFalse(
            settingsView.view.descendants()
                .filterIsInstance<Button>()
                .single {
                    it.text == context.getString(
                        R.string.host_settings_projection_controller_refreshing,
                    )
                }
                .isEnabled,
        )
        settingsView.close()
    }

    @Test
    fun controllerMaintenanceIsVisibleAndActionable() {
        val maintenanceState = state().copy(
            projectionControllerMaintenance =
                HostProjectionControllerMaintenanceUiState(
                    supported = true,
                    status = "Verified controller status",
                    rows = listOf(
                        HostDiagnosticRow("Installed firmware", "GeekPlay managed"),
                    ),
                    canRestoreOriginal = true,
                ),
        )
        val (settingsView, intents) = createSettingsView(

            initialState = maintenanceState,
        )
        settingsView.view.findTagged("SYSTEM").performClick()
        val buttons = settingsView.view.descendants().filterIsInstance<Button>()

        buttons.single {
            it.text == context.getString(
                R.string.host_settings_projection_controller_refresh,
            )
        }.performClick()
        buttons.single {
            it.text == context.getString(
                R.string.host_settings_projection_controller_restore,
            )
        }.performClick()

        assertEquals(
            listOf(
                HostMaintenanceCommand.RefreshProjectionControllerMaintenance,
                HostMaintenanceCommand.RestoreOriginalProjectionController,
            ),
            intents.takeLast(2),
        )
        settingsView.close()
    }

    private fun categoryNames() = listOf("CONNECTION", "DRIVING", "DISPLAY", "SOUND", "SYSTEM")

    private fun View.categoryTags(): Set<String> =
        descendants()
            .mapNotNull { it.tag as? String }
            .filter {
                it in setOf(
                    "OVERVIEW",
                    "CONNECTION",
                    "DRIVING",
                    "DISPLAY",
                    "SOUND",
                    "SYSTEM",
                    "AUDIO",
                    "NAVIGATION",
                    "VEHICLE",
                    "LANGUAGE",
                    "ABOUT",
                    "DIAGNOSTICS",
                    "ADVANCED",
                )
            }
            .toSet()

    private fun View.findTagged(tag: String): View =
        descendants().single { it.tag == tag }

    private fun View.findSection(title: String): View =
        descendants()
            .filter { it.id == R.id.host_settings_section }
            .single { section ->
                section.descendants()
                    .filterIsInstance<TextView>()
                    .any { it.text.toString() == title }
            }

    private fun View.visibleText(): String =
        descendants()
            .filterIsInstance<TextView>()
            .filter { it.effectivelyVisible() }
            .joinToString(separator = "\n") { it.text.toString() }

    private fun View.effectivelyVisible(): Boolean =
        visibility == View.VISIBLE && ((parent as? View)?.effectivelyVisible() ?: true)

    private fun View.findButton(text: String): Button =
        descendants()
            .filterIsInstance<Button>()
            .single { it.text.toString() == text }

    private fun View.findSwitch(description: String): Switch =
        descendants()
            .filterIsInstance<Switch>()
            .single { it.contentDescription.toString() == description }

    private fun View.topIn(root: View): Int {
        val bounds = Rect(0, 0, width, height)
        (root as ViewGroup).offsetDescendantRectToMyCoords(this, bounds)
        return bounds.top
    }

    private fun View.leftIn(root: View): Int {
        val bounds = Rect(0, 0, width, height)
        (root as ViewGroup).offsetDescendantRectToMyCoords(this, bounds)
        return bounds.left
    }

    private fun View.rightIn(root: View): Int {
        val bounds = Rect(0, 0, width, height)
        (root as ViewGroup).offsetDescendantRectToMyCoords(this, bounds)
        return bounds.right
    }

    private fun View.bottomIn(root: View): Int {
        val bounds = Rect(0, 0, width, height)
        (root as ViewGroup).offsetDescendantRectToMyCoords(this, bounds)
        return bounds.bottom
    }

    private fun assertCenteredImage(button: ImageButton) {
        assertEquals(ImageView.ScaleType.CENTER, button.scaleType)
        val drawable = requireNotNull(button.drawable)
        val drawableCenter = floatArrayOf(
            drawable.intrinsicWidth / 2f,
            drawable.intrinsicHeight / 2f,
        )
        button.imageMatrix.mapPoints(drawableCenter)
        assertEquals(button.measuredWidth / 2f, drawableCenter[0], 1f)
        assertEquals(button.measuredHeight / 2f, drawableCenter[1], 1f)
    }

    private fun View.productLogo(viewContext: Context): ImageView {
        val description = viewContext.getString(
            R.string.host_ui_product_logo,
            productIdentity.displayName,
        )
        return descendants()
            .filterIsInstance<ImageView>()
            .single { it.contentDescription == description }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) {
                yieldAll(getChildAt(index).descendants())
            }
        }
    }

    private fun assertContrastAtLeast(foreground: Int, background: Int, minimum: Double) {
        val foregroundLuminance = relativeLuminance(foreground)
        val backgroundLuminance = relativeLuminance(background)
        val ratio =
            (maxOf(foregroundLuminance, backgroundLuminance) + 0.05) /
                (minOf(foregroundLuminance, backgroundLuminance) + 0.05)
        assertTrue("Expected contrast >= $minimum but was $ratio", ratio >= minimum)
    }

    private fun relativeLuminance(color: Int): Double {
        fun linear(component: Int): Double {
            val channel = component / 255.0
            return if (channel <= 0.04045) {
                channel / 12.92
            } else {
                ((channel + 0.055) / 1.055).pow(2.4)
            }
        }
        return 0.2126 * linear(Color.red(color)) +
            0.7152 * linear(Color.green(color)) +
            0.0722 * linear(Color.blue(color))
    }

    private data class LayoutCase(
        val widthPixels: Int,
        val heightPixels: Int,
        val densityDpi: Int,
        val expectedNavigationOrientation: Int,
        val expectedRailWidthDp: Int?,
        val expectsColumns: Boolean,
        val expectsIconOnlyNavigation: Boolean = false,
    )

    private val targetProfiles = listOf(
        LayoutCase(
            widthPixels = 320,
            heightPixels = 480,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 72,
            expectsColumns = false,
            expectsIconOnlyNavigation = true,
        ),
        LayoutCase(
            widthPixels = 480,
            heightPixels = 320,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 72,
            expectsColumns = false,
            expectsIconOnlyNavigation = true,
        ),
        LayoutCase(
            widthPixels = 600,
            heightPixels = 960,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 96,
            expectsColumns = false,
        ),
        LayoutCase(
            widthPixels = 720,
            heightPixels = 400,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 96,
            expectsColumns = false,
            expectsIconOnlyNavigation = false,
        ),
        LayoutCase(
            widthPixels = 1_920,
            heightPixels = 720,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 160,
            expectsColumns = true,
        ),
        LayoutCase(
            widthPixels = 800,
            heightPixels = 480,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 96,
            expectsColumns = false,
        ),
        LayoutCase(
            widthPixels = 1_920,
            heightPixels = 1_080,
            densityDpi = DisplayMetrics.DENSITY_XXHIGH,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 96,
            expectsColumns = false,
            expectsIconOnlyNavigation = false,
        ),
        LayoutCase(
            widthPixels = 1_860,
            heightPixels = 2_480,
            densityDpi = 300,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 96,
            expectsColumns = false,
        ),
        LayoutCase(
            widthPixels = 2_480,
            heightPixels = 1_734,
            densityDpi = 300,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 110,
            expectsColumns = true,
        ),
        LayoutCase(
            widthPixels = 1_080,
            heightPixels = 1_920,
            densityDpi = DisplayMetrics.DENSITY_XXHIGH,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 72,
            expectsColumns = false,
            expectsIconOnlyNavigation = true,
        ),
        LayoutCase(
            widthPixels = 1_080,
            heightPixels = 2_340,
            densityDpi = DisplayMetrics.DENSITY_XXXHIGH,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 72,
            expectsColumns = false,
            expectsIconOnlyNavigation = true,
        ),
        LayoutCase(
            widthPixels = 2_340,
            heightPixels = 1_080,
            densityDpi = DisplayMetrics.DENSITY_XXXHIGH,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 72,
            expectsColumns = false,
            expectsIconOnlyNavigation = true,
        ),
    )

}
