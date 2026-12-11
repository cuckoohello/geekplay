package com.geekplay

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.MotionEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.protocol.carlife.settings.CarLifeSettings
import com.geekplay.protocol.carlife.ui.CarLifeProtocolSettingsContribution
import com.geekplay.protocol.carlife.ui.R as CarLifeUiR
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.protocol.carplay.ui.CarPlayProtocolSettingsContribution
import com.geekplay.protocol.carplay.ui.CarPlayProtocolSettingsUiState
import com.geekplay.protocol.carplay.ui.R as CarPlayUiR
import com.geekplay.ui.geekplay.GeekPlayHostUi
import com.geekplay.ui.host.HostCommandCallbacks
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostDaytimeRunningLightStatus
import com.geekplay.ui.host.HostDaytimeRunningLightUiState
import com.geekplay.ui.host.HostMicrophoneTestUiState
import com.geekplay.ui.host.HostNavigationMixingReadback
import com.geekplay.ui.host.HostProjectionControllerMaintenanceUiState
import com.geekplay.ui.host.HostProtocolSettingsContributionCatalog
import com.geekplay.ui.host.HostSettingsCommand
import com.geekplay.ui.host.HostSettingsDynamicView
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostSettingsView
import com.geekplay.ui.host.HostVehicleCommand
import com.geekplay.ui.host.HostUiCommand
import com.geekplay.ui.host.R as HostR
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26], application = android.app.Application::class)
class GeekPlaySettingsDesignTest {
    private val size = DisplaySize(1920, 720)

    @Test
    fun usageStatisticsCanBeDisabledFromAcknowledgementsWithoutLeavingProjectionSettings() = withSettings { context, view, commands ->
        val initial = state(context).let { it.copy(connection = it.connection.copy(phase = HostConnectionPhase.CONNECTED)) }
        view.render(initial)
        view.open("SYSTEM", "about")
        assertNull(view.view.findViewWithTag<View>(HostSettingsDynamicView.USAGE_STATISTICS))
        val entry = view.view.descendants().filterIsInstance<Button>().single {
            it.contentDescription == context.getString(HostR.string.host_settings_acknowledgements_view)
        }
        entry.performClick()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        val root = dialog.window!!.decorView
        assertTrue(root.texts().contains(context.getString(HostR.string.host_settings_acknowledgements_body, initial.productIdentity.displayName)))
        val row = root.findViewWithTag<ViewGroup>(HostSettingsDynamicView.USAGE_STATISTICS)
        val toggle = row.descendants().filterIsInstance<Switch>().single()
        assertTrue(toggle.isChecked)
        assertTrue(row.isEnabled)
        row.performClick()
        assertEquals(listOf(HostSettingsCommand.SetUsageStatisticsEnabled(false)),
            commands.filterIsInstance<HostSettingsCommand.SetUsageStatisticsEnabled>())
        view.render(initial.copy(draft = initial.draft.copy(host = initial.draft.host.copy(usageStatisticsEnabled = false))))
        assertTrue(dialog.isShowing)
        assertSame(row, root.findViewWithTag<ViewGroup>(HostSettingsDynamicView.USAGE_STATISTICS))
        assertFalse(toggle.isChecked)
        dialog.dismiss()
        entry.performClick()
        val reopened = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertFalse(reopened.window!!.decorView.findViewWithTag<ViewGroup>(HostSettingsDynamicView.USAGE_STATISTICS)
            .descendants().filterIsInstance<Switch>().single().isChecked)
    }

