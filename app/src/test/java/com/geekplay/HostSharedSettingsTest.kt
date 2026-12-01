package com.geekplay

import androidx.activity.ComponentActivity
import com.geekplay.application.ProjectionApplication
import com.geekplay.configuration.ProjectionAudioSettings
import com.geekplay.configuration.SettingsDocument
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.projection.runtime.NavigationAudioPolicySession
import com.geekplay.projection.runtime.ProjectionRuntimeCatalog
import com.geekplay.projection.runtime.ProjectionRuntimeKey
import com.geekplay.projection.runtime.ProjectionSession
import com.geekplay.projection.runtime.ProjectionSessionCloseResult
import com.geekplay.projection.runtime.ProjectionSessionIdentity
import com.geekplay.projection.runtime.ProjectionSessionLifecycleObserver
import com.geekplay.projection.runtime.ProjectionStartRequest
import com.geekplay.projection.runtime.StartProjectionResult
import com.geekplay.projection.runtime.TypedProjectionRuntimeRegistration
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostSettingsCommand
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import com.geekplay.vehicle.input.VehicleInputSink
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
            val duck = HostSettingsCommand.ChangeAudio(ProjectionAudioSettings(NavigationAudioPolicy.DUCK))
            val mix = HostSettingsCommand.ChangeAudio(ProjectionAudioSettings(NavigationAudioPolicy.MIX))

            assertTrue(application.start(Request(carPlay.connectionMethod)) is StartProjectionResult.Started)
            assertTrue(store.applySettingsCommand(duck, connected) { error("unexpected rejection: $it") })
            assertTrue(store.applySettingsCommand(duck, connected) { error("unexpected rejection: $it") })
            assertEquals(listOf(NavigationAudioPolicy.DUCK), carPlay.applied)
            assertTrue(store.persistSettingsDraftIfValid())
            assertEquals(NavigationAudioPolicy.DUCK, persistence.load().product.audio.navigationAudioPolicy)
            application.stopProtocol(carPlay.protocolId, 0)

            assertTrue(application.start(Request(carLife.connectionMethod)) is StartProjectionResult.Started)
            carLife.allowOverride = false
            assertFalse(store.applySettingsCommand(mix, connected) { error("unexpected rejection: $it") })
            assertEquals(NavigationAudioPolicy.DUCK, store.settings.draftProduct.audio.navigationAudioPolicy)
            carLife.allowOverride = true
            assertTrue(store.applySettingsCommand(mix, connected) { error("unexpected rejection: $it") })
            assertEquals(listOf(NavigationAudioPolicy.MIX), carLife.applied)
            assertTrue(store.persistSettingsDraftIfValid())
            assertEquals(NavigationAudioPolicy.MIX, persistence.load().product.audio.navigationAudioPolicy)
            application.stopProtocol(carLife.protocolId, 0)
        }
        activity.destroy()
    }

    private data class Request(override val connectionMethod: ConnectionMethodKey) : ProjectionStartRequest

    private class Session(override val connectionMethod: ConnectionMethodKey) : ProjectionSession, NavigationAudioPolicySession {
        override val identity = ProjectionSessionIdentity()
        override val inputSink = VehicleInputSink { false }
        val applied = mutableListOf<NavigationAudioPolicy>()
        var allowOverride = true

        override fun start(observer: ProjectionSessionLifecycleObserver) = Unit
        override fun closeAndAwait(warningTimeoutMillis: Long) = ProjectionSessionCloseResult(true, false)
        override fun updateNavigationAudioPolicy(policy: NavigationAudioPolicy): Boolean {
            if (!allowOverride) return false
            applied += policy
            return true
        }
    }
}
