package com.geekplay

import android.content.Context
import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayStatus

/**
 * Translates CarPlay runtime states into localized host-stage copy.
 *
 * Hotspot facts, failure policy and session sequencing remain outside this immutable mapper. It is
 * not shared with CarLife because the two protocols expose different phases and user actions.
 */
internal class CarPlayStatusPresenter(
    private val context: Context,
    private val wireless: () -> Boolean,
) {
    fun present(status: CarPlayStatus): String =
        when (status) {
            CarPlayStatus.DiscoveringMfi ->
                text(R.string.carplay_status_mfi_preparing)
            CarPlayStatus.MfiReady ->
                text(R.string.carplay_status_mfi_ready)
            CarPlayStatus.WaitingForWifi ->
                text(R.string.carplay_status_waiting_wifi)
            CarPlayStatus.WaitingForSystemLocation ->
                text(R.string.carplay_status_waiting_system_location)
            CarPlayStatus.WaitingForManualHotspot ->
                text(R.string.carplay_status_waiting_manual_hotspot)
            CarPlayStatus.WaitingForBluetooth ->
                text(R.string.carplay_status_waiting_bluetooth)
            CarPlayStatus.StartingHotspot ->
                text(R.string.carplay_status_starting_hotspot)
            is CarPlayStatus.HotspotReady ->
                context.getString(
                    R.string.carplay_status_hotspot_ready,
                    status.backend,
                    status.ssid,
                    status.band,
                    if (status.channel == 0) {
                        text(R.string.carplay_status_channel_auto)
                    } else {
                        status.channel.toString()
                    },
                )
            CarPlayStatus.WaitingForPairedIphone ->
                text(R.string.carplay_status_waiting_paired_iphone)
            CarPlayStatus.ConnectingBluetooth ->
                text(R.string.carplay_status_connecting_bluetooth)
            CarPlayStatus.RunningWireless ->
                text(R.string.carplay_status_running_wireless)
            CarPlayStatus.WirelessActive ->
                text(R.string.carplay_status_wireless_active)
            CarPlayStatus.DiscoveringIphone ->
                text(R.string.carplay_status_discovering_iphone)
            CarPlayStatus.WaitingForIphone ->
                text(R.string.carplay_status_waiting_usb_iphone)
            CarPlayStatus.RequestingIphonePermission ->
                text(R.string.carplay_status_requesting_usb_permission)
            CarPlayStatus.WaitingForReenumeration ->
                text(R.string.carplay_status_waiting_reenumeration)
            CarPlayStatus.SelectingConfiguration ->
                text(R.string.carplay_status_selecting_configuration)
            CarPlayStatus.OpeningDataPaths ->
                text(R.string.carplay_status_opening_usb_paths)
            CarPlayStatus.Pairing ->
                text(R.string.carplay_status_pairing)
            CarPlayStatus.ConnectingControl ->
                text(R.string.carplay_status_connecting_control)
            CarPlayStatus.AttachingNetwork ->
                text(
                    if (wireless()) {
                        R.string.carplay_status_starting_airplay
                    } else {
                        R.string.carplay_status_attaching_network
                    },
                )
            CarPlayStatus.RunningControl ->
                text(R.string.carplay_status_running_control)
            CarPlayStatus.WiredDeviceDetached -> text(R.string.projection_status_disconnected)
            CarPlayStatus.ControlEnded ->
                text(R.string.carplay_status_control_ended)
            is CarPlayStatus.Failed ->
                present(status.failure)
        }

    fun present(failure: CarPlayFailure): String =
        text(carPlayFailureMessageResource(failure))

    private fun text(resource: Int): String = context.getString(resource)
}