    @Test
    fun audioChannelPickerOffersZeroToNineteenAndKeepsTheVolumeReminderVisible() = withSettings { context, view, commands ->
        val initial = state(context).let { initial -> initial.copy(draft = initial.draft.copy(audio = initial.draft.audio.copy(outputs =
            com.geekplay.vehicle.audio.AudioOutputSettings(3, com.geekplay.vehicle.audio.AudioOutputRoute(10, true),
                com.geekplay.vehicle.audio.AudioOutputRoute(9, true), com.geekplay.vehicle.audio.AudioOutputRoute(6, true))))) }
        view.render(initial)
        view.open("SOUND", "audio-output")
        view.view.descendants().filterIsInstance<Button>().single {
            it.contentDescription == context.getString(HostR.string.host_audio_channel_role_choose, "导航")
        }.performClick()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        val root = dialog.window!!.decorView
        val choices = root.descendants().filterIsInstance<Button>().filter { it.text.toString().toIntOrNull() != null }.toList()
        assertEquals((0..19).map(Int::toString), choices.map { it.text.toString() })
        assertTrue(root.texts().contains(context.getString(HostR.string.host_audio_sample_volume_hint)))
        choices.single { it.text == "18" }.performClick()
        assertEquals(HostSettingsCommand.SelectAudioChannel(com.geekplay.vehicle.audio.AudioOutputRole.NAVIGATION, 18),
            commands.filterIsInstance<HostSettingsCommand.SelectAudioChannel>().single())
        view.render(initial.copy(
            draft = initial.draft.copy(audio = initial.draft.audio.copy(outputs = initial.draft.audio.outputs.with(com.geekplay.vehicle.audio.AudioOutputRole.NAVIGATION, 18))),
            audioChannelSample = com.geekplay.ui.host.HostAudioChannelSampleUiState(18, com.geekplay.ui.host.HostAudioChannelSampleStatus.PLAYING),
        ))
        assertTrue(dialog.isShowing)
        assertTrue(choices.single { it.text == "18" }.isSelected)
        assertTrue(root.texts().any { it.contains("正在试听通道 18") })
        root.descendants().filterIsInstance<Button>().single { it.text == context.getString(HostR.string.host_audio_sample_stop) }.performClick()
        assertTrue(commands.contains(HostSettingsCommand.StopAudioChannelSample))
        dialog.dismiss()
    }

    @Test
    fun connectedAudioChannelsAreLockedAndBluetoothHidesUnusedSelectors() {
        withSettings(state = { state(it).copy(connection = state(it).connection.copy(phase = HostConnectionPhase.CONNECTED, disconnectEnabled = true)) }) { context, view, _ ->
            view.open("SOUND", "audio-output")
            val selectors = view.view.descendants().filterIsInstance<Button>().filter { it.text == context.getString(HostR.string.host_audio_channel_choose) }.toList()
            assertEquals(4, selectors.size)
            assertTrue(selectors.all { !it.isEnabled })
        }
        withSettings(state = { state(it).copy(protocolUiState = protocolState(hostAudio = false)) }) { context, view, _ ->
            view.open("SOUND", "audio-output")
            assertFalse(view.view.descendants().any { it.contentDescription?.toString()?.contains(context.getString(HostR.string.host_audio_channel_choose)) == true })
        }
    }

    @Test
    fun audioPlaybackModeIsOwnedByEachProtocolPage() = withSettings { context, view, _ ->
        view.open("CONNECTION", "protocol-carplay")
        assertFalse(
            view.view.texts().contains(
                context.getString(CarPlayUiR.string.host_settings_audio_output_projection_description),
            ),
        )

        view.open("SOUND", "sound-carplay")
        assertTrue(
            view.view.texts().contains(
                context.getString(CarPlayUiR.string.host_settings_audio_output_projection_description),
            ),
        )

        view.open("SOUND", "sound-carlife")
        assertTrue(
            view.view.texts().contains(
                context.getString(CarLifeUiR.string.carlife_settings_audio_output_projection_description),
            ),
        )

        view.open("SOUND", "audio-output")
        assertFalse(
            view.view.texts().contains(
                context.getString(CarLifeUiR.string.carlife_settings_audio_output_projection_description),
            ),
        )
    }

