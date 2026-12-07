package com.geekplay

import android.content.Context
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.orchestration.CarPlayStatus

internal class CarPlayHotspotPresenter(
    private val context: Context,
) {
    private var status = Status(State.NOT_IN_USE)

    fun reset() {
        status = Status(State.NOT_IN_USE)
    }

    fun accept(protocolStatus: CarPlayStatus, wirelessEnabled: Boolean): Boolean {
        if (!wirelessEnabled) return false
        val next = when (protocolStatus) {
            CarPlayStatus.WaitingForWifi -> Status(State.WAITING_WIFI)
            CarPlayStatus.WaitingForSystemLocation -> Status(State.WAITING_SYSTEM_LOCATION)
            CarPlayStatus.WaitingForManualHotspot -> Status(State.WAITING_MANUAL_HOTSPOT)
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

    fun summary(wirelessEnabled: Boolean, hotspotMode: WirelessHotspotMode): String {
        if (!wirelessEnabled) {
            return context.getString(R.string.carplay_settings_network_wired)
        }
        val modeLabel = context.getString(when (hotspotMode) {
            WirelessHotspotMode.WIFI_P2P -> R.string.carplay_settings_network_wifi_direct
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT -> com.geekplay.ui.host.R.string.host_settings_system_hotspot
            WirelessHotspotMode.LOCAL_ONLY_HOTSPOT -> com.geekplay.ui.host.R.string.host_settings_local_only_hotspot
        })
        return buildList {
            add(
                context.getString(
                    R.string.carplay_settings_hotspot_summary,
                    modeLabel,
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
            State.NOT_IN_USE -> R.string.carplay_settings_hotspot_state_not_in_use
            State.WAITING_WIFI -> R.string.carplay_settings_hotspot_state_waiting_wifi
            State.WAITING_SYSTEM_LOCATION -> R.string.carplay_status_waiting_system_location
            State.WAITING_MANUAL_HOTSPOT -> R.string.carplay_status_waiting_manual_hotspot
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
        NOT_IN_USE,
        WAITING_WIFI,
        WAITING_SYSTEM_LOCATION,
        WAITING_MANUAL_HOTSPOT,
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
