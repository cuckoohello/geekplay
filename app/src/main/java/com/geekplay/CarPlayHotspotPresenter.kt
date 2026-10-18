package com.geekplay

import android.content.Context
import com.geekplay.orchestration.CarPlayStatus

internal class CarPlayHotspotPresenter(
    private val context: Context,
) {
    private var status = Status(State.OFF)

    fun reset(wirelessEnabled: Boolean) {
        status = Status(if (wirelessEnabled) State.STOPPED else State.OFF)
    }

    fun accept(protocolStatus: CarPlayStatus, wirelessEnabled: Boolean): Boolean {
        if (!wirelessEnabled) return false
        val next = when (protocolStatus) {
            CarPlayStatus.WaitingForWifi -> Status(State.WAITING_WIFI)
            CarPlayStatus.WaitingForBluetooth -> Status(State.WAITING_BLUETOOTH)
            CarPlayStatus.StartingHotspot -> Status(State.STARTING)
            is CarPlayStatus.HotspotReady -> Status(
                state = State.READY,
                ssid = protocolStatus.ssid,
                band = protocolStatus.band,
                channel = protocolStatus.channel,
                backend = protocolStatus.backend,
            )
            CarPlayStatus.WaitingForPairedIphone -> status.copy(state = State.WAITING_IPHONE)
            CarPlayStatus.ConnectingBluetooth -> status.copy(state = State.CONNECTING_BLUETOOTH)
            CarPlayStatus.RunningWireless -> status.copy(state = State.RUNNING)
            CarPlayStatus.WirelessActive -> status.copy(state = State.ACTIVE)
            CarPlayStatus.AttachingNetwork -> status.copy(state = State.STARTING_AIRPLAY)
            is CarPlayStatus.Failed -> status.copy(state = State.ERROR)
            else -> return false
        }
        status = next
        return true
    }

    fun summary(wirelessEnabled: Boolean): String {
        if (!wirelessEnabled) {
            return context.getString(
                R.string.carplay_settings_hotspot_summary,
                stateLabel(State.OFF),
            )
        }
        return buildList {
            add(
                context.getString(
                    R.string.carplay_settings_hotspot_summary,
                    stateLabel(status.state),
                ),
            )
            status.ssid?.let {
                add(context.getString(R.string.carplay_settings_hotspot_ssid_value, it))
            }
            status.backend?.let {
                add(context.getString(R.string.carplay_settings_hotspot_backend_value, it))
            }
            status.band?.let {
                add(context.getString(R.string.carplay_settings_hotspot_band_value, it))
            }
            status.channel?.let {
                add(
                    context.getString(
                        R.string.carplay_settings_hotspot_channel_value,
                        if (it == 0) {
                            context.getString(R.string.carplay_settings_band_auto)
                        } else {
                            it.toString()
                        },
                    ),
                )
            }
        }.joinToString(separator = "\n")
    }

    private fun stateLabel(state: State): String = context.getString(
        when (state) {
            State.OFF -> R.string.carplay_settings_hotspot_state_off
            State.STOPPED -> R.string.carplay_settings_hotspot_state_stopped
            State.WAITING_WIFI -> R.string.carplay_settings_hotspot_state_waiting_wifi
            State.WAITING_BLUETOOTH ->
                R.string.carplay_settings_hotspot_state_waiting_bluetooth
            State.STARTING -> R.string.carplay_settings_hotspot_state_starting
            State.READY -> R.string.carplay_settings_hotspot_state_ready
            State.WAITING_IPHONE ->
                R.string.carplay_settings_hotspot_state_waiting_iphone
            State.CONNECTING_BLUETOOTH ->
                R.string.carplay_settings_hotspot_state_connecting_bluetooth
            State.RUNNING -> R.string.carplay_settings_hotspot_state_running
            State.ACTIVE -> R.string.carplay_settings_hotspot_state_active
            State.STARTING_AIRPLAY ->
                R.string.carplay_settings_hotspot_state_starting_airplay
            State.ERROR -> R.string.carplay_settings_hotspot_state_error
        },
    )

    private enum class State {
        OFF,
        STOPPED,
        WAITING_WIFI,
        WAITING_BLUETOOTH,
        STARTING,
        READY,
        WAITING_IPHONE,
        CONNECTING_BLUETOOTH,
        RUNNING,
        ACTIVE,
        STARTING_AIRPLAY,
        ERROR,
    }

    private data class Status(
        val state: State,
        val ssid: String? = null,
        val band: String? = null,
        val channel: Int? = null,
        val backend: String? = null,
    )
}