    @Test
    fun connectedSpeechFocusSwitchesEditTheSharedDraftAndRefreshInPlace() = withSettings { context, view, commands ->
        val initial = state(context).copy(connection = state(context).connection.copy(
            phase = HostConnectionPhase.CONNECTED, disconnectEnabled = true))
        view.render(initial)
        view.open("SOUND", "audio-output")
        var draft = initial.draft
        for ((role, label) in listOf(com.geekplay.vehicle.audio.AudioOutputRole.NAVIGATION to HostR.string.host_audio_role_navigation,
            com.geekplay.vehicle.audio.AudioOutputRole.ASSISTANT to HostR.string.host_audio_role_assistant,
            com.geekplay.vehicle.audio.AudioOutputRole.PHONE to HostR.string.host_audio_role_phone)) {
            val description = context.getString(HostR.string.host_audio_focus_role, context.getString(label))
            val row = view.view.descendants().filterIsInstance<LinearLayout>().single { it.contentDescription == description }
            val toggle = row.descendants().filterIsInstance<android.widget.Switch>().single()
            assertTrue(row.isEnabled)
            val old = draft.audio.outputs.requestsFocus(role)
            row.performClick()
            val changed = commands.filterIsInstance<HostSettingsCommand.ChangeAudio>().last().value
            assertEquals(!old, changed.outputs.requestsFocus(role))
            assertTrue(draft.audio.outputs.hasSameChannels(changed.outputs))
            draft = draft.copy(audio = changed)
            view.render(initial.copy(draft = draft))
            assertSame(row, view.view.descendants().filterIsInstance<LinearLayout>().single { it.contentDescription == description })
            assertEquals(!old, toggle.isChecked)
        }
    }

    @Test
    fun allE01SettingsGroupsUseTheApprovedThreePaneLayoutWithoutBrandChrome() = withSettings { context, view, _ ->
        val expected = linkedMapOf(
            "CONNECTION" to listOf("protocol-carplay", "protocol-carlife", "connection-status"),
            "DRIVING" to listOf("steering-wheel", "gestures", "location", "hud", "vehicle-lighting", "driving-carplay"),
            "DISPLAY" to listOf("appearance", "display-carplay", "display-carlife"),
            "SOUND" to listOf("audio-mixing", "audio-output", "microphone", "sound-carplay", "sound-carlife"),
            "SYSTEM" to listOf("startup", "language", "head-unit-status", "local-tools", "software-update", "about"),
        )
        val rail = view.view.findViewById<View>(HostR.id.host_settings_navigation_rail)
        val detail = view.view.findViewById<View>(HostR.id.host_settings_detail_pane)
        assertEquals(160, rail.width)
        assertEquals(360, view.view.findViewById<View>(HostR.id.host_settings_group_list).width)
        assertEquals(720, rail.height)
        assertNotNull(view.view.findViewById<View>(HostR.id.host_settings_back))
        val logo = context.getString(HostR.string.host_ui_product_logo, "GeekPlay")
        assertFalse(view.view.descendants().any { it.contentDescription == logo })
        for ((category, ids) in expected) {
            view.view.findViewWithTag<View>(category).performClick()
            view.view.layoutAt(size)
            val rows = view.view.descendants().filter { it.id == HostR.id.host_settings_group_row }.toList()
            assertEquals(ids, rows.map { it.tag })
            for (id in ids) {
                view.view.findViewWithTag<View>(id).performClick()
                view.view.layoutAt(size)
                assertSame(rail, view.view.findViewById<View>(HostR.id.host_settings_navigation_rail))
                assertSame(detail, view.view.findViewById<View>(HostR.id.host_settings_detail_pane))
                assertTrue("$id has no visible controls", detail.descendants().filterIsInstance<TextView>().any { it.width > 0 && it.height > 0 })
                detail.descendants().filterIsInstance<TextView>().forEach { text ->
                    assertTrue("$id text extends beyond its parent", text.right <= (text.parent as View).width)
                }
            }
        }
    }

