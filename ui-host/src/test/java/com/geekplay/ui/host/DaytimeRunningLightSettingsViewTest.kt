package com.geekplay.ui.host

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Switch
import android.widget.TextView
import com.geekplay.configuration.HostUiId
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.ui.xcertplay.XcertPlayHostUiProvider
import com.geekplay.ui.geekplay.GeekPlayHostUiProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class DaytimeRunningLightSettingsViewTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()
    private val uiCatalog = HostUiCatalog(
        listOf(GeekPlayHostUiProvider, XcertPlayHostUiProvider),
    )

    @Test
    fun bothInterfacesExposeTheSameTypedVehicleLightingCommand() {
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val intents = mutableListOf<HostVehicleCommand>()
            val settingsView = HostSettingsViewFactory.create(
                catalog = uiCatalog,
                context = context,
                mode = mode,
                initialState = state(
                    HostDaytimeRunningLightUiState(
                        supported = true,
                        checked = false,
                        enabled = true,
                        status = HostDaytimeRunningLightStatus.READY,
                    ),
                ),
                commands = HostCommandCallbacks(
                    settings = {},
                    connection = {},
                    protocol = {},
                    vehicle = intents::add,
                    maintenance = {},
                ),
            )
            settingsView.openDrivingSettings(mode)

            val toggle = settingsView.daytimeRunningLightToggle()
            assertFalse(toggle.isChecked)
            assertTrue(toggle.isEnabled)
            toggle.isChecked = true
            assertEquals(
                listOf(HostVehicleCommand.SetDaytimeRunningLight(enabled = true)),
                intents,
            )

            settingsView.close()
        }
    }

    @Test
    fun runtimeUpdatesKeepTheScrollableTreeAndControlBoundsStable() {
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val ready = state(
                HostDaytimeRunningLightUiState(
                    supported = true,
                    checked = false,
                    enabled = true,
                    status = HostDaytimeRunningLightStatus.READY,
                ),
            )
            val settingsView = HostSettingsViewFactory.create(
                catalog = uiCatalog,
                context = context,
                mode = mode,
                initialState = ready,
                commands = noOpCommands(),
            )
            settingsView.openDrivingSettings(mode)
            settingsView.view.layoutAt(width = 1_280, height = 720)
            val workspace = settingsView.view.findViewById<View>(
                R.id.host_settings_workspace,
            )
            val originalToggle = settingsView.daytimeRunningLightToggle()
            val originalHeight = originalToggle.parentRow().height

            settingsView.render(
                ready.copy(
                    daytimeRunningLight = ready.daytimeRunningLight.copy(
                        enabled = false,
                        status = HostDaytimeRunningLightStatus.UPDATING,
                    ),
                ),
            )
            settingsView.view.layoutAt(width = 1_280, height = 720)

            assertTrue(
                workspace === settingsView.view.findViewById<View>(
                    R.id.host_settings_workspace,
                ),
            )
            assertTrue(originalToggle === settingsView.daytimeRunningLightToggle())
            assertFalse(originalToggle.isEnabled)
            assertEquals(originalHeight, originalToggle.parentRow().height)
            assertTrue(
                settingsView.view.visibleText().contains(
                    context.getString(
                        R.string.host_settings_daytime_running_lights_updating,
                    ),
                ),
            )

            settingsView.render(
                ready.copy(
                    daytimeRunningLight = ready.daytimeRunningLight.copy(
                        enabled = true,
                        status = HostDaytimeRunningLightStatus.COMMAND_REJECTED,
                    ),
                ),
            )
            assertTrue(originalToggle.isEnabled)
            assertTrue(
                settingsView.view.visibleText().contains(
                    context.getString(
                        R.string.host_settings_daytime_running_lights_write_rejected,
                    ),
                ),
            )
            settingsView.close()
        }
    }

    @Test
    fun unsupportedProfilesDoNotExposeVehicleLightingControls() {
        listOf(HostUiId("geekplay"), HostUiId("xcertplay")).forEach { mode ->
            val settingsView = HostSettingsViewFactory.create(
                catalog = uiCatalog,
                context = context,
                mode = mode,
                initialState = state(HostDaytimeRunningLightUiState()),
                commands = noOpCommands(),
            )
            settingsView.openDrivingSettings(mode)

            assertFalse(
                settingsView.view.visibleText().contains(
                    context.getString(R.string.host_settings_daytime_running_lights),
                ),
            )
            settingsView.close()
        }
    }

    private fun noOpCommands() = HostCommandCallbacks(
        settings = {},
        connection = {},
        protocol = {},
        vehicle = {},
        maintenance = {},
    )

    private fun state(
        daytimeRunningLight: HostDaytimeRunningLightUiState,
    ): HostSettingsUiState =
        HostSettingsUiState(
            productIdentity =
                com.geekplay.configuration.ProductIdentity("Test Product", "test-product"),
            draft = testProductSettings(),
            availableHotspotModes = listOf(WirelessHotspotMode.WIFI_P2P),
            hotspotSummary = "Stopped",
            manualHotspotError = null,
            daytimeRunningLight = daytimeRunningLight,
            appVersionName = "test",
            canExitApplication = true,
            connection = HostConnectionUiState(
                capabilities = listOf(
                    testHostConnectionCapability(
                        protocol = com.geekplay.projection.ProtocolId("carplay"),
                        kind = com.geekplay.projection.ConnectionMethodKind.WIRELESS,
                        available = true,
                        methodKey = com.geekplay.projection.ConnectionMethodKey(
                            com.geekplay.projection.ProtocolId("carplay"),
                            com.geekplay.projection.ConnectionMethodId(
                                "bluetooth-bootstrap",
                            ),
                        ),
                        protocolDisplayName = "CarPlay",
                    ),
                ),
            ),
        )

    private fun HostSettingsView.daytimeRunningLightToggle(): Switch =
        view.descendants()
            .filterIsInstance<Switch>()
            .single {
                it.contentDescription ==
                    context.getString(R.string.host_settings_daytime_running_lights)
            }

    private fun HostSettingsView.openDrivingSettings(mode: HostUiId) {
        if (mode == HostUiId("geekplay")) view.findTagged("DRIVING").performClick()
    }

    private fun Switch.parentRow(): View = parent as View

    private fun View.findTagged(tag: String): View =
        descendants().first { it.tag == tag }

    private fun View.visibleText(): String =
        descendants()
            .filterIsInstance<TextView>()
            .filter { it.visibility == View.VISIBLE }
            .joinToString(separator = "\n") { it.text.toString() }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) {
                yieldAll(getChildAt(index).descendants())
            }
        }
    }

    private fun View.layoutAt(width: Int, height: Int) {
        measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, width, height)
    }
}
