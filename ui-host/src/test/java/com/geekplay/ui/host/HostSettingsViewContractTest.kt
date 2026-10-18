package com.geekplay.ui.host

import android.content.Context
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
import android.widget.Switch
import android.widget.TextView
import androidx.core.widget.TextViewCompat
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.HostUiId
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
import com.geekplay.ui.xcertplay.XcertPlayHostUiProvider
import com.geekplay.ui.xcertplay.XcertPlayWaitingUi
import com.geekplay.ui.geekplay.GeekPlayHostUiProvider
import com.geekplay.ui.geekplay.GeekPlayWaitingUi
import com.geekplay.ui.geekplay.HostSettingsScrollSnapshot
import com.geekplay.ui.geekplay.HostSettingsScrollState
import com.geekplay.ui.geekplay.horizontalScrollToReveal
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class HostSettingsViewContractTest {
    private val productIdentity = ProductIdentity("Test Product", "test-product")
    private val context: Context
        get() = RuntimeEnvironment.getApplication()
    private val uiCatalog = HostUiCatalog(
        listOf(GeekPlayHostUiProvider, XcertPlayHostUiProvider),
    )

    @Test
    fun adaptersOwnDifferentInformationArchitecturesWithoutChangingSettingsSemantics() {
        val geekPlay = createSettingsView(HostUiId("geekplay")).first
        val xcertPlay = createSettingsView(HostUiId("xcertplay")).first

        assertEquals(
            setOf("CONNECTION", "DRIVING", "DISPLAY", "SOUND", "SYSTEM"),
            geekPlay.view.categoryTags(),
        )
        assertEquals(null, xcertPlay.view.findViewById<View?>(R.id.host_settings_navigation))
        assertEquals(null, xcertPlay.view.findViewById<View?>(R.id.host_settings_navigation_rail))
        assertEquals(
            "XCERTPLAY",
            xcertPlay.view.findViewById<View>(R.id.host_settings_workspace).tag,
        )
        assertTrue(geekPlay.view.findTagged("CONNECTION").isSelected)
        assertTrue(
            xcertPlay.view.visibleText().contains(
                context.getString(R.string.host_settings_xcertplay_title),
            ),
        )
        assertTrue(
            xcertPlay.view.visibleText().contains(
                context.getString(R.string.host_settings_save_and_reconnect),
            ),
        )

        geekPlay.close()
        xcertPlay.close()
    }

    @Test
    @Config(sdk = [23])
    fun bothSettingsInterfacesRenderOnTheOldestRobolectricSdk() {
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val settingsView = createSettingsView(mode).first
            settingsView.view.layoutAt(1_280, 720)
            if (mode == HostUiId("geekplay")) {
                categoryNames(mode).forEach { category ->
                    assertTrue(settingsView.view.findTagged(category).performClick())
                    settingsView.view.layoutAt(1_280, 720)
                }
            }
            assertWorkspaceHasMeasuredText(settingsView.view, "$mode on API 21")
            settingsView.close()
        }
    }

    @Test
    fun geekPlayCloseSavesTheCurrentDraftDirectly() {
        val (settingsView, intents) = createSettingsView(
            HostUiId("geekplay"),
        )

        settingsView.view.findSwitch(
            context.getString(
                R.string.host_settings_protocol_enabled,
                "CarLife",
            ),
        ).performClick()
        settingsView.view.descendants()
            .single {
                it.contentDescription ==
                    context.getString(R.string.host_settings_close)
            }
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
    fun connectionPagesPresentProtocolsInParallelWithoutAProtocolSelector() {
        val (geekPlay, _) = createSettingsView(HostUiId("geekplay"))
        val geekPlayLabels = geekPlay.view.descendants()
            .filterIsInstance<TextView>()
            .map { it.text.toString() }
            .toList()
        assertTrue(geekPlayLabels.contains("CarPlay"))
        assertTrue(geekPlayLabels.contains("CarLife"))
        assertTrue(geekPlayLabels.contains("CarPlay wired connection"))
        assertTrue(geekPlayLabels.contains("CarLife wired connection"))
        assertTrue(geekPlayLabels.contains("CarPlay wireless connection"))
        assertTrue(geekPlayLabels.contains("CarLife wireless connection"))
        assertTrue(
            geekPlay.view.descendants()
                .filterIsInstance<Button>()
                .none { it.text == "CarPlay" || it.text == "CarLife" },
        )
        geekPlay.close()

        val (xcertPlay, _) = createSettingsView(HostUiId("xcertplay"))
        xcertPlay.view.findTagged("CONNECTION").performClick()
        val labels = xcertPlay.view.descendants()
            .filterIsInstance<TextView>()
            .map { it.text.toString() }
            .toList()
        assertFalse(labels.contains(context.getString(R.string.host_settings_current_connection)))
        assertTrue(labels.contains("CarPlay"))
        assertTrue(labels.contains("CarLife"))
        assertTrue(labels.contains("CarPlay wired connection"))
        assertTrue(labels.contains("CarLife wireless connection"))
        assertTrue(
            xcertPlay.view.descendants()
            .filterIsInstance<Button>()
                .none { it.text == "CarPlay" || it.text == "CarLife" },
        )
        xcertPlay.close()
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
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val settingsView = createSettingsView(mode, initialState = connected).first
            if (mode == HostUiId("xcertplay")) {
                settingsView.view.findTagged("CONNECTION").performClick()
            }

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
    }

    @Test
    fun homeRendersAndSelectsAThirdRegisteredProtocolFromCapabilities() {
        val future = ProtocolId("android-auto")
        val intents = mutableListOf<HostConnectionCommand>()
        val home = HostConnectionHomeUi(
            context = context,
            productDisplayName = productIdentity.displayName,
            palette = GeekPlayHostUiProvider.palette(dark = true),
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
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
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
            val (settingsView, intents) = createSettingsView(mode, initialState = initial)
            if (mode == HostUiId("xcertplay")) {
                settingsView.view.findTagged("CONNECTION").performClick()
            }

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
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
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
            val (settingsView, intents) = createSettingsView(mode, initialState = initial)
            if (mode == HostUiId("xcertplay")) {
                settingsView.view.findTagged("CONNECTION").performClick()
            }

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
    }

    @Test
    fun bothInterfacesRenderThirdProtocolDisplayAndAudioContributions() {
        val future = ProtocolId("future-projection")
        val key = ProtocolSettingsKey(future, FutureProtocolSettings::class.java)
        val initialSettings = FutureProtocolSettings()
        val contribution = FakeProtocolSettingsContribution(key)
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val initial = state().copy(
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
            val (settingsView, intents) = createSettingsView(mode, initialState = initial)

            assertTrue(
                "USB-only protocols must not expose a wireless Connect action",
                settingsView.view.descendants()
                    .filterIsInstance<Button>()
                    .none {
                        it.text == context.getString(R.string.host_ui_connect_now)
                    },
            )
            if (mode == HostUiId("geekplay")) {
                settingsView.view.findTagged("DISPLAY").performClick()
            }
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

            if (mode == HostUiId("geekplay")) {
                settingsView.view.findTagged("SOUND").performClick()
            }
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
    }

    @Test
    fun dynamicProtocolStatusRefreshKeepsTheSettingsWorkspace() {
        val future = ProtocolId("future-projection")
        val contribution = DynamicStatusContribution(future)
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val initial = state().copy(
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
            val (settingsView, _) = createSettingsView(mode, initialState = initial)
            if (mode == HostUiId("geekplay")) {
                settingsView.view.findTagged("DISPLAY").performClick()
            }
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
                WirelessHotspotMode.MANUAL,
            ),
        )
        val wifiDirectCapability = allConnectionCapabilities()
            .single { it.methodKey == wifiDirect }
            .copy(networkModes = setOf(WirelessHotspotMode.WIFI_P2P))
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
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
            val (settingsView, intents) = createSettingsView(mode, initialState = initial)
            if (mode == HostUiId("xcertplay")) {
                settingsView.view.findTagged("CONNECTION").performClick()
            }

            val direct = settingsView.view.findButton(
                context.getString(R.string.host_settings_wifi_p2p),
            )
            val hotspotButton = settingsView.view.findButton(
                context.getString(R.string.host_settings_local_only_hotspot),
            )
            val manual = settingsView.view.findButton(
                context.getString(R.string.host_settings_manual_hotspot),
            )
            assertEquals(direct.parent, hotspotButton.parent)
            assertEquals(direct.parent, manual.parent)
            assertTrue(direct.topIn(settingsView.view) == hotspotButton.topIn(settingsView.view))
            assertTrue(direct.topIn(settingsView.view) == manual.topIn(settingsView.view))
            hotspotButton.performClick()

            val change = HostSettingsCommand.ChangeConnectionPreferences(
                methodKey = hotspot,
                network = ProjectionNetworkSettings(
                    wirelessHotspotMode =
                        WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
                ),
            )
            assertEquals(
                if (mode == HostUiId("geekplay")) {
                    listOf(change, HostSettingsCommand.Persist)
                } else {
                    listOf(change)
                },
                intents,
            )
            settingsView.close()
        }
    }

    @Test
    fun geekPlaySettingsLogoIsPortraitOnlyAndHasNoSettingsSubtitle() {
        val orientations = listOf(
            LayoutCase(
                widthPixels = 1_080,
                heightPixels = 1_920,
                densityDpi = DisplayMetrics.DENSITY_XXHIGH,
                expectedNavigationOrientation = LinearLayout.HORIZONTAL,
                expectedRailWidthDp = null,
                expectsColumns = false,
            ) to 1,
            LayoutCase(
                widthPixels = 1_920,
                heightPixels = 1_080,
                densityDpi = DisplayMetrics.DENSITY_XXHIGH,
                expectedNavigationOrientation = LinearLayout.VERTICAL,
                expectedRailWidthDp = 72,
                expectsColumns = false,
                expectsIconOnlyNavigation = true,
            ) to 0,
        )

        orientations.forEach { (profile, expectedLogoCount) ->
            val sizedContext = sizedContext(profile)
            val (settingsView, _) =
                createSettingsView(HostUiId("geekplay"), sizedContext)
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
            assertTrue(
                settingsView.view.descendants()
                    .filterIsInstance<TextView>()
                    .none { it.text == settingsSubtitle },
            )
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
    fun safeAreaEditorOccupiesLayoutBetweenChrome() {
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val (settingsView, _) = createSettingsView(mode)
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

            val editor = settingsView.view.descendants()
                .filterIsInstance<HostSafeAreaEditorView>()
                .single()
            val parent = editor.parent as LinearLayout
            val editorIndex = parent.indexOfChild(editor)
            assertTrue(editorIndex > 0)
            assertEquals(parent.childCount - 1, editorIndex)
            assertEquals(0, (editor.layoutParams as LinearLayout.LayoutParams).height)
            assertEquals(1f, (editor.layoutParams as LinearLayout.LayoutParams).weight)

            settingsView.close()
        }
    }

    @Test
    fun geekPlaySafeAreaCommitsWhenTheDragEnds() {
        var changedArea: DisplayArea? = null
        var saveCount = 0
        var cancelCount = 0
        val (settingsView, intents) = createSettingsView(HostUiId("geekplay"))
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
    fun safeAreaDraftRefreshKeepsTheEditorInstanceInBothModes() {
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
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

            settingsView = createSettingsView(mode).first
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
                GeekPlayHostUiProvider.settingsAccessibilityLabel,
            ),
            chinese.getString(
                R.string.host_settings_screen,
                productIdentity.displayName,
                GeekPlayHostUiProvider.settingsAccessibilityLabel,
            ),
        )
    }

    @Test
    fun targetDisplaysUseExpectedNavigationAndContentGeometry() {
        targetProfiles.forEach { profile ->
            val sizedContext = sizedContext(profile)
            val (geekPlay, _) = createSettingsView(HostUiId("geekplay"), sizedContext)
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
                assertEquals((profile.expectedRailWidthDp * density + 0.5f).toInt(), rail!!.layoutParams.width)
            }
            assertEquals(
                profile.expectsColumns,
                geekPlay.view.findViewById<View?>(R.id.host_settings_content_columns) != null,
            )
            assertWorkspaceWithinHorizontalBounds(geekPlay.view, "GeekPlay workspace at $profile")
            geekPlay.close()

            val (xcertPlay, _) = createSettingsView(HostUiId("xcertplay"), sizedContext)
            xcertPlay.view.layoutAt(profile.widthPixels, profile.heightPixels)
            assertEquals(null, xcertPlay.view.findViewById<View?>(R.id.host_settings_navigation))
            assertEquals(null, xcertPlay.view.findViewById<View?>(R.id.host_settings_navigation_rail))
            assertEquals(null, xcertPlay.view.findViewById<View?>(R.id.host_settings_content_columns))
            val workspace = xcertPlay.view.findViewById<View>(R.id.host_settings_workspace)
            assertTrue(workspace.measuredWidth in 1..minOf(profile.widthPixels, 1200))
            assertTrue(workspace.measuredHeight > 0)
            assertWorkspaceWithinHorizontalBounds(xcertPlay.view, "xcertplay workspace at $profile")
            assertTrue(workspace.descendants().count { it.id == R.id.host_settings_section } > 10)
            xcertPlay.close()
        }
    }

    @Test
    fun everySettingsAreaRemainsReachableAtEveryTargetGeometry() {
        targetProfiles.forEach { profile ->
            val (geekPlay, _) = createSettingsView(HostUiId("geekplay"), sizedContext(profile))
            geekPlay.view.layoutAt(profile.widthPixels, profile.heightPixels)
            categoryNames(HostUiId("geekplay")).forEach { category ->
                geekPlay.view.findTagged(category).performClick()
                geekPlay.view.layoutAt(profile.widthPixels, profile.heightPixels)
                assertTrue(geekPlay.view.findTagged(category).isSelected)
                assertWorkspaceHasMeasuredText(geekPlay.view, "GeekPlay $category at $profile")
            }
            geekPlay.close()

            val (xcertPlay, _) = createSettingsView(HostUiId("xcertplay"), sizedContext(profile))
            xcertPlay.view.layoutAt(profile.widthPixels, profile.heightPixels)
            assertWorkspaceHasMeasuredText(xcertPlay.view, "xcertplay at $profile")
            listOf(
                "CONNECTION", "APPEARANCE", "DISPLAY", "AUDIO", "DRIVING",
                "LOCATION", "IDENTITY", "LANGUAGE", "DIAGNOSTICS", "ADVANCED", "ABOUT",
            ).forEach { anchor ->
                assertNotNull("Missing xcertplay anchor $anchor at $profile", xcertPlay.view.findViewWithTag<View>(anchor))
            }
            xcertPlay.close()
        }
    }

    @Test
    fun xcertPlayUsesFloatingCancelAndBottomSaveActions() {
        val (settingsView, intents) = createSettingsView(HostUiId("xcertplay"))
        val workspace = settingsView.view.findViewById<View>(R.id.host_settings_workspace)

        assertEquals("XCERTPLAY", workspace.tag)
        assertFalse(settingsView.navigateBack())
        settingsView.view.descendants()
            .single { it.contentDescription == context.getString(R.string.host_settings_cancel) }
            .performClick()
        assertTrue(intents.contains(HostSettingsCommand.Cancel))

        settingsView.view.findButton(
            context.getString(R.string.host_settings_save_and_reconnect),
        ).performClick()
        assertTrue(intents.contains(HostSettingsCommand.Save))
        settingsView.close()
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
            mode = HostUiId("geekplay"),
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
    fun hostShellLeavesSystemBackToCloseTheSinglePageXcertPlaySettings() {
        val shell = HostUiShellFactory.create(
            catalog = uiCatalog,
            context = context,
            mode = HostUiId("xcertplay"),
            settingsState = state(),
            callbacks = noOpCallbacks(),
        )
        assertFalse(shell.navigateSettingsBack())
        shell.close()
    }

    @Test
    fun directVideoKeepsCanvasAndTouchBoundsAlignedAcrossRotation() {
        val shell = HostUiShellFactory.create(
            catalog = uiCatalog,
            context = context,
            mode = HostUiId("geekplay"),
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
        val shell = HostUiShellFactory.create(
            catalog = uiCatalog,
            context = context,
            mode = HostUiId("geekplay"),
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
    fun geekPlayNavigationDestinationSurvivesHostUiRemount() {
        val first = HostUiShellFactory.create(
            catalog = uiCatalog,
            context = context,
            mode = HostUiId("geekplay"),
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

        val restored = HostUiShellFactory.create(
            catalog = uiCatalog,
            context = context,
            mode = HostUiId("geekplay"),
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
            expectedNavigationOrientation = LinearLayout.HORIZONTAL,
            expectedRailWidthDp = null,
            expectsColumns = false,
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
            mode = HostUiId("geekplay"),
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
    fun xcertPlayValueRefreshDoesNotReplaceScrollableSettingsTree() {
        val profile = LayoutCase(
            widthPixels = 1_080,
            heightPixels = 2_340,
            densityDpi = DisplayMetrics.DENSITY_XXHIGH,
            expectedNavigationOrientation = LinearLayout.HORIZONTAL,
            expectedRailWidthDp = null,
            expectsColumns = false,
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
            mode = HostUiId("xcertplay"),
            viewContext = viewContext,
            initialState = initial,
        )
        settingsView.view.findTagged("CONNECTION").performClick()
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
            workspace === settingsView.view.findViewById<View>(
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
    fun bothInterfacesExposeOneSharedAppearancePreference() {
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val (settingsView, intents) = createSettingsView(
                mode = mode,
                initialState = state(HostAppearance.DARK),
            )
            settingsView.view.findTagged(
                if (mode == HostUiId("geekplay")) "SYSTEM" else "DISPLAY",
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
    }

    @Test
    fun interfaceChoiceUsesTheExtensibleProviderDropdown() {
        val (settingsView, intents) = createSettingsView(HostUiId("geekplay"))
        settingsView.view.findTagged("SYSTEM").performClick()
        val appearanceSection = settingsView.view.findSection(
            context.getString(R.string.host_settings_appearance),
        )
        val selector = appearanceSection.descendants()
            .filterIsInstance<Spinner>()
            .single()

        assertEquals(
            uiCatalog.options().map(Pair<HostUiId, String>::second),
            (0 until selector.adapter.count).map { selector.adapter.getItem(it).toString() },
        )
        selector.onItemSelectedListener!!.onItemSelected(selector, null, 0, 0L)
        assertTrue(intents.filterIsInstance<HostSettingsCommand.ChangeHost>().isEmpty())
        selector.onItemSelectedListener!!.onItemSelected(selector, null, 1, 1L)
        assertEquals(
            HostUiId("xcertplay"),
            intents.filterIsInstance<HostSettingsCommand.ChangeHost>().last().value.uiMode,
        )
        settingsView.close()
    }

    @Test
    fun firstDropdownCallbackMayAlreadyBeTheUsersNewSelection() {
        val selected = mutableListOf<HostUiId>()
        val controls = HostSettingsControls(context, GeekPlayHostUiProvider.palette(dark = true))
        val dropdown = controls.dropdown(
            label = "Interface",
            options = uiCatalog.options(),
            selected = HostUiId("geekplay"),
            onSelected = selected::add,
        )
        val spinner = dropdown.descendants().filterIsInstance<Spinner>().single()
        val listener = requireNotNull(spinner.onItemSelectedListener)
        listener.onItemSelected(spinner, null, 1, 1)
        listener.onItemSelected(spinner, null, 1, 1)
        listener.onItemSelected(spinner, null, 0, 0)
        assertEquals(listOf(HostUiId("xcertplay"), HostUiId("geekplay")), selected)
        clearHostSettingsListeners(dropdown)
    }

    @Test
    fun geekPlaySupportsThemesWhileXcertPlayPreservesItsOriginalDarkMenu() {
        val geekPlayDark = createSettingsView(
            HostUiId("geekplay"),
            initialState = state(HostAppearance.DARK),
        ).first
        val geekPlayLight = createSettingsView(
            HostUiId("geekplay"),
            initialState = state(HostAppearance.LIGHT),
        ).first
        assertNotEquals(
            (geekPlayDark.view.background as ColorDrawable).color,
            (geekPlayLight.view.background as ColorDrawable).color,
        )

        val xcertPlayDark = createSettingsView(
            HostUiId("xcertplay"),
            initialState = state(HostAppearance.DARK),
        ).first
        val xcertPlayLight = createSettingsView(
            HostUiId("xcertplay"),
            initialState = state(HostAppearance.LIGHT),
        ).first
        assertEquals(Color.BLACK, (xcertPlayDark.view.background as ColorDrawable).color)
        assertEquals(Color.BLACK, (xcertPlayLight.view.background as ColorDrawable).color)

        geekPlayDark.close()
        geekPlayLight.close()
        xcertPlayDark.close()
        xcertPlayLight.close()
    }

    @Test
    fun hostPalettesUseMaterial3RolesWithAccessibleCoreContrast() {
        val geekPlayLight = GeekPlayHostUiProvider.palette(dark = false)
        val geekPlayDark = GeekPlayHostUiProvider.palette(dark = true)
        val xcertPlayLight = XcertPlayHostUiProvider.palette(dark = false)
        val xcertPlayDark = XcertPlayHostUiProvider.palette(dark = true)

        assertEquals(0xFF006C4C.toInt(), geekPlayLight.accent)
        assertEquals(0xFF6CDBAC.toInt(), geekPlayDark.accent)
        assertEquals(0xFF7FCD9A.toInt(), xcertPlayLight.accent)
        assertEquals(0xFF7FCD9A.toInt(), xcertPlayDark.accent)
        assertEquals(0xFFFBFDF9.toInt(), geekPlayLight.background)
        assertEquals(0xFF101412.toInt(), geekPlayDark.background)
        assertEquals(0xFF0C1013.toInt(), xcertPlayLight.background)
        assertEquals(xcertPlayLight, xcertPlayDark)

        listOf(geekPlayLight, geekPlayDark, xcertPlayLight, xcertPlayDark).forEach { palette ->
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
    fun shippedHomesKeepIndependentVisualHierarchies() {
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

        val regularProfile = shortProfile.copy(widthPixels = 720, heightPixels = 600)
        val regularContext = sizedContext(regularProfile)
        val xcertPlay = XcertPlayWaitingUi(regularContext, onOpenSettings = {})
        xcertPlay.render(
            HostUiState(
                settingsOpen = false,
                safeAreaEditorOpen = false,
                debugLogsEnabled = false,
                projection = testProjectionSettings(),
                                connection = (HostConnectionUiState(
                    capabilities = allConnectionCapabilities(),
                )).copy(status = "Ready"),
            ),
        )
        xcertPlay.view.layoutAt(regularProfile.widthPixels, regularProfile.heightPixels)
        assertFalse(
            xcertPlay.view.descendants()
                .filterIsInstance<ImageView>()
                .any {
                    it.contentDescription?.contains(productIdentity.displayName) == true
                },
        )
        assertEquals(
            1,
            xcertPlay.view.descendants()
                .filterIsInstance<Button>()
                .count {
                    it.contentDescription ==
                        regularContext.getString(R.string.host_ui_open_connection_settings)
                },
        )
        assertTrue(
            xcertPlay.view.descendants()
                .filterIsInstance<TextView>()
                .any { it.text.toString() == "XcertPlay" },
        )
        assertTrue(
            xcertPlay.view.descendants()
                .filterIsInstance<Button>()
                .any { it.tag == ProtocolId("carplay").value },
        )

        geekPlay.close()
        xcertPlay.close()
    }

    @Test
    fun idleHomesChooseProtocolBeforePresentingItsConnectionPaths() {
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val waiting: HostWaitingUi = when (mode) {
                HostUiId("geekplay") -> GeekPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                )
                HostUiId("xcertplay") -> XcertPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                )
                else -> error("Provider is not part of this shipped-UI contract test")
            }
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
                "$mode must choose the protocol before presenting its connection paths",
                firstProtocol.topIn(waiting.view) < action.topIn(waiting.view),
            )
            assertFalse(
                "$mode should not repeat an idle-state eyebrow on the connection card",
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
        val settingsLabel = waiting.view.descendants()
            .filterIsInstance<TextView>()
            .single { it.text == viewContext.getString(R.string.host_settings_title) }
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
        assertTrue(wired.leftIn(waiting.view) < wireless.leftIn(waiting.view))
        assertTrue(brand.bottomIn(waiting.view) < selectedProtocol.topIn(waiting.view))
        assertTrue(brand.rightIn(waiting.view) < wired.leftIn(waiting.view))
        assertTrue(selectedProtocol.rightIn(waiting.view) < wired.leftIn(waiting.view))
        assertTrue(settingsLabel.rightIn(waiting.view) < wiredCard.leftIn(waiting.view))
        assertEquals(1, settingsLabel.lineCount)
        assertTrue(settingsLabel.measuredHeight >= settingsLabel.layout.height)
        assertTrue(
            "The protocol rail must not consume a quarter of an ultrawide home",
            wiredCard.leftIn(waiting.view) <= profile.widthPixels * 0.24f,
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
    fun xcertPlayHonorLandscapeKeepsConnectionActionsInTheFirstViewport() {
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
        val waiting = XcertPlayWaitingUi(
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
                    capabilities = allConnectionCapabilities(),
                    status = "Ready",
                ),
            ),
        )
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)
        waiting.view.layoutAt(profile.widthPixels, profile.heightPixels)

        val visibleText = waiting.view.descendants()
            .filterIsInstance<TextView>()
            .filter { it.visibility == View.VISIBLE }
            .toList()
        val wired = visibleText.firstOrNull {
            it.text.toString().equals(
                viewContext.getString(R.string.host_ui_wired_connection),
                ignoreCase = true,
            )
        }
        val wireless = visibleText.firstOrNull {
            it.text.toString().equals(
                viewContext.getString(R.string.host_ui_wireless_connection),
                ignoreCase = true,
            )
        }
        val primaryActions = waiting.view.descendants()
            .filterIsInstance<Button>()
            .filter { it.visibility == View.VISIBLE }
            .filter {
                it.contentDescription !=
                    viewContext.getString(R.string.host_ui_open_connection_settings)
            }
            .toList()
        val selectedProtocol = waiting.view.findTagged(ProtocolId("carplay").value)
        val masthead = visibleText.single { it.text == "XcertPlay" }

        assertNotNull(wired)
        assertNotNull(wireless)
        assertTrue(wired!!.leftIn(waiting.view) < wireless!!.leftIn(waiting.view))
        assertEquals(masthead.parent, selectedProtocol.parent.parent)
        assertTrue(primaryActions.isNotEmpty())
        assertTrue(
            primaryActions.any {
                it.bottomIn(waiting.view) <= profile.heightPixels
            },
        )
        waiting.close()
    }

    @Test
    fun xcertPlayUsesItsOwnTextSettingsActionAndPalette() {
        listOf(false, true).forEach { dark ->
            val palette = XcertPlayHostUiProvider.palette(dark)
            val waiting = XcertPlayWaitingUi(
                context = context,
                palette = palette,
                onOpenSettings = {},
            )
            val settings = waiting.view.descendants()
                .filterIsInstance<Button>()
                .single {
                    it.contentDescription ==
                        context.getString(R.string.host_ui_open_connection_settings)
                }
            assertEquals("SETTINGS", settings.text.toString())
            assertEquals(palette.primaryText, settings.currentTextColor)
            waiting.close()
        }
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
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            var retries = 0
            val waiting: HostWaitingUi = when (mode) {
                HostUiId("geekplay") -> GeekPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onRetryConnection = { retries += 1 },
                )
                HostUiId("xcertplay") -> XcertPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onRetryConnection = { retries += 1 },
                )
                else -> error("Provider is not part of this shipped-UI contract test")
            }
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
    }

    @Test
    fun shippedShellsKeepSettingsDiscoverableDuringProjection() {
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            var settingsRequests = 0
            val settingsView = createSettingsView(mode).first
            val callbacks = HostUiCallbacks(
                onTouch = { _, _ -> false },
                onOpenSettings = { settingsRequests += 1 },
                onRetryConnection = {},
                onLayoutSizeChanged = { _, _ -> },
                commands = collectingCommands(mutableListOf()),
            )
            val shell = uiCatalog.require(mode).createShell(
                context = context,
                productIdentity = productIdentity,
                settingsView = settingsView,
                callbacks = callbacks,
                palette = uiCatalog.require(mode).palette(dark = true),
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

            val visibleSettings = shell.root.descendants()
                .filterIsInstance<ImageButton>()
                .single {
                    it.contentDescription ==
                        context.getString(R.string.host_ui_open_settings) &&
                        it.visibility == View.VISIBLE
                }
            visibleSettings.performClick()

            assertEquals(1, settingsRequests)
            shell.close()
        }
    }

    @Test
    fun geekPlayHomeEmitsOneAtomicProjectionStartCommand() {
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val intents = mutableListOf<HostConnectionCommand>()
            val waiting: HostWaitingUi = when (mode) {
                HostUiId("geekplay") -> GeekPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = intents::add,
                )
                HostUiId("xcertplay") -> XcertPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = intents::add,
                )
                else -> error("Provider is not part of this shipped-UI contract test")
            }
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
    }

    @Test
    fun shippedHomesScopeCarLifeSelectionToTheExactWirelessMethod() {
        val wifiDirect = wirelessMethod(ProtocolId("carlife"))
        val hotspot = ConnectionMethodKey(
            ProtocolId("carlife"),
            ConnectionMethodId("hotspot"),
        )
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val intents = mutableListOf<HostConnectionCommand>()
            val waiting: HostWaitingUi = when (mode) {
                HostUiId("geekplay") -> GeekPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = intents::add,
                )
                HostUiId("xcertplay") -> XcertPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = intents::add,
                )
                else -> error("Provider is not part of this shipped-UI contract test")
            }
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

            val selector = waiting.view.descendants()
                .filterIsInstance<Spinner>()
                .single { it.tag == HOST_CANDIDATE_DROPDOWN_TAG }
            assertFalse(selector.isEnabled)
            assertEquals("Phone · Paired", selector.selectedItem.toString())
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
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val commands = mutableListOf<HostConnectionCommand>()
            val waiting: HostWaitingUi = when (mode) {
                HostUiId("geekplay") -> GeekPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = commands::add,
                )
                HostUiId("xcertplay") -> XcertPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = commands::add,
                )
                else -> error("Provider is not part of this shipped-UI contract test")
            }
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
    }

    @Test
    fun shippedHomesOfferDeviceRefreshWhenNoPhoneIsAvailable() {
        val method = wirelessMethod(ProtocolId("carplay"))
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val commands = mutableListOf<HostConnectionCommand>()
            val waiting: HostWaitingUi = when (mode) {
                HostUiId("geekplay") -> GeekPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = commands::add,
                )
                HostUiId("xcertplay") -> XcertPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = commands::add,
                )
                else -> error("Provider is not part of this shipped-UI contract test")
            }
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
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val commands = mutableListOf<HostConnectionCommand>()
            val waiting: HostWaitingUi = when (mode) {
                HostUiId("geekplay") -> GeekPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = commands::add,
                )
                HostUiId("xcertplay") -> XcertPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = commands::add,
                )
                else -> error("Provider is not part of this shipped-UI contract test")
            }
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
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val (settingsView, intents) = createSettingsView(
                mode = mode,
                initialState = initial,
            )
            if (mode == HostUiId("xcertplay")) {
                settingsView.view.findTagged("CONNECTION").performClick()
            }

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
    }

    @Test
    fun shippedHomesPresentUsbAndWirelessAsParallelProtocolPaths() {
        val protocol = ProtocolId("android-auto")
        val usb = ConnectionMethodKey(protocol, ConnectionMethodId("usb"))
        val wireless = ConnectionMethodKey(protocol, ConnectionMethodId("wireless"))
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val intents = mutableListOf<HostConnectionCommand>()
            val waiting: HostWaitingUi = when (mode) {
                HostUiId("geekplay") -> GeekPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = intents::add,
                )
                HostUiId("xcertplay") -> XcertPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = intents::add,
                )
                else -> error("Provider is not part of this shipped-UI contract test")
            }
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
    }

    @Test
    fun geekPlayHomeLocksConnectionChoicesWhileRuntimeIsOwned() {
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val intents = mutableListOf<HostConnectionCommand>()
            val waiting: HostWaitingUi = when (mode) {
                HostUiId("geekplay") -> GeekPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = intents::add,
                )
                HostUiId("xcertplay") -> XcertPlayWaitingUi(
                    context = context,
                    onOpenSettings = {},
                    onConnectionCommand = intents::add,
                )
                else -> error("Provider is not part of this shipped-UI contract test")
            }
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
            val disconnect = waiting.view.descendants()
                .filterIsInstance<Button>()
                .single {
                    it.contentDescription ==
                        context.getString(R.string.host_settings_disconnect)
                }
            assertEquals(View.VISIBLE, disconnect.visibility)
            disconnect.performClick()
            assertEquals(listOf(HostConnectionCommand.Disconnect), intents)
            waiting.close()
        }
    }

    @Test
    fun honorLandscapeKeepsManualRecoveryActionsReadable() {
        val profile = LayoutCase(
            widthPixels = 1_920,
            heightPixels = 1_080,
            densityDpi = DisplayMetrics.DENSITY_XXHIGH,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 72,
            expectsColumns = false,
            expectsIconOnlyNavigation = true,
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
        val statusTexts = waiting.view.descendants().filterIsInstance<TextView>()

        assertEquals(1, retry.lineCount)
        assertEquals(
            1,
            statusTexts.count {
                it.text == "Wireless CarPlay"
            },
        )
        assertEquals(
            1,
            statusTexts.count {
                it.text == viewContext.getString(R.string.host_ui_connection_needs_attention)
            },
        )
        assertTrue(
            statusTexts.any {
                it.text == viewContext.getString(R.string.host_ui_wired_connection)
            },
        )
        assertEquals(settings.measuredWidth, settings.measuredHeight)
        assertTrue(settings.measuredWidth >= viewContext.dp(40))
        assertTrue(retry.measuredWidth >= viewContext.dp(220))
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
        mode: HostUiId,
        viewContext: Context = context,
        initialState: HostSettingsUiState = state(),
    ): Pair<HostSettingsView, MutableList<HostUiCommand>> {
        val intents = mutableListOf<HostUiCommand>()
        return HostSettingsViewFactory.create(
            catalog = uiCatalog,
            context = viewContext,
            mode = mode,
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

    private fun allConnectionCapabilities(): List<HostConnectionCapability> =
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
            WirelessHotspotMode.MANUAL,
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
            .filter { it.text.isNotBlank() && it.visibility == View.VISIBLE }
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
    fun supportedHeadUnitDiagnosticsAreVisibleAndRefreshableInBothModes() {
        val diagnosticState = state().copy(
            headUnitDiagnostics = HostHeadUnitDiagnosticsUiState(
                supported = true,
                status = "Latest read-only status",
                rows = listOf(
                    HostDiagnosticRow("Projection controller service", "Running"),
                    HostDiagnosticRow("Projection controller socket", "socket · listener observed"),
                ),
            ),
        )
        listOf(
            HostUiId("geekplay") to "SYSTEM",
            HostUiId("xcertplay") to "DIAGNOSTICS",
        ).forEach { (mode, category) ->
            val (settingsView, intents) = createSettingsView(
                mode = mode,
                initialState = diagnosticState,
            )
            settingsView.view.findTagged(category).performClick()

            val text = settingsView.view.visibleText()
            assertTrue(text.contains("Projection controller service"))
            assertTrue(text.contains("Running"))
            settingsView.view.descendants()
                .filterIsInstance<Button>()
                .single {
                    it.text == context.getString(
                        R.string.host_settings_head_unit_diagnostics_refresh,
                    )
                }
                .performClick()
            assertEquals(
                HostMaintenanceCommand.RefreshHeadUnitDiagnostics,
                intents.last(),
            )
            settingsView.close()
        }
    }

    @Test
    fun diagnosticValueAndLoadingChangesRefreshWithoutReplacingWorkspace() {
        listOf(
            HostUiId("geekplay") to "SYSTEM",
            HostUiId("xcertplay") to "DIAGNOSTICS",
        ).forEach { (mode, category) ->
            val initial = state().copy(
                headUnitDiagnostics = HostHeadUnitDiagnosticsUiState(
                    supported = true,
                    status = "Before refresh",
                    rows = listOf(HostDiagnosticRow("Controller", "Starting")),
                ),
                projectionControllerMaintenance =
                    HostProjectionControllerMaintenanceUiState(
                        supported = true,
                        status = "Before maintenance refresh",
                        rows = listOf(HostDiagnosticRow("Firmware", "Unknown")),
                        canRestoreOriginal = true,
                    ),
            )
            val (settingsView, _) = createSettingsView(
                mode = mode,
                initialState = initial,
            )
            settingsView.view.findTagged(category).performClick()
            val workspace = settingsView.view.findViewById<View>(
                R.id.host_settings_workspace,
            )

            settingsView.render(
                initial.copy(
                    headUnitDiagnostics = initial.headUnitDiagnostics.copy(
                        loading = true,
                        status = "Reading controller",
                        rows = listOf(HostDiagnosticRow("Controller", "Running")),
                    ),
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
            assertTrue(text.contains("Reading controller"))
            assertTrue(text.contains("Running"))
            assertTrue(text.contains("Reading firmware"))
            assertTrue(text.contains("Managed"))
            assertFalse(
                settingsView.view.descendants()
                    .filterIsInstance<Button>()
                    .single {
                        it.text == context.getString(
                            R.string.host_settings_head_unit_diagnostics_refreshing,
                        )
                    }
                    .isEnabled,
            )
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
    }

    @Test
    fun unsupportedHeadUnitDiagnosticsRemainHidden() {
        val (settingsView, _) = createSettingsView(HostUiId("xcertplay"))
        settingsView.view.findTagged("DIAGNOSTICS").performClick()

        assertFalse(
            settingsView.view.visibleText().contains(
                context.getString(R.string.host_settings_head_unit_diagnostics),
            ),
        )
        settingsView.close()
    }

    @Test
    fun controllerMaintenanceIsVisibleAndActionableInBothModes() {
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
        listOf(
            HostUiId("geekplay") to "SYSTEM",
            HostUiId("xcertplay") to "DIAGNOSTICS",
        ).forEach { (mode, category) ->
            val (settingsView, intents) = createSettingsView(
                mode = mode,
                initialState = maintenanceState,
            )
            settingsView.view.findTagged(category).performClick()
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
    }

    private fun categoryNames(mode: HostUiId): List<String> =
        when (mode) {
            HostUiId("geekplay") ->
                listOf("CONNECTION", "DRIVING", "DISPLAY", "SOUND", "SYSTEM")
            HostUiId("xcertplay") ->
                listOf(
                    "OVERVIEW",
                    "CONNECTION",
                    "DISPLAY",
                    "AUDIO",
                    "NAVIGATION",
                    "VEHICLE",
                    "LANGUAGE",
                    "ABOUT",
                    "DIAGNOSTICS",
                    "ADVANCED",
                )
            else -> error("Provider is not part of this shipped-UI contract test")
        }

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
            .filter { it.visibility == View.VISIBLE }
            .joinToString(separator = "\n") { it.text.toString() }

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
            expectedNavigationOrientation = LinearLayout.HORIZONTAL,
            expectedRailWidthDp = null,
            expectsColumns = false,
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
            expectedRailWidthDp = 160,
            expectsColumns = false,
        ),
        LayoutCase(
            widthPixels = 720,
            heightPixels = 400,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 72,
            expectsColumns = false,
            expectsIconOnlyNavigation = true,
        ),
        LayoutCase(
            widthPixels = 1_920,
            heightPixels = 720,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 200,
            expectsColumns = true,
        ),
        LayoutCase(
            widthPixels = 800,
            heightPixels = 480,
            densityDpi = DisplayMetrics.DENSITY_DEFAULT,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 160,
            expectsColumns = false,
        ),
        LayoutCase(
            widthPixels = 1_920,
            heightPixels = 1_080,
            densityDpi = DisplayMetrics.DENSITY_XXHIGH,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 72,
            expectsColumns = false,
            expectsIconOnlyNavigation = true,
        ),
        LayoutCase(
            widthPixels = 1_860,
            heightPixels = 2_480,
            densityDpi = 300,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 160,
            expectsColumns = false,
        ),
        LayoutCase(
            widthPixels = 2_480,
            heightPixels = 1_734,
            densityDpi = 300,
            expectedNavigationOrientation = LinearLayout.VERTICAL,
            expectedRailWidthDp = 185,
            expectsColumns = true,
        ),
        LayoutCase(
            widthPixels = 1_080,
            heightPixels = 1_920,
            densityDpi = DisplayMetrics.DENSITY_XXHIGH,
            expectedNavigationOrientation = LinearLayout.HORIZONTAL,
            expectedRailWidthDp = null,
            expectsColumns = false,
        ),
        LayoutCase(
            widthPixels = 1_080,
            heightPixels = 2_340,
            densityDpi = DisplayMetrics.DENSITY_XXXHIGH,
            expectedNavigationOrientation = LinearLayout.HORIZONTAL,
            expectedRailWidthDp = null,
            expectsColumns = false,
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
