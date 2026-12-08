package com.geekplay

import android.content.Context
import android.content.Intent
import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayStatus
import com.geekplay.projection.ProjectionProblem
import com.geekplay.ui.host.HostConnectionSetupAction
import com.geekplay.ui.host.HostConnectionStep
import com.geekplay.protocol.carplay.toProjectionProblem

/**
 * Owns the host-facing consequences of CarPlay session callbacks.
 *
 * Session ownership and stale-generation filtering stay in [CarPlaySessionController]. This
 * presenter translates accepted protocol callbacks into one connection presentation, hotspot
 * state and bounded host logging without giving the coordinator another copy of the protocol
 * state machine.
 */
internal class CarPlaySessionEventPresenter(
    private val context: Context,
    private val statusPresenter: CarPlayStatusPresenter,
    private val hotspotPresenter: CarPlayHotspotPresenter,
    private val connectionPresenter: CarPlayConnectionPresenter,
    private val log: (String) -> Unit,
    private val logProtocol: (Long, String) -> Unit,
    private val menuOpen: () -> Boolean,
    private val wirelessEnabled: () -> Boolean,
    private val moveTaskToBack: (Boolean) -> Boolean,
    private val startActivity: (Intent) -> Unit,
    private val updateDebugOverlays: () -> Unit,
    private val onSessionActiveAccepted: () -> Unit,
    private val onStartupVideo: () -> Unit = updateDebugOverlays,
    private val startupVideoFailed: () -> Boolean = { false },
    private val onConnectionFailure: (CarPlayFailure) -> Unit = {},
) : CarPlaySessionControllerObserver {
    override fun onSessionActive() {
        onSessionActiveAccepted()
        if (!menuOpen()) log("AirPlay session active")
    }

    override fun onSessionEnded() {
        if (startupVideoFailed()) return
        updateConnection(
            message = context.getString(R.string.carplay_status_session_ended),
            requiresAttention = true,
        )
        log("AirPlay session ended; protocol recovery scheduled")
    }

    override fun onHostUiRequested() {
        log("CarPlay requested the Android home screen")
        if (!moveTaskToBack(true)) {
            startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    override fun onTransportError(failure: CarPlayFailure) {
        if (startupVideoFailed()) return
        updateConnection(
            message = statusPresenter.present(failure),
            requiresAttention = true,
            problem = failure.toProjectionProblem(),
        )
        onConnectionFailure(failure)
        log(
            "CarPlay transport error: ${failure.detail}; protocol recovery scheduled",
        )
    }

    override fun onStatus(status: CarPlayStatus) {
        hotspotPresenter.accept(status, wirelessEnabled())
        val failure = status as? CarPlayStatus.Failed
        if (failure != null) {
            log("CarPlay connection failed: ${failure.failure.detail}")
            onConnectionFailure(failure.failure)
        }
        updateConnection(
            message = statusPresenter.present(status),
            step = carPlayStep(status) ?: connectionPresenter.state.step,
            requiresAttention = failure != null,
            retryAvailable = failure?.failure?.let {
                it.requiresUserAction && it.kind != CarPlayFailureKind.NETWORK_RELEASE
            } == true,
            problem = failure?.failure?.toProjectionProblem(),
            requiredSetupAction = when (status) {
                CarPlayStatus.WaitingForWifi -> HostConnectionSetupAction.OPEN_WIFI_SETTINGS
                CarPlayStatus.WaitingForSystemLocation -> HostConnectionSetupAction.OPEN_LOCATION_SETTINGS
                CarPlayStatus.WaitingForManualHotspot -> HostConnectionSetupAction.OPEN_HOTSPOT_SETTINGS
                else -> null
            },
        )
    }

    override fun onScreenStreamChanged(active: Boolean) {
        updateDebugOverlays()
    }

    override fun onStartupVideoChanged() = onStartupVideo()

    override fun onDebugLog(generation: Long, message: String) {
        if (!message.startsWith(PROTOCOL_TRACE_PREFIX)) {
            logProtocol(generation, message)
        }
    }

    private fun updateConnection(
        message: String,
        step: HostConnectionStep? = connectionPresenter.state.step,
        requiresAttention: Boolean = false,
        retryAvailable: Boolean = false,
        problem: ProjectionProblem? = null,
        requiredSetupAction: HostConnectionSetupAction? = null,
    ) {
        connectionPresenter.update(
            stage = message,
            step = step,
            requiresAttention = requiresAttention,
            retryAvailable = retryAvailable,
            problem = problem,
            requiredSetupAction = requiredSetupAction,
        )
    }

    /**
     * Coarse progress for the shared four-stage display.
     *
     * CarPlay's own state machine has many more states than the host shows; this mapping is the
     * only place the protocol's vocabulary is reduced to the user-visible stages.
     */
    private fun carPlayStep(status: CarPlayStatus): HostConnectionStep? =
        when (status) {
            CarPlayStatus.DiscoveringIphone,
            CarPlayStatus.DiscoveringMfi,
            CarPlayStatus.MfiReady,
            CarPlayStatus.WaitingForIphone,
            CarPlayStatus.WaitingForPairedIphone,
            CarPlayStatus.RequestingIphonePermission,
            CarPlayStatus.SelectingConfiguration,
            CarPlayStatus.WaitingForReenumeration,
            -> HostConnectionStep.DEVICE
            CarPlayStatus.WaitingForWifi,
            CarPlayStatus.WaitingForSystemLocation,
            CarPlayStatus.WaitingForManualHotspot,
            CarPlayStatus.WaitingForBluetooth,
            CarPlayStatus.StartingHotspot,
            is CarPlayStatus.HotspotReady,
            CarPlayStatus.ConnectingBluetooth,
            CarPlayStatus.OpeningDataPaths,
            CarPlayStatus.AttachingNetwork,
            -> HostConnectionStep.NETWORK
            CarPlayStatus.Pairing,
            CarPlayStatus.ConnectingControl,
            -> HostConnectionStep.AUTHENTICATION
            CarPlayStatus.RunningWireless,
            CarPlayStatus.WirelessActive,
            CarPlayStatus.RunningControl,
            CarPlayStatus.ControlEnded,
            -> HostConnectionStep.STARTING
            CarPlayStatus.WiredDeviceDetached, is CarPlayStatus.Failed -> null
        }

    private companion object {
        const val PROTOCOL_TRACE_PREFIX = "TRACE "
    }
}
