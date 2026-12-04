package com.geekplay

import androidx.activity.ComponentActivity
import android.content.Intent
import android.content.pm.ActivityInfo
import com.geekplay.application.ProjectionApplication
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionAudioSettings
import com.geekplay.configuration.SettingsDocument
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.projection.runtime.AudioSettingsSession
import com.geekplay.projection.runtime.ProjectionRuntimeCatalog
import com.geekplay.projection.runtime.ProjectionRuntimeKey
import com.geekplay.projection.runtime.ProjectionSession
import com.geekplay.projection.runtime.ProjectionSessionCloseResult
import com.geekplay.projection.runtime.ProjectionSessionIdentity
import com.geekplay.projection.runtime.ProjectionSessionLifecycleObserver
import com.geekplay.projection.runtime.ProjectionStartRequest
import com.geekplay.projection.runtime.StartProjectionResult
import com.geekplay.projection.runtime.TypedProjectionRuntimeRegistration
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostSettingsCommand
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.HeadUnitDisplayProfile
import com.geekplay.vehicle.HeadUnitOrientation
import com.geekplay.vehicle.input.VehicleInputSink
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputRouter
import com.geekplay.vehicle.input.VehicleButtonPhase
import android.view.KeyEvent
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = ProjectionHostApplication::class)
class HostSharedSettingsTest {
    @Test
    fun focusOnlyEditsApplyToEitherProtocolWithoutWritingThePlatformMixingSwitch() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).create()
        val product = testProductSettings()
        val sessions = listOf(ProtocolId("carplay"), ProtocolId("carlife")).map {
            Session(product.projection.methodKeyFor(it))
        }
        val application = ProjectionApplication(runtimeCatalog = ProjectionRuntimeCatalog(sessions.map { session ->
            TypedProjectionRuntimeRegistration(ProjectionRuntimeKey(session.protocolId, Request::class.java, Session::class.java)) { session }
        }))
        val persistence = object : SettingsPersistence {
            var document = SettingsDocument(product, ProtocolSettingsSnapshot.EMPTY)
            override fun load() = document
            override fun save(value: SettingsDocument) { document = value }
        }
        val composition = (RuntimeEnvironment.getApplication() as ProjectionHostApplication).hostComposition()
        HostStore(activity.get(), composition.copy(projectionApplication = application, settingsStore = persistence,
            navigationAudioAdapter = com.geekplay.platform.android.audio.NavigationAudioAdapter {
                error("A focus edit must not write the platform mixing switch")
            })).use { store ->
            store.settings.beginEdit()
            val connected = HostConnectionUiState(phase = HostConnectionPhase.CONNECTED, disconnectEnabled = true)
            for (session in sessions) {
                assertTrue(application.start(Request(session.connectionMethod)) is StartProjectionResult.Started)
                session.observer.onActive()
                val before = store.settings.draftProduct.audio
                val outputs = before.outputs.withFocus(com.geekplay.vehicle.audio.AudioOutputRole.ASSISTANT,
                    !before.outputs.assistant.requestFocus)
                val command = HostSettingsCommand.ChangeAudio(before.copy(outputs = outputs))
                assertTrue(store.applySettingsCommand(command, connected) { error("Unexpected rejection: $it") })
                assertTrue(store.applySettingsCommand(command, connected) { error("Unexpected rejection: $it") })
                assertEquals(listOf(outputs), session.focusUpdates)
                assertTrue(session.applied.isEmpty())
                assertFalse(store.applySettingsCommand(HostSettingsCommand.ChangeAudio(before.copy(outputs =
                    outputs.with(com.geekplay.vehicle.audio.AudioOutputRole.ASSISTANT, 19))), connected) { error("Unexpected rejection: $it") })
                assertTrue(store.persistSettingsDraft())
                assertEquals(outputs, persistence.document.product.audio.outputs)
                application.stopProtocol(session.protocolId, 0)
            }
        }
        activity.destroy()
    }
    @Test
    fun ordinaryAndPlatformVoiceKeysShareTheSettingAndForegroundPolicyWhileReleaseIsPreserved() {
        val activity = Robolectric.buildActivity(FocusedActivity::class.java).create()
        val product = testProductSettings()
        val session = Session(product.projection.methodKeyFor(ProtocolId("carplay")))
        val application = ProjectionApplication(
            runtimeCatalog = ProjectionRuntimeCatalog(listOf(TypedProjectionRuntimeRegistration(
                ProjectionRuntimeKey(session.protocolId, Request::class.java, Session::class.java),
            ) { session })),
            vehicleInputRouter = VehicleInputRouter(executor = Executor(Runnable::run)),
        )
        val persistence = object : SettingsPersistence {
            var document = SettingsDocument(product, ProtocolSettingsSnapshot.EMPTY)
            override fun load() = document
            override fun save(value: SettingsDocument) { document = value }
        }
        val composition = (RuntimeEnvironment.getApplication() as ProjectionHostApplication).hostComposition()
        HostStore(activity.get(), composition.copy(projectionApplication = application, settingsStore = persistence)).use { store ->
            store.mount(object : HostProtocolCoordinator {
                override fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) = Unit
                override val protocolId = session.protocolId
                override val projectionScreenActive = true
                override fun onCreate(intent: Intent) = Unit
                override fun canExitApplication() = true
                override fun exitApplication() = Unit
                override fun close() = Unit
            })
            assertTrue(application.start(Request(session.connectionMethod)) is StartProjectionResult.Started)
            session.observer.onActive()
            val pressed = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOICE_ASSIST)
            val released = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOICE_ASSIST)
            assertTrue(store.onKeyDown(pressed.keyCode, pressed))
            assertTrue(store.submitVehicleInput(VehicleInput.VoiceAssistant))
            store.settings.beginEdit()
            assertFalse(store.submitVehicleInput(VehicleInput.VoiceAssistant))
            val connected = HostConnectionUiState(phase = HostConnectionPhase.CONNECTED, disconnectEnabled = true)
            assertTrue(store.applySettingsCommand(HostSettingsCommand.ChangeHost(
                product.host.copy(voiceKeyTakeoverEnabled = false),
            ), connected) { error("unexpected rejection: $it") })
            store.saveSettingsDraft()
            store.updateSteeringWheelBindings(store.settings.currentProduct.steeringWheel)
            assertTrue(store.onKeyUp(released.keyCode, released))
            assertFalse(store.onKeyDown(pressed.keyCode, pressed))
            assertFalse(store.submitVehicleInput(VehicleInput.VoiceAssistant))
            assertEquals(listOf(
                VehicleInput.VoiceButton(VehicleButtonPhase.PRESSED),
                VehicleInput.VoiceAssistant,
                VehicleInput.VoiceButton(VehicleButtonPhase.RELEASED),
            ), session.inputs)
            store.settings.beginEdit()
            store.settings.editProduct { it.copy(host = it.host.copy(voiceKeyTakeoverEnabled = true)) }
            store.saveSettingsDraft()
            activity.get().focused = false
            assertFalse(store.onKeyDown(pressed.keyCode, pressed))
            assertFalse(store.submitVehicleInput(VehicleInput.VoiceAssistant))
            assertTrue(store.submitVehicleInput(VehicleInput.MediaPlayPause))
            application.stopProtocol(session.protocolId, 0)
            activity.get().focused = true
            assertFalse(store.submitVehicleInput(VehicleInput.VoiceAssistant))
        }
        activity.destroy()
    }

    class FocusedActivity : ComponentActivity() {
        var focused = true
        override fun hasWindowFocus(): Boolean = focused
    }

    @Test
    fun hostAppliesProfileOrientationBeforeEitherProtocolStartsWithoutUsingReferencePixels() {
        val composition = (RuntimeEnvironment.getApplication() as ProjectionHostApplication).hostComposition()
        val orientations = mapOf(
            HeadUnitOrientation.ADAPTIVE to ActivityInfo.SCREEN_ORIENTATION_FULL_USER,
            HeadUnitOrientation.FIXED_LANDSCAPE to ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            HeadUnitOrientation.FIXED_PORTRAIT to ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
        )
        for (protocol in listOf(ProtocolId("carplay"), ProtocolId("carlife"))) {
            for ((orientation, expected) in orientations) {
                for (reference in listOf(null, DisplaySize(1_920, 720))) {
                    val activity = Robolectric.buildActivity(ComponentActivity::class.java).create()
                    HostStore(
                        activity.get(),
                        composition.copy(displayProfile = HeadUnitDisplayProfile(reference, orientation)),
                    ).use { store ->
                        var started = false
                        store.mount(object : HostProtocolCoordinator {
                            override fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) = Unit
                            override val protocolId = protocol
                            override fun onCreate(intent: Intent) {
                                assertEquals(expected, activity.get().requestedOrientation)
                                started = true
                            }
                            override fun canExitApplication() = true
                            override fun exitApplication() = Unit
                            override fun close() = Unit
                        })
                        store.onCreate(Intent())
                        assertTrue(started)
                    }
                    activity.destroy()
                }
            }
        }
    }

    @Test
    fun incompleteInactiveHotspotDoesNotBlockSavingAppearanceOrClosingSettings() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).create()
        val product = testProductSettings().withNetwork(
            CarLifeConnectionMethods.HOTSPOT,
            ProjectionNetworkSettings(
                wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                manualHotspotSsid = "Previously saved hotspot",
            ),
        )
        val persistence = object : SettingsPersistence {
            var document = SettingsDocument(product, ProtocolSettingsSnapshot.EMPTY)
            override fun load() = document
            override fun save(value: SettingsDocument) { document = value }
        }
        val composition = (RuntimeEnvironment.getApplication() as ProjectionHostApplication).hostComposition()
        HostStore(activity.get(), composition.copy(settingsStore = persistence)).use { store ->
            store.settings.beginEdit()
            store.settings.editProduct { it.copy(manualHotspot = it.manualHotspot.copy(ssid = "")) }
            val idle = HostConnectionUiState(phase = HostConnectionPhase.IDLE)
            val appearance = HostSettingsCommand.ChangeHost(product.host.copy(appearance = HostAppearance.DARK))

            assertTrue(store.manualHotspotError() != null)
            assertTrue(store.applySettingsCommand(appearance, idle) { error("unexpected rejection: $it") })
            assertTrue(store.applySettingsCommand(HostSettingsCommand.Persist, idle) { error("unexpected rejection: $it") })
            assertEquals(HostAppearance.DARK, persistence.document.product.host.appearance)
            assertEquals(product.manualHotspot, persistence.document.product.manualHotspot)
            assertEquals("", store.settings.draftProduct.manualHotspot.ssid)

            val commit = store.saveSettingsDraft()
            assertFalse(store.settings.isEditing)
            assertEquals(HostAppearance.DARK, commit.current.host.appearance)
            assertEquals(product.manualHotspot, commit.current.manualHotspot)
        }
        activity.destroy()
    }

    @Test
    fun oneNavigationPreferenceFollowsTheActiveProtocolAndRejectsFailedUpdates() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).create()
        val product = testProductSettings()
        val carPlay = Session(product.projection.methodKeyFor(ProtocolId("carplay")))
        val carLife = Session(product.projection.methodKeyFor(ProtocolId("carlife")))
        val application = ProjectionApplication(runtimeCatalog = ProjectionRuntimeCatalog(listOf(carPlay, carLife).map { session ->
            TypedProjectionRuntimeRegistration(
                ProjectionRuntimeKey(session.protocolId, Request::class.java, Session::class.java),
            ) { session }
        }))
        val persistence = object : SettingsPersistence {
            var document = SettingsDocument(product, ProtocolSettingsSnapshot.EMPTY)
            override fun load() = document
            override fun save(value: SettingsDocument) { document = value }
        }
        val composition = (RuntimeEnvironment.getApplication() as ProjectionHostApplication).hostComposition()
        HostStore(activity.get(), composition.copy(projectionApplication = application, settingsStore = persistence)).use { store ->
            store.settings.beginEdit()
            val connected = HostConnectionUiState(phase = HostConnectionPhase.CONNECTED, disconnectEnabled = true)
            val duck = HostSettingsCommand.ChangeAudio(ProjectionAudioSettings(NavigationAudioPolicy.HARDWARE))
            val mix = HostSettingsCommand.ChangeAudio(ProjectionAudioSettings(NavigationAudioPolicy.MIX))

            assertTrue(application.start(Request(carPlay.connectionMethod)) is StartProjectionResult.Started)
            assertTrue(store.applySettingsCommand(duck, connected) { error("unexpected rejection: $it") })
            assertTrue(store.applySettingsCommand(duck, connected) { error("unexpected rejection: $it") })
            assertEquals(listOf(NavigationAudioPolicy.HARDWARE), carPlay.applied)
            assertTrue(store.persistSettingsDraft())
            assertEquals(NavigationAudioPolicy.HARDWARE, persistence.load().product.audio.navigationAudioPolicy)
            application.stopProtocol(carPlay.protocolId, 0)

            assertTrue(application.start(Request(carLife.connectionMethod)) is StartProjectionResult.Started)
            carLife.allowOverride = false
            assertFalse(store.applySettingsCommand(mix, connected) { error("unexpected rejection: $it") })
            assertEquals(NavigationAudioPolicy.HARDWARE, store.settings.draftProduct.audio.navigationAudioPolicy)
            carLife.allowOverride = true
            assertTrue(store.applySettingsCommand(mix, connected) { error("unexpected rejection: $it") })
            assertEquals(listOf(NavigationAudioPolicy.MIX), carLife.applied)
            assertTrue(store.persistSettingsDraft())
            assertEquals(NavigationAudioPolicy.MIX, persistence.load().product.audio.navigationAudioPolicy)
            application.stopProtocol(carLife.protocolId, 0)
        }
        activity.destroy()
    }

    private data class Request(override val connectionMethod: ConnectionMethodKey) : ProjectionStartRequest

    private class Session(override val connectionMethod: ConnectionMethodKey) : ProjectionSession, AudioSettingsSession {
        override val identity = ProjectionSessionIdentity()
        val inputs = mutableListOf<VehicleInput>()
        lateinit var observer: ProjectionSessionLifecycleObserver
        override val inputSink = VehicleInputSink { inputs += it; true }
        val applied = mutableListOf<NavigationAudioPolicy>()
        val focusUpdates = mutableListOf<com.geekplay.vehicle.audio.AudioOutputSettings>()
        var allowOverride = true

        override fun start(observer: ProjectionSessionLifecycleObserver) { this.observer = observer }
        override fun closeAndAwait(warningTimeoutMillis: Long) = ProjectionSessionCloseResult(true, false)
        override fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean {
            if (!allowOverride) return false
            focusUpdates += settings
            return true
        }
        override fun updateNavigationAudioPolicy(policy: NavigationAudioPolicy): Boolean {
            if (!allowOverride) return false
            applied += policy
            return true
        }
    }
}