    @Test
    fun compactSettingsShowGroupHeadersForEveryCategory() = withSettings(
        width = 720,
        height = 1280,
        orientation = Configuration.ORIENTATION_PORTRAIT,
    ) { _, view, _ ->
        val expected = linkedMapOf(
            "CONNECTION" to listOf("CarPlay", "CarLife", "连接状态"),
            "DRIVING" to listOf("方向盘按键", "返回方式", "位置共享"),
            "DISPLAY" to listOf("外观与显示区域", "CarPlay", "CarLife"),
            "SOUND" to listOf("播放与混音", "音频通道", "麦克风"),
            "SYSTEM" to listOf("开机启动", "语言与地区", "诊断"),
        )
        for ((category, titles) in expected) {
            view.view.findViewWithTag<View>(category).performClick()
            view.view.layoutAt(DisplaySize(720, 1280))
            val workspace = view.view.findViewById<View>(HostR.id.host_settings_workspace)
            val texts = workspace.texts()
            for (title in titles) {
                assertTrue("$category is missing group header $title", texts.contains(title))
            }
        }
    }

    @Test
    @Config(qualifiers = "w1920dp-h720dp-land-mdpi")
    fun keyboardHeightChangesKeepTheFocusedEditorAndItsDraftInPlace() = withSettings { context, view, _ ->
        view.open("DISPLAY", "display-carplay")
        shadowOf(Looper.getMainLooper()).idle()
        view.view.layoutAt(size)
        val editor = view.view.descendants().filterIsInstance<EditText>()
            .single { it.contentDescription == context.getString(com.geekplay.protocol.carplay.ui.R.string.host_settings_oem_label) }
        assertTrue(editor.requestFocus())
        editor.setText("Draft model")
        for (height in listOf(360, 720)) {
            view.view.layoutAt(DisplaySize(1920, height))
            shadowOf(Looper.getMainLooper()).idle()
            val current = view.view.descendants().filterIsInstance<EditText>()
                .single { it.contentDescription == editor.contentDescription }
            assertSame(editor, current)
            assertTrue(editor.hasFocus())
            assertEquals("Draft model", editor.text.toString())
        }
    }

    @Test
    fun unchangedRefreshDoesNotOverwriteThePendingBufferSelection() = withSettings { context, view, commands ->
        val initial = state(view.view.context)
        view.open("SOUND", "audio-mixing")
        shadowOf(Looper.getMainLooper()).idle()
        commands.clear()
        val spinner = view.view.descendants().filterIsInstance<Spinner>().single {
            it.contentDescription == context.getString(HostR.string.host_settings_audio_buffer)
        }
        val listener = requireNotNull(spinner.onItemSelectedListener)
        spinner.onItemSelectedListener = null
        spinner.setSelection(4)
        repeat(3) { view.render(initial) }
        assertEquals(4, spinner.selectedItemPosition)
        spinner.onItemSelectedListener = listener
        listener.onItemSelected(spinner, null, spinner.selectedItemPosition, spinner.selectedItemId)
        shadowOf(Looper.getMainLooper()).idle()
        val change = commands.filterIsInstance<HostSettingsCommand.ChangePerformance>().single()
        assertEquals(500, change.value.mainMediaAudioBufferDurationMs)
        view.render(initial.copy(draft = initial.draft.copy(performance = change.value)))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(4, spinner.selectedItemPosition)
        assertEquals(1, commands.filterIsInstance<HostSettingsCommand.ChangePerformance>().size)
    }

