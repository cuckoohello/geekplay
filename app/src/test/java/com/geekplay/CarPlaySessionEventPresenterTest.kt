package com.geekplay

import android.content.Context
import android.content.Intent
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.orchestration.CarPlayStatus
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.ui.host.HostConnectionSetupAction
import com.geekplay.ui.host.HostConnectionStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPlaySessionEventPresenterTest {
    private lateinit var context: Context
    private lateinit var connection: CarPlayConnectionPresenter
    private lateinit var hotspot: CarPlayHotspotPresenter
    private val logs = mutableListOf<String>()
    private val protocolLogs = mutableListOf<Pair<Long, String>>()
    private val activities = mutableListOf<Intent>()
    private var overlayUpdates = 0
    private var nightModeSyncs = 0

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        connection = CarPlayConnectionPresenter { overlayUpdates += 1 }
        hotspot = CarPlayHotspotPresenter(context)
    }

    @Test
    fun statusAtomicallyUpdatesHotspotConnectionAndFailurePolicy() {
        val presenter = presenter()
        val failure = CarPlayFailure(
            stage = CarPlayFailureStage.WIRELESS_NETWORK,
            kind = CarPlayFailureKind.NETWORK_SETUP,
            detail = "network unavailable",
        )

        presenter.onStatus(CarPlayStatus.StartingHotspot)
        presenter.onStatus(CarPlayStatus.Failed(failure))

        assertEquals(context.getString(R.string.carplay_failure_wireless_network), connection.state.stage)
        assertEquals(HostConnectionStep.NETWORK, connection.state.step)
        assertTrue(connection.state.requiresAttention)
        assertTrue(connection.state.retryAvailable)
        assertEquals(ProjectionProblemCategory.NETWORK, connection.state.problem?.category)
        assertTrue(logs.single().contains("network unavailable"))
        assertTrue(hotspot.summary(true, WirelessHotspotMode.WIFI_P2P).isNotBlank())
        assertEquals(2, overlayUpdates)
    }

    @Test
    fun wifiOffOffersSetupWithoutFailureAndWifiReadyClearsIt() {
        val presenter = presenter()
        presenter.onStatus(CarPlayStatus.WaitingForWifi)
        assertEquals(context.getString(R.string.carplay_status_waiting_wifi), connection.state.stage)
        assertEquals(HostConnectionSetupAction.OPEN_WIFI_SETTINGS, connection.state.requiredSetupAction)
        assertFalse(connection.state.requiresAttention)
        assertFalse(connection.state.retryAvailable)
        assertNull(connection.state.problem)

        presenter.onStatus(CarPlayStatus.StartingHotspot)
        assertNull(connection.state.requiredSetupAction)
        assertEquals(HostConnectionStep.NETWORK, connection.state.step)
    }

    @Test
    fun missingManualHotspotIsASetupPromptNotAConnectionFailure() {
        val presenter = presenter()
        presenter.onStatus(CarPlayStatus.WaitingForManualHotspot)
        assertEquals(context.getString(R.string.carplay_status_waiting_manual_hotspot), connection.state.stage)
        assertEquals(HostConnectionSetupAction.OPEN_HOTSPOT_SETTINGS, connection.state.requiredSetupAction)
        assertFalse(connection.state.requiresAttention)
        assertFalse(connection.state.retryAvailable)
        assertNull(connection.state.problem)

        presenter.onStatus(CarPlayStatus.ConnectingBluetooth)
        assertNull(connection.state.requiredSetupAction)
    }

    @Test
    fun networkUpdatesWhileSettingsAreOpenKeepTheActiveNetworkSummary() {
        val presenter = presenter(menuOpen = true)
        presenter.onStatus(CarPlayStatus.HotspotReady("GeekPlay", "5 GHz", 149,
            "02:00:00:00:00:01", "192.168.43.1", "OEM hotspot"))
        presenter.onStatus(CarPlayStatus.WirelessActive)
        val summary = hotspot.summary(true, WirelessHotspotMode.HEAD_UNIT_HOTSPOT)
        assertTrue(summary.startsWith("Head-unit hotspot: Active"))
        assertTrue(summary.contains("SSID: GeekPlay"))
        assertFalse(summary.contains("Not used for projection"))
    }

    @Test
    fun networkReleaseFailureShowsTheSpecificMessageWithoutRecommendingRetry() {
        val failure = CarPlayFailure(
            stage = CarPlayFailureStage.WIRELESS_NETWORK,
            kind = CarPlayFailureKind.NETWORK_RELEASE,
            detail = "group removal timed out",
        )
        presenter().onStatus(CarPlayStatus.Failed(failure))

        assertTrue(failure.requiresUserAction)
        assertEquals(context.getString(R.string.projection_failure_network_release), connection.state.stage)
        assertFalse(connection.state.retryAvailable)
        assertEquals(com.geekplay.projection.RequiredUserAction.RESTART_APP, connection.state.problem?.requiredAction)
    }

    @Test
    fun successClearsAPreviousFailureAndFiltersProtocolTraceNoise() {
        val presenter = presenter()
        presenter.onStatus(
            CarPlayStatus.Failed(
                CarPlayFailure(
                    stage = CarPlayFailureStage.WIRELESS_BLUETOOTH_DISCOVERY,
                    kind = CarPlayFailureKind.DEVICE_DISCOVERY,
                    detail = "missing phone",
                ),
            ),
        )

        assertNull(connection.state.step)
        presenter.onStatus(CarPlayStatus.WirelessActive)
        presenter.onDebugLog(7, "TRACE packet")
        presenter.onDebugLog(7, "wireless ready")

        assertEquals(context.getString(R.string.carplay_status_wireless_active), connection.state.stage)
        assertEquals(HostConnectionStep.STARTING, connection.state.step)
        assertFalse(connection.state.requiresAttention)
        assertFalse(connection.state.retryAvailable)
        assertNull(connection.state.problem)
        assertEquals(listOf(7L to "wireless ready"), protocolLogs)
    }

    @Test
    fun usbReenumerationRemainsInTheDeviceStepUntilDataPathsOpen() {
        val presenter = presenter()
        presenter.onStatus(CarPlayStatus.SelectingConfiguration)
        assertEquals(HostConnectionStep.DEVICE, connection.state.step)
        presenter.onStatus(CarPlayStatus.WaitingForReenumeration)
        assertEquals(HostConnectionStep.DEVICE, connection.state.step)
        presenter.onStatus(CarPlayStatus.OpeningDataPaths)
        assertEquals(HostConnectionStep.NETWORK, connection.state.step)
    }

    @Test
    fun activeSessionSyncsNightModeAndHomeRequestUsesFallbackWhenNeeded() {
        val presenter = presenter(moveToBack = false)

        presenter.onSessionActive()
        presenter.onHostUiRequested()

        assertEquals(1, nightModeSyncs)
        assertTrue(logs.contains("AirPlay session active"))
        assertEquals(Intent.ACTION_MAIN, activities.single().action)
        assertTrue(activities.single().categories.orEmpty().contains(Intent.CATEGORY_HOME))
    }

    private fun presenter(moveToBack: Boolean = true, menuOpen: Boolean = false) =
        CarPlaySessionEventPresenter(
            context = context,
            statusPresenter = CarPlayStatusPresenter(context) { true },
            hotspotPresenter = hotspot,
            connectionPresenter = connection,
            log = logs::add,
            logProtocol = { generation, message ->
                protocolLogs += generation to message
            },
            menuOpen = { menuOpen },
            wirelessEnabled = { true },
            moveTaskToBack = { moveToBack },
            startActivity = activities::add,
            updateDebugOverlays = { overlayUpdates += 1 },
            onSessionActiveAccepted = { nightModeSyncs += 1 },
        )
}
