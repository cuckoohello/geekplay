package com.geekplay

import android.content.Intent
import com.geekplay.protocol.carlife.CarLifeFailure
import com.geekplay.protocol.carlife.CarLifeStatus
import com.geekplay.ui.host.HostConnectionStep
import com.geekplay.ui.host.HostVideoGeometry
import com.geekplay.vehicle.DisplaySize

/**
 * Applies already generation-filtered CarLife session events to host presentation sidecars.
 *
 * The session controller retains observer generation and attachment ownership. Failure policy,
 * restart decisions and resource cleanup remain coordinator callbacks; this type only keeps the
 * accepted event-to-presentation translation out of the lifecycle coordinator.
 */
internal class CarLifeSessionEventPresenter(
    private val statusPresenter: CarLifeStatusPresenter,
    private val connectionPresenter: CarLifeConnectionPresenter,
    private val onSessionAttachedAccepted: (DisplaySize) -> Unit,
    private val onRecoveryHandoff: () -> Unit,
    private val shouldPresentStoppedSession: () -> Boolean,
    private val onFailure: (CarLifeFailure) -> Unit,
    private val log: (String) -> Unit,
    private val startActivity: (Intent) -> Unit,
    private val showVideoGeometry: (HostVideoGeometry) -> Unit,
    private val showStage: (String, Boolean, HostConnectionStep?) -> Unit,
    private val render: () -> Unit,
) : CarLifeSessionControllerObserver {
    override fun onSessionAttached(displaySize: DisplaySize) {
        onSessionAttachedAccepted(displaySize)
    }

    override fun onSessionEnded(disposition: CarLifeSessionEndDisposition) {
        when (disposition) {
            CarLifeSessionEndDisposition.RECOVERY_HANDOFF -> onRecoveryHandoff()
            CarLifeSessionEndDisposition.STOPPED -> {
                if (!shouldPresentStoppedSession()) return
                if (connectionPresenter.state.problem != null) {
                    render()
                } else {
                    showStage(
                        statusPresenter.sessionEnded(),
                        true,
                        connectionPresenter.state.step,
                    )
                }
            }
        }
    }

    override fun onTransportError(error: CarLifeFailure) {
        onFailure(error)
    }

    override fun onHostUiRequested() {
        log("CarLife requested the Android home screen")
        startActivity(
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    override fun onDebugLog(message: String) {
        log(message)
    }

    override fun onStatus(status: CarLifeStatus) {
        if (status is CarLifeStatus.Failed) {
            onFailure(status.error)
            return
        }
        val presentation = statusPresenter.present(status) ?: return
        presentation.wirelessNetworkSummary?.let(
            connectionPresenter::updateWirelessNetworkSummary,
        )
        presentation.videoGeometry?.let(showVideoGeometry)
        presentation.stage?.let { showStage(it, false, carLifeStep(status)) }
    }

    override fun onScreenStreamChanged(active: Boolean) {
        render()
    }

    /**
     * Coarse progress for the shared four-stage display.
     *
     * CarLife's own state machine has more states than the host shows; this is the single place
     * its vocabulary is reduced to the user-visible stages.
     */
    private fun carLifeStep(status: CarLifeStatus): HostConnectionStep? =
        when (status) {
            CarLifeStatus.WaitingForWirelessPhone -> HostConnectionStep.DEVICE
            CarLifeStatus.PreparingWirelessNetwork,
            is CarLifeStatus.WirelessNetworkReady,
            CarLifeStatus.ConnectingWirelessChannels,
            -> HostConnectionStep.NETWORK
            CarLifeStatus.StartingProtocol,
            is CarLifeStatus.Negotiating,
            CarLifeStatus.Authenticating,
            -> HostConnectionStep.AUTHENTICATION
            CarLifeStatus.PreparingDisplay,
            is CarLifeStatus.VideoConfigured,
            CarLifeStatus.Running,
            -> HostConnectionStep.STARTING
            is CarLifeStatus.Failed -> null
        }
}
