package com.geekplay

import android.content.Context
import com.geekplay.protocol.carlife.CarLifeStatus
import com.geekplay.ui.host.HostVideoGeometry
import com.geekplay.ui.host.HostVideoScaleMode

internal data class CarLifeStatusPresentation(
    val stage: String? = null,
    val wirelessNetworkSummary: String? = null,
    val videoGeometry: HostVideoGeometry? = null,
)

/**
 * Translates CarLife runtime status into product presentation facts.
 *
 * Session ownership and status sequencing stay in the CarLife coordinator/session; this presenter
 * has no mutable protocol state and is deliberately not shared with CarPlay.
 */
internal class CarLifeStatusPresenter(
    private val context: Context,
) {
    fun sessionEnded(): String =
        context.getString(R.string.carlife_status_session_ended)

    fun present(status: CarLifeStatus): CarLifeStatusPresentation? =
        when (status) {
            CarLifeStatus.PreparingWirelessNetwork ->
                stage(R.string.carlife_status_preparing_wireless_network)
            is CarLifeStatus.WirelessNetworkReady ->
                CarLifeStatusPresentation(
                    stage = context.getString(R.string.carlife_status_wireless_network_ready),
                    wirelessNetworkSummary = context.getString(
                        R.string.carlife_wireless_network_summary,
                        status.ssid,
                        status.passphrase.ifBlank { "-" },
                        status.band,
                        status.channel,
                    ),
                )
            CarLifeStatus.WaitingForWirelessPhone ->
                stage(R.string.carlife_status_waiting_wireless_phone)
            CarLifeStatus.ConnectingWirelessChannels ->
                stage(R.string.carlife_status_connecting_wireless_channels)
            CarLifeStatus.StartingProtocol ->
                stage(R.string.carlife_status_starting)
            is CarLifeStatus.Negotiating ->
                CarLifeStatusPresentation(
                    stage = context.getString(
                        R.string.carlife_status_negotiating,
                        status.progressPercent,
                    ),
                )
            CarLifeStatus.Authenticating ->
                stage(R.string.carlife_status_authenticating)
            CarLifeStatus.PreparingDisplay ->
                stage(R.string.carlife_status_preparing_display)
            is CarLifeStatus.VideoConfigured ->
                CarLifeStatusPresentation(
                    stage = context.getString(R.string.carlife_status_preparing_display),
                    videoGeometry = HostVideoGeometry(
                        canvasWidth = status.width,
                        canvasHeight = status.height,
                        areaLeft = 0,
                        areaTop = 0,
                        areaWidth = status.width,
                        areaHeight = status.height,
                        scaleMode = HostVideoScaleMode.FIT,
                    ),
                )
            CarLifeStatus.Running ->
                stage(R.string.carlife_status_running)
            is CarLifeStatus.Failed -> null
        }

    private fun stage(resource: Int): CarLifeStatusPresentation =
        CarLifeStatusPresentation(stage = context.getString(resource))
}
