package com.geekplay

import com.geekplay.protocol.carlife.CarLifeFailure
import com.geekplay.protocol.carlife.CarLifeFailureKind
import com.geekplay.protocol.carlife.CarLifeStatus
import com.geekplay.ui.host.HostConnectionStep
import com.geekplay.ui.host.HostVideoGeometry
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeSessionEventPresenterTest {
    private val context
        get() = RuntimeEnvironment.getApplication().applicationContext
    private lateinit var connection: CarLifeConnectionPresenter
    private val attached = mutableListOf<DisplaySize>()
    private val failures = mutableListOf<CarLifeFailure>()
    private val logs = mutableListOf<String>()
    private val geometries = mutableListOf<HostVideoGeometry>()
    private val stages = mutableListOf<Triple<String, Boolean, HostConnectionStep?>>()
    private var recoveryHandoffs = 0
    private var renders = 0
    private var presentStopped = true

    @Before
    fun setUp() {
        connection = CarLifeConnectionPresenter()
    }

    @Test
    fun acceptedStatusUpdatesNetworkGeometryAndStageWithoutOwningSessionState() {
        val presenter = presenter()

        presenter.onStatus(
            CarLifeStatus.WirelessNetworkReady(
                ssid = "CarLife",
                passphrase = "password",
                band = "5 GHz",
                channel = 149,
            ),
        )
        presenter.onStatus(CarLifeStatus.VideoConfigured(1_280, 720))

        assertTrue(connection.state.wirelessNetworkSummary.contains("CarLife"))
        assertEquals(1_280, geometries.single().canvasWidth)
        assertEquals(2, stages.size)
        assertTrue(stages.all { !it.second })
        assertEquals(listOf(HostConnectionStep.NETWORK, HostConnectionStep.STARTING), stages.map { it.third })
    }

    @Test
    fun failuresAndSessionEndDispositionRemainTypedCoordinatorCallbacks() {
        val presenter = presenter()
        val failure = CarLifeFailure(CarLifeFailureKind.INTERNAL, "failed")

        presenter.onStatus(CarLifeStatus.Failed(failure))
        presenter.onSessionEnded(CarLifeSessionEndDisposition.RECOVERY_HANDOFF)
        presenter.onSessionEnded(CarLifeSessionEndDisposition.STOPPED)

        assertEquals(listOf(failure), failures)
        assertEquals(1, recoveryHandoffs)
        assertEquals(
            context.getString(R.string.carlife_status_session_ended),
            stages.single().first,
        )
        assertTrue(stages.single().second)

        presentStopped = false
        presenter.onSessionEnded(CarLifeSessionEndDisposition.STOPPED)
        assertEquals(1, stages.size)
    }

    @Test
    fun stoppingAfterNetworkReleaseFailureDoesNotReplaceTheFailureMessage() {
        val failure = CarLifeFailure(CarLifeFailureKind.NETWORK_RELEASE_FAILED, "group query timed out")
        val presentation = CarLifeFailurePresenter(context).present(failure)
        connection.updateStage(presentation.stage, requiresAttention = true, problem = presentation.problem)

        presenter().onSessionEnded(CarLifeSessionEndDisposition.STOPPED)

        assertTrue(stages.isEmpty())
        assertEquals(1, renders)
        assertEquals(context.getString(R.string.projection_failure_network_release), connection.state.stage)
        assertEquals(com.geekplay.projection.RequiredUserAction.RESTART_APP, connection.state.problem?.requiredAction)
    }

    @Test
    fun attachmentDebugAndStreamEventsKeepTheirOriginalHostEffects() {
        val presenter = presenter()
        val size = DisplaySize(1_920, 720)

        presenter.onSessionAttached(size)
        presenter.onDebugLog("ready")
        presenter.onScreenStreamChanged(true)

        assertEquals(listOf(size), attached)
        assertEquals(listOf("ready"), logs)
        assertEquals(1, renders)
    }

    private fun presenter() = CarLifeSessionEventPresenter(
        statusPresenter = CarLifeStatusPresenter(context),
        connectionPresenter = connection,
        onSessionAttachedAccepted = attached::add,
        onRecoveryHandoff = { recoveryHandoffs += 1 },
        shouldPresentStoppedSession = { presentStopped },
        onFailure = failures::add,
        log = logs::add,
        showVideoGeometry = geometries::add,
        showStage = { stage, attention, step -> stages += Triple(stage, attention, step) },
        render = { renders += 1 },
    )
}
