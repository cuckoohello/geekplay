package com.geekplay

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Button
import android.widget.ProgressBar
import androidx.activity.ComponentActivity
import com.geekplay.configuration.SettingsDocument
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.ui.geekplay.geekPlayHostPalette
import com.geekplay.ui.host.R as HostR
import com.geekplay.vehicle.audio.AudioOutputRole
import com.geekplay.vehicle.input.VehicleInputCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HeadUnitSetupTest {
    @Test
    fun learningAKeySavesOnlyWhenTheUserBindsItInTheSameRow() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val root = FrameLayout(activity)
        activity.setContentView(root)
        val persistence = MemorySettings()
        val settings = HostSettingsController(persistence)
        val setup = HeadUnitSetupController(activity, settings, { true }, true, { it(false) }, {})
        setup.use {
            setup.open(root, geekPlayHostPalette(dark = true))
            assertFalse(root.allText("View suggestions"))
            assertFalse(root.allText("HUD"))
            assertFalse(root.allText(activity.getString(R.string.setup_mic)))
            root.text(activity.getString(R.string.setup_steering)).parent.parent.let { it as View }.performClick()
            val buttons = root.descendants().filterIsInstance<Button>().filter { it.text == activity.getString(R.string.setup_key_learn) }.toList()
            assertEquals(3, buttons.size)
            buttons[1].performClick()
            assertTrue(setup.captureKey(193))
            assertEquals(0, persistence.writes)
            assertTrue(root.allText(activity.getString(R.string.setup_key_detected, 193)))
            root.text(activity.getString(R.string.setup_key_bind)).performClick()
            assertEquals(1, persistence.writes)
            assertEquals(VehicleInputCommand.MEDIA_NEXT, settings.currentProduct.steeringWheel.keyMappings[193])
            assertTrue(root.allText(activity.getString(R.string.setup_key_code, 193)))
            assertTrue(root.allText(activity.getString(R.string.setup_steering)))
        }
    }

    @Test
    fun aBoundKeyShowsItsExistingActionAndReplacingItRequiresConfirmation() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val root = FrameLayout(activity)
        activity.setContentView(root)
        val persistence = MemorySettings()
        val settings = HostSettingsController(persistence)
        HeadUnitSetupController(activity, settings, { true }, false, { it(false) }, {}).use { setup ->
            setup.open(root, geekPlayHostPalette(dark = true))
            root.text(activity.getString(R.string.setup_steering)).parent.parent.let { it as View }.performClick()
            fun learn(index: Int) = root.descendants().filterIsInstance<Button>()
                .filter { it.text == activity.getString(R.string.setup_key_learn) }.elementAt(index).performClick()
            learn(0)
            assertTrue(setup.captureKey(88))
            assertEquals(0, persistence.writes)
            assertEquals(VehicleInputCommand.MEDIA_PREVIOUS, settings.currentProduct.steeringWheel.keyMappings[89])

            learn(1)
            assertTrue(setup.captureKey(85))
            assertTrue(root.allText(activity.getString(R.string.setup_key_replaces, 85, activity.getString(R.string.setup_play_pause))))
            assertEquals(0, persistence.writes)
            root.text(activity.getString(R.string.setup_key_cancel)).performClick()
            assertEquals(VehicleInputCommand.MEDIA_PLAY_PAUSE, settings.currentProduct.steeringWheel.keyMappings[85])
            assertEquals(0, persistence.writes)

            learn(1)
            assertTrue(setup.captureKey(85))
            root.text(activity.getString(R.string.setup_key_replace)).performClick()
            val saved = settings.currentProduct.steeringWheel.keyMappings
            assertEquals(VehicleInputCommand.MEDIA_NEXT, saved[85])
            assertNull(saved[87])
            assertEquals(VehicleInputCommand.MEDIA_PREVIOUS, saved[88])
            assertEquals(1, persistence.writes)
            assertTrue(root.allText(activity.getString(R.string.setup_key_code, 85)))
        }
    }

    @Test
    fun applyingProductAndProtocolSuggestionsSavesOnceAndKeepsUnrelatedDraftInput() {
        val persistence = MemorySettings()
        val settings = HostSettingsController(persistence)
        settings.beginEdit()
        settings.editProduct { it.copy(host = it.host.copy(hideTopBar = !it.host.hideTopBar)) }
        settings.applySetup(
            { it.copy(performance = it.performance.copy(mainMediaAudioBufferDurationMs = 500)) },
            { it.with(
                CarPlaySettings.KEY,
                it.require(CarPlaySettings.KEY).copy(
                    hevcEnabled = false,
                    targetVideoFrameRate = 25,
                ),
            ) },
        )
        assertEquals(1, persistence.writes)
        assertEquals(
            500,
            persistence.document.product.performance.mainMediaAudioBufferDurationMs,
        )
        assertEquals(
            25,
            persistence.document.protocol.require(CarPlaySettings.KEY).targetVideoFrameRate,
        )
        assertFalse(persistence.document.protocol.require(CarPlaySettings.KEY).hevcEnabled)
        assertTrue(settings.draftProduct.host.hideTopBar != persistence.document.product.host.hideTopBar)
    }

    @Test
    fun openingSoundKeepsChannelButtonsInTheChooserAndClosingStopsFocus() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val root = FrameLayout(activity)
        activity.setContentView(root)
        val persistence = MemorySettings()
        val manager = shadowOf(activity.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        HeadUnitSetupController(activity, HostSettingsController(persistence), { true },
            false, { it(false) }, {}).use { setup ->
            setup.open(root, geekPlayHostPalette(dark = true))
            root.text(activity.getString(R.string.setup_sound)).parent.parent.let { it as View }.performClick()
            val actions = root.descendants().filterIsInstance<Button>().toList()
            assertTrue(actions.none { it.text.toString().toIntOrNull() != null })
            assertEquals(4, actions.count { it.text == activity.getString(HostR.string.host_audio_channel_choose) })
            val choose = actions.single { it.contentDescription == activity.getString(HostR.string.host_audio_channel_role_choose,
                activity.getString(R.string.setup_navigation)) }
            choose.performClick()
            val picker = ShadowDialog.getLatestDialog()
            val content = picker.window!!.decorView
            val channels = content.descendants().filterIsInstance<Button>().mapNotNull { it.text.toString().toIntOrNull() }.toList()
            assertEquals((0..19).toList(), channels)
            assertTrue(content.allText(activity.getString(R.string.setup_sound_prompt, 3)))
            assertFalse(content.allText(activity.getString(HostR.string.host_audio_sample_stop)))
            content.text("3").performClick()
            assertEquals(3, manager.lastAudioFocusRequest.streamType)
            assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, manager.lastAudioFocusRequest.durationHint)
            picker.dismiss()
            shadowOf(Looper.getMainLooper()).idle()
            assertSame(manager.lastAudioFocusRequest.listener, manager.lastAbandonedAudioFocusListener)
            activity.onBackPressedDispatcher.onBackPressed()
            assertEquals(0, persistence.writes)
            root.text(activity.getString(R.string.setup_sound)).parent.parent.let { it as View }.performClick()
            root.text(activity.getString(R.string.setup_mic_open)).performClick()
            assertTrue(root.descendants().filterIsInstance<ProgressBar>().any { it.max == 100 })
            assertFalse(root.text(activity.getString(R.string.setup_mic_replay)).isEnabled)
        }
    }

    @Test
    fun usingThePreviewedChannelSavesItImmediatelyWithoutLeavingSound() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val root = FrameLayout(activity)
        activity.setContentView(root)
        val persistence = MemorySettings()
        HeadUnitSetupController(activity, HostSettingsController(persistence), { true },
            false, { it(false) }, {}).use { setup ->
            setup.open(root, geekPlayHostPalette(dark = true))
            root.text(activity.getString(R.string.setup_sound)).parent.parent.let { it as View }.performClick()
            root.chooseChannel(activity, R.string.setup_phone)
            val picker = ShadowDialog.getLatestDialog()
            val content = picker.window!!.decorView
            val useChannel = content.text(activity.getString(HostR.string.host_audio_channel_use))
            val looper = shadowOf(Looper.getMainLooper())
            assertTrue(useChannel.isShown)
            assertFalse(useChannel.isEnabled)
            assertTrue(content.allText(activity.getString(R.string.setup_sound_phone_adjust)))
            content.text("3").performClick()
            assertTrue(content.allText(activity.getString(R.string.setup_sound_phone_adjust_now)))
            assertTrue(content.allText(activity.getString(R.string.setup_sound_seconds, 3)))
            looper.idleFor(Duration.ofSeconds(1))
            assertTrue(content.allText(activity.getString(R.string.setup_sound_seconds, 2)))
            looper.idleFor(Duration.ofMillis(1_500))
            assertTrue(content.allText(activity.getString(R.string.setup_sound_seconds, 1)))
            assertFalse(useChannel.isEnabled)
            useChannel.performClick()
            assertEquals(0, persistence.writes)
            looper.idleFor(Duration.ofMillis(500))
            assertTrue(content.allText(activity.getString(R.string.setup_sound_finished, 3)))
            assertTrue(useChannel.isEnabled)
            setup.configurationChanged()
            looper.idle()
            assertTrue(picker.isShowing)
            assertTrue(useChannel.isEnabled)
            assertEquals(0, persistence.writes)
            useChannel.performClick()
            assertFalse(picker.isShowing)
            assertEquals(3, persistence.document.product.audio.outputs[AudioOutputRole.PHONE])
            assertNull(persistence.document.product.audio.outputs[AudioOutputRole.NAVIGATION])
            assertEquals(1, persistence.writes)
            assertTrue(root.allText(activity.getString(R.string.setup_channel_value, 3)))
            assertTrue(root.allText(activity.getString(R.string.setup_sound)))
        }
    }

    @Test
    fun focusLossKeepsThePreviewUnsavableEvenAfterItsOriginalDeadline() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val root = FrameLayout(activity)
        activity.setContentView(root)
        val persistence = MemorySettings()
        val manager = shadowOf(activity.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        HeadUnitSetupController(activity, HostSettingsController(persistence), { true },
            false, { it(false) }, {}).use { setup ->
            setup.open(root, geekPlayHostPalette(dark = true))
            root.text(activity.getString(R.string.setup_sound)).parent.parent.let { it as View }.performClick()
            root.chooseChannel(activity, R.string.setup_phone)
            val content = ShadowDialog.getLatestDialog().window!!.decorView
            content.text("3").performClick()
            val looper = shadowOf(Looper.getMainLooper())
            looper.idleFor(Duration.ofSeconds(2))
            manager.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            looper.idleFor(Duration.ofSeconds(2))
            assertTrue(content.allText(activity.getString(R.string.setup_sound_interrupted)))
            assertFalse(content.text(activity.getString(HostR.string.host_audio_channel_use)).isEnabled)
            assertEquals(0, persistence.writes)
        }
    }

    private fun View.chooseChannel(activity: ComponentActivity, roleLabel: Int) = descendants().filterIsInstance<Button>()
        .single { it.contentDescription == activity.getString(HostR.string.host_audio_channel_role_choose, activity.getString(roleLabel)) }
        .performClick()

    private fun View.allText(value: String) = descendants().filterIsInstance<TextView>().any { it.text.toString() == value }
    private fun View.text(value: String) = descendants().filterIsInstance<TextView>().first { it.text.toString() == value }
    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
    }

    private class MemorySettings : SettingsPersistence {
        var document = SettingsDocument(testProductSettings(), ProtocolSettingsSnapshot.EMPTY.with(CarPlaySettings.KEY, CarPlaySettings()))
        var writes = 0
        override fun load() = document
        override fun save(value: SettingsDocument) { document = value; writes++ }
    }
}