    @Test
    fun navigationMixingOffersSoftwareAndHardwareWhenSupported() {
        withSettings { context, view, commands ->
            view.open("SOUND", "audio-mixing")
            val buttons = view.view.findViewWithTag<View>(HostSettingsDynamicView.NAVIGATION_DUCKING)
                ?.descendants()?.filterIsInstance<Button>()?.toList().orEmpty()
            assertEquals(
                listOf(
                    context.getString(HostR.string.host_settings_navigation_ducking_mix),
                    context.getString(HostR.string.host_settings_navigation_ducking_software),
                    context.getString(HostR.string.host_settings_navigation_ducking_hardware),
                ),
                buttons.map { it.text.toString() },
            )
            assertTrue(buttons.all { it.isEnabled })
            buttons.single {
                it.text == context.getString(HostR.string.host_settings_navigation_ducking_software)
            }.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                NavigationAudioPolicy.SOFTWARE,
                commands.filterIsInstance<HostSettingsCommand.ChangeAudio>().last().value.navigationAudioPolicy,
            )
        }
    }

    @Test
    fun navigationMixingHidesHardwareWhenTheProfileDoesNotDeclareIt() {
        withSettings(
            state = {
                state(it).copy(
                    navigationMixingReadback = null,
                    navigationHardwareDuckingSupported = false,
                )
            },
        ) { context, view, _ ->
            view.open("SOUND", "audio-mixing")
            val hardwareLabel = context.getString(HostR.string.host_settings_navigation_ducking_hardware)
            val buttons = view.view.findViewWithTag<View>(HostSettingsDynamicView.NAVIGATION_DUCKING)
                ?.descendants()?.filterIsInstance<Button>()?.toList().orEmpty()
            assertTrue(buttons.isNotEmpty())
            assertTrue(buttons.none { it.text == hardwareLabel })
        }
    }

    @Test
    fun connectedAudioPageLocksBufferingButKeepsNavigationMixingEditable() {
        withSettings(state = { state(it).copy(connection = state(it).connection.copy(phase = HostConnectionPhase.CONNECTED, disconnectEnabled = true)) }) { context, view, _ ->
            view.open("SOUND", "audio-mixing")
            val buffer = view.view.descendants().filterIsInstance<Spinner>().single()
            val modes = view.view.findViewWithTag<View>(HostSettingsDynamicView.NAVIGATION_DUCKING)
                ?.descendants()?.filterIsInstance<Button>()?.toList().orEmpty()
            assertFalse(buffer.isEnabled)
            assertTrue(modes.isNotEmpty())
            assertTrue(modes.all { it.isEnabled })
            assertTrue(view.view.texts().contains(context.getString(HostR.string.host_settings_navigation_readback_hardware_off)))
        }
    }

    @Test
    fun bluetoothModeHidesMicrophoneButRetainsSharedConfiguration() {
        withSettings(state = { state(it).copy(protocolUiState = protocolState(hostAudio = false)) }) { context, view, _ ->
            view.open("SOUND", "audio-mixing")
            assertNull(view.view.findViewWithTag<View>("microphone"))
            assertFalse(view.view.descendants().filterIsInstance<Spinner>().single().isEnabled)
            val modes = view.view.findViewWithTag<View>(HostSettingsDynamicView.NAVIGATION_DUCKING)
                ?.descendants()?.filterIsInstance<Button>()?.toList().orEmpty()
            assertTrue(modes.isNotEmpty())
            assertTrue(modes.none { it.isEnabled })
            assertTrue(view.view.texts().contains(context.getString(HostR.string.host_settings_host_audio_unused)))
        }
    }

    @Test
    fun disabledVehicleSwitchCannotBeChangedByClickingItsParentRow() {
        withSettings(state = { state(it).copy(daytimeRunningLight = state(it).daytimeRunningLight.copy(enabled = false, status = HostDaytimeRunningLightStatus.READ_FAILED)) }) { context, view, commands ->
            view.open("DRIVING", "vehicle-lighting")
            val toggle = view.view.descendants().filterIsInstance<Switch>().single()
            assertFalse(toggle.isEnabled)
            (toggle.parent as View).performClick()
            assertTrue(commands.none { it is HostVehicleCommand.SetDaytimeRunningLight })
            assertTrue(view.view.texts().contains(context.getString(HostR.string.host_settings_daytime_running_lights_unavailable)))
        }
    }

    @Test
    fun changingPageRequestsTemporaryInteractionCleanupWithoutPersistingSettings() = withSettings { _, view, commands ->
        commands.clear()
        view.open("DRIVING", "steering-wheel")
        assertTrue(commands.contains(HostSettingsCommand.EndTransientInteraction))
        assertFalse(commands.contains(HostSettingsCommand.Persist))
        assertFalse(commands.contains(HostSettingsCommand.Save))
    }

    @Test
    fun groupSummariesAndSteeringActionsRemainVisibleAtBothE01Densities() {
        for (density in listOf(160, 240)) withSettings(densityDpi = density) { _, view, _ ->
            view.open("DRIVING", "steering-wheel")
            val workspace = view.view.findViewById<ScrollView>(HostR.id.host_settings_workspace)
            view.view.descendants().filterIsInstance<TextView>().filter { it.id == HostR.id.host_settings_group_note }.forEach { note ->
                for (line in 0 until note.lineCount) {
                    assertEquals("density=$density summary: ${note.text}", 0, note.layout.getEllipsisCount(line))
                }
                assertTrue(note.layout.getLineEnd(note.lineCount - 1) >= note.text.length)
            }
            workspace.descendants().filterIsInstance<Button>().forEach { button ->
                val bounds = android.graphics.Rect()
                button.getDrawingRect(bounds)
                workspace.offsetDescendantRectToMyCoords(button, bounds)
                assertTrue("density=$density action below viewport: ${button.text} $bounds", bounds.bottom <= workspace.height)
            }
        }
    }

    @Test
    fun pageHeadersExplainSharedProtocolAndVehicleOwnership() = withSettings { context, view, _ ->
        view.open("SOUND", "audio-mixing")
        assertEquals(context.getString(HostR.string.host_settings_scope_shared), view.view.findViewById<TextView>(HostR.id.host_settings_scope).text)
        view.open("SOUND", "audio-output")
        assertEquals(context.getString(HostR.string.host_settings_scope_shared), view.view.findViewById<TextView>(HostR.id.host_settings_scope).text)
        view.open("DRIVING", "hud")
        assertEquals(context.getString(HostR.string.host_settings_scope_vehicle), view.view.findViewById<TextView>(HostR.id.host_settings_scope).text)
        view.open("DISPLAY", "display-carplay")
        assertNull(view.view.findViewById<TextView>(HostR.id.host_settings_scope))
        assertTrue(
            view.view.findViewById<View>(HostR.id.host_settings_detail_pane)
                .texts()
                .contains("CarPlay"),
        )
    }

    @Test
    fun returnInstructionsFollowOnlyTheSelectedMethodWithoutMovingTheFooter() = withSettings { context, view, _ ->
        view.open("DRIVING", "gestures")
        val before = view.view.findViewById<View>(HostR.id.host_settings_feedback)
        val bottom = before.bottom
        assertTrue(view.view.texts().contains(context.getString(HostR.string.host_settings_return_button_description)))
        view.view.descendants().filterIsInstance<Button>().single {
            it.text == context.getString(HostR.string.host_settings_return_three_finger)
        }.performClick()
        view.view.layoutAt(size)
        assertTrue(view.view.texts().contains(context.getString(HostR.string.host_settings_return_swipe_description)))
        assertFalse(view.view.texts().contains(context.getString(HostR.string.host_settings_return_button_description)))
        assertTrue(view.view.texts().contains(context.getString(HostR.string.host_settings_return_method_description)))
        assertSame(before, view.view.findViewById<View>(HostR.id.host_settings_feedback))
        assertEquals(bottom, before.bottom)
    }

    @Test
    fun displayAreaSwitchesKeepTheirMeaningAndExplainDevicesWithoutBars() = withSettings { context, view, commands ->
        view.open("DISPLAY", "appearance")
        val top = view.view.descendants().filterIsInstance<Switch>().single {
            it.contentDescription == context.getString(HostR.string.host_settings_hide_top_bar)
        }
        (top.parent as View).performClick()
        val host = commands.filterIsInstance<HostSettingsCommand.ChangeHost>().single().value
        assertFalse(host.hideTopBar)
        assertTrue(host.hideBottomBar)
        assertTrue(view.view.texts().contains(context.getString(HostR.string.host_settings_hide_top_bar_description)))
        assertTrue(view.view.texts().contains(context.getString(HostR.string.host_settings_hide_bottom_bar_description)))
    }

    @Test
    fun connectingKeepsReadOnlyInformationAndExplicitExitAvailable() {
        withSettings(state = { state(it).copy(connection = state(it).connection.copy(phase = HostConnectionPhase.CONNECTING, disconnectEnabled = true)) }) { _, view, _ ->
            view.open("SYSTEM", "about")
            assertTrue(view.view.findViewWithTag<View>(com.geekplay.ui.host.HostSettingsDynamicView.READ_ONLY_INFORMATION).isEnabled)
            assertTrue(view.view.findViewWithTag<View>(com.geekplay.ui.host.HostSettingsDynamicView.EXIT_APPLICATION).isEnabled)
        }
        withSettings(state = { state(it).copy(connection = state(it).connection.copy(phase = HostConnectionPhase.STOPPING)) }) { _, view, _ ->
            view.open("SYSTEM", "about")
            assertTrue(view.view.findViewWithTag<View>(com.geekplay.ui.host.HostSettingsDynamicView.READ_ONLY_INFORMATION).isEnabled)
            assertFalse(view.view.findViewWithTag<View>(com.geekplay.ui.host.HostSettingsDynamicView.EXIT_APPLICATION).isEnabled)
        }
    }

    @Test
    fun wrappedSegmentedButtonsStayInsideTheirImmediateContainer() {
        for (density in listOf(160, 240)) withSettings(densityDpi = density) { _, view, _ ->
            for ((category, group) in listOf(
                "DISPLAY" to "appearance",
                "DISPLAY" to "display-carplay",
                "CONNECTION" to "protocol-carplay",
                "CONNECTION" to "protocol-carlife",
                "SOUND" to "audio-output",
            )) {
                view.open(category, group)
                view.view.descendants().filterIsInstance<Button>().forEach { button ->
                    val parent = button.parent as View
                    assertTrue("$density $group ${button.text} above container", button.top >= 0)
                    assertTrue("$density $group ${button.text} below container ${button.bottom}/${parent.height}", button.bottom <= parent.height)
                    assertTrue(button.left >= 0 && button.right <= parent.width)
                }
            }
        }
    }

    @Test
    fun settingsContentUsesTheMeasuredPaneWidthAtBothE01Densities() {
        for (density in listOf(160, 240)) withSettings(densityDpi = density) { _, view, _ ->
            view.open("CONNECTION", "protocol-carplay")
            val workspace = view.view.findViewById<ScrollView>(HostR.id.host_settings_workspace)
            val content = workspace.getChildAt(0) as ViewGroup
            val blocks = content.getChildAt(0)
            assertEquals(
                "density=$density content must fit the actual padded pane",
                content.width - content.paddingLeft - content.paddingRight,
                blocks.width,
            )
        }
    }

    @Test
    fun commonLocationCopySurvivesTheMergedProtocolResources() = withSettings { context, view, _ ->
        view.open("DRIVING", "location")
        val detail = view.view.findViewById<View>(HostR.id.host_settings_detail_pane)
        assertEquals("报告车机位置", context.getString(HostR.string.host_settings_location_reporting))
        assertTrue(detail.texts().contains("报告车机位置"))
        assertFalse(detail.texts().any { it.contains("CarPlay") })
    }

    private fun protocolState(hostAudio: Boolean = true) = CarPlayProtocolSettingsUiState(
        assetsEditable = true, artwork = null,
        advancedAudioMappingSupported = false, softwareHevcDecoderSupported = false, usesHostAudioOutput = hostAudio,
    )

    private fun state(context: Context): HostSettingsUiState {
        val capabilities = listOf(ProtocolId("carplay"), ProtocolId("carlife")).flatMap { protocol ->
            listOf(ConnectionMethodKind.USB, ConnectionMethodKind.WIRELESS).map { kind ->
                testHostConnectionCapability(protocol, kind, true, protocolDisplayName = if (protocol.value == "carplay") "CarPlay" else "CarLife",
                    networkModes = if (kind == ConnectionMethodKind.WIRELESS) setOf(WirelessHotspotMode.WIFI_P2P, WirelessHotspotMode.HEAD_UNIT_HOTSPOT) else emptySet())
            }
        }
        return HostSettingsUiState(
            productIdentity = ProductIdentity("GeekPlay", "geekplay"), draft = testProductSettings(host = HostSettings(appearance = HostAppearance.DARK)),
            protocolSettings = ProtocolSettingsSnapshot.EMPTY
                .with(CarPlaySettings.KEY, CarPlaySettings(oemLabel = "GEELY"))
                .with(CarLifeSettings.KEY, CarLifeSettings()),
            protocolSettingsContributions = HostProtocolSettingsContributionCatalog(
                listOf(
                    CarPlayProtocolSettingsContribution(),
                    CarLifeProtocolSettingsContribution(),
                ),
            ),
            protocolUiState = protocolState(), availableHotspotModes = listOf(WirelessHotspotMode.WIFI_P2P, WirelessHotspotMode.HEAD_UNIT_HOTSPOT),
            hotspotSummary = "Not prepared", manualHotspotError = null, headUnitHotspotNeedsCredentials = false, hudSupported = true,
            daytimeRunningLight = HostDaytimeRunningLightUiState(supported = true, enabled = true, status = HostDaytimeRunningLightStatus.READY),
            navigationMixingReadback = HostNavigationMixingReadback(NavigationAudioPolicy.MIX),
            navigationHardwareDuckingSupported = true,
            projectionControllerMaintenance = HostProjectionControllerMaintenanceUiState(supported = true, status = "Not inspected"),
            appVersionName = "2.0.0", canExitApplication = true, connection = HostConnectionUiState(capabilities = capabilities),
        )
    }

    private fun withSettings(
        densityDpi: Int = 160,
        width: Int = 1920,
        height: Int = 720,
        orientation: Int = Configuration.ORIENTATION_LANDSCAPE,
        state: (Context) -> HostSettingsUiState = ::state,
        block: (Context, HostSettingsView, MutableList<HostUiCommand>) -> Unit,
    ) {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val config = Configuration(activity.get().resources.configuration).apply {
            this.densityDpi = densityDpi
            screenWidthDp = width * 160 / densityDpi
            screenHeightDp = height * 160 / densityDpi
            this.orientation = orientation
            setLocale(Locale.SIMPLIFIED_CHINESE)
        }
        val context = activity.get().createConfigurationContext(config).also {
            it.resources.displayMetrics.widthPixels = width
            it.resources.displayMetrics.heightPixels = height
        }
        val commands = mutableListOf<HostUiCommand>()
        val view = GeekPlayHostUi.createSettingsView(context, state(context), commands = HostCommandCallbacks(
            settings = commands::add, connection = commands::add, protocol = commands::add, vehicle = commands::add, maintenance = commands::add,
        ))
        activity.get().setContentView(view.view)
        view.view.layoutAt(DisplaySize(width, height))
        try { block(context, view, commands) } finally { view.close(); activity.pause().stop().destroy() }
    }

    private fun HostSettingsView.open(category: String, group: String) {
        view.findViewWithTag<View>(category).performClick()
        view.findViewWithTag<View>(group).performClick()
        view.layoutAt(size)
    }

    private fun View.layoutAt(size: DisplaySize) {
        measure(View.MeasureSpec.makeMeasureSpec(size.widthPixels, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(size.heightPixels, View.MeasureSpec.EXACTLY))
        layout(0, 0, size.widthPixels, size.heightPixels)
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).descendants())
    }

    private fun View.texts() = descendants().filterIsInstance<TextView>().map { it.text.toString() }.toList()
}
