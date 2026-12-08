package com.geekplay

import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.platform.android.network.HeadUnitNetworkFailureReason
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.protocol.carplay.CarPlayStartupVideo
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.vehicle.DisplaySize

internal fun HostSettingsController.saveVerifiedCarPlayCodec(video: CarPlayStartupVideo?): Boolean {
    if (video != CarPlayStartupVideo.VERIFIED_H264 || !currentProtocol.require(CarPlaySettings.KEY).hevcEnabled) return false
    persistAppliedProtocolSetting { settings ->
        settings.with(CarPlaySettings.KEY, settings.require(CarPlaySettings.KEY).copy(hevcEnabled = false))
    }
    return true
}

internal fun carPlayFailureMessageResource(failure: CarPlayFailure): Int =
    when {
        failure.kind == CarPlayFailureKind.VIDEO_DECODER_FAILED -> R.string.carplay_failure_video_decoder
        failure.kind == CarPlayFailureKind.VIDEO_FRAME_TIMEOUT -> R.string.carplay_failure_video_first_frame
        failure.kind == CarPlayFailureKind.NETWORK_RELEASE ->
            R.string.projection_failure_network_release
        failure.kind == CarPlayFailureKind.AIRPLAY_START_TIMEOUT ->
            R.string.carplay_failure_airplay_timeout
        failure.kind == CarPlayFailureKind.AIRPLAY_IPV4_FAILED ->
            R.string.carplay_failure_airplay_ipv4
        failure.kind == CarPlayFailureKind.NETWORK_SETUP && failure.networkReason == HeadUnitNetworkFailureReason.TIMED_OUT ->
            R.string.carplay_failure_wireless_network_timeout
        failure.kind == CarPlayFailureKind.NETWORK_SETUP ->
            R.string.carplay_failure_wireless_network
        failure.kind == CarPlayFailureKind.BACKEND_UNAVAILABLE ->
            R.string.carplay_failure_bluetooth_unavailable
        failure.kind == CarPlayFailureKind.DEVICE_DISCOVERY ->
            R.string.carplay_failure_no_paired_iphone
        failure.kind == CarPlayFailureKind.PERMISSION_DENIED ||
            failure.kind == CarPlayFailureKind.PERMISSION_TIMEOUT ->
            R.string.carplay_failure_permission
        failure.kind == CarPlayFailureKind.IAP2_READY ->
            R.string.carplay_failure_bluetooth_no_answer
        failure.stage == CarPlayFailureStage.MFI_AUTHENTICATION ->
            R.string.carplay_failure_authentication
        failure.stage == CarPlayFailureStage.WIRELESS_BLUETOOTH_TRANSPORT ||
            failure.stage == CarPlayFailureStage.WIRELESS_IAP2_READY ||
            failure.stage == CarPlayFailureStage.WIRELESS_CONTROL ||
            failure.stage == CarPlayFailureStage.WIRELESS_TUNNEL ->
            R.string.carplay_failure_wireless_phone_link
        failure.stage == CarPlayFailureStage.WIRED_USB_PERMISSION ||
            failure.stage == CarPlayFailureStage.WIRED_USB_TRANSPORT ->
            R.string.carplay_failure_wired_usb
        else -> R.string.carplay_status_failed
    }

internal fun shouldReconcileDisplayChange(
    settingsOpen: Boolean,
    retryAvailable: Boolean,
): Boolean = !settingsOpen && !retryAvailable

internal fun selectProjectionDisplaySize(
    current: DisplaySize?,
    measured: DisplaySize,
    settingsOpen: Boolean,
): DisplaySize? = if (settingsOpen) current else measured
