package com.geekplay

import android.content.Context
import android.content.Intent
import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.orchestration.CarPlayStatus
import com.geekplay.projection.ProjectionProblemCategory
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
        hotspot = CarPlayHotspotPresenter(context).apply { reset(wirelessEnabled = true) }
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
        assertTrue(hotspot.summary(true).isNotBlank())
        assertEquals(2, overlayUpdates)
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

    private fun presenter(moveToBack: Boolean = true) =
        CarPlaySessionEventPresenter(
            context = context,
            statusPresenter = CarPlayStatusPresenter(context) { true },
            hotspotPresenter = hotspot,
            connectionPresenter = connection,
            log = logs::add,
            logProtocol = { generation, message ->
                protocolLogs += generation to message
            },
            menuOpen = { false },
            wirelessEnabled = { true },
            moveTaskToBack = { moveToBack },
            startActivity = activities::add,
            updateDebugOverlays = { overlayUpdates += 1 },
            onSessionActiveAccepted = { nightModeSyncs += 1 },
        )
}
