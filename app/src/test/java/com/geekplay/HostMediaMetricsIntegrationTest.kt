package com.geekplay

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.SettingsDocument
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.ui.host.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = ProjectionHostApplication::class)
class HostMediaMetricsIntegrationTest {
    @Test
    fun bothProtocolsUseOneHostOwnedOverlayAndMonitorAcrossSettingsAndRemounts() {
        for (protocol in listOf(ProtocolId("carplay"), ProtocolId("carlife"))) {
            val lifecycle = Robolectric.buildActivity(ComponentActivity::class.java).create()
            val activity = lifecycle.get()
            val initial = testProductSettings(host = HostSettings(mediaMetricsEnabled = true))
            val product = initial.copy(projection = initial.projection.withProtocol(protocol))
            val persistence = object : SettingsPersistence {
                override fun load() = SettingsDocument(product, ProtocolSettingsSnapshot.EMPTY)
                override fun save(value: SettingsDocument) = Unit
            }
            val composition = (RuntimeEnvironment.getApplication() as ProjectionHostApplication).hostComposition()
            val monitors = mutableListOf<MediaMetricsMonitor?>()
            HostStore(activity, composition.copy(settingsStore = persistence)).use { store ->
                store.mount(object : HostProtocolCoordinator {
                    override val protocolId = protocol
                    override fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) { monitors += monitor }
                    override fun onCreate(intent: Intent) = Unit
                    override fun canExitApplication() = true
                    override fun exitApplication() = Unit
                    override fun close() = Unit
                })
                lifecycle.start().resume()
                val state = HostSettingsUiState(
                    productIdentity = store.productIdentity, draft = product, settingsProtocol = protocol,
                    availableHotspotModes = listOf(WirelessHotspotMode.WIFI_P2P), hotspotSummary = "Not prepared",
                    manualHotspotError = null, appVersionName = "test", canExitApplication = true,
                )
                val callbacks = HostUiCallbacks({ _, _ -> false }, {}, {}, { _, _ -> }, HostCommandCallbacks({}, {}, {}, {}, {}))
                fun mount() = store.mountHostUi(state, HostVideoOutput.TEXTURE, callbacks).also {
                    activity.setContentView(it.root)
                }
                fun render(open: Boolean) = store.renderHostUi {
                    HostUiState(open, false, false, product.projection)
                }
                val first = mount()
                render(false)
                val firstView = first.root.descendants().filterIsInstance<HostMediaMetricsOverlayView>().single()
                val monitor = requireNotNull(monitors.last())
                store.attachMediaMetrics()
                assertSame(monitor, monitors.last())
                render(true)
                assertEquals(View.GONE, (firstView.parent as View).visibility)
                render(false)
                assertEquals(View.VISIBLE, (firstView.parent as View).visibility)
                val next = mount()
                render(false)
                assertEquals(1, next.root.descendants().filterIsInstance<HostMediaMetricsOverlayView>().count())
                assertSame(monitor, monitors.last())
                store.beginSettingsEdit()
                assertTrue(store.applySettingsCommand(HostSettingsCommand.ChangeHost(product.host.copy(mediaMetricsEnabled = false)),
                    HostConnectionUiState()) { error("Unexpected rejection: $it") })
                render(true)
                assertFalse(next.root.descendants().any { it is HostMediaMetricsOverlayView })
                assertNull(monitors.last())
            }
            lifecycle.pause().stop().destroy()
        }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
    }
}
