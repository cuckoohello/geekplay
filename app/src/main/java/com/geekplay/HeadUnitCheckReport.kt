package com.geekplay

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.media.ProjectionMediaEvidence
import com.geekplay.platform.android.network.ProjectionNetworkEvidence
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.RequiredUserAction
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionStep
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostDiagnosticRow
import com.geekplay.ui.host.HostHeadUnitCheckPanel
import com.geekplay.ui.host.HostHeadUnitCheckUiState
import com.geekplay.ui.host.R as HostR
import com.geekplay.vehicle.HeadUnitProfiles
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import java.net.Inet4Address

internal enum class HeadUnitUsbAccessoryFailure { SWITCH_TIMEOUT, UNAVAILABLE }

internal data class HeadUnitCheckReport(
    val screen: HostHeadUnitCheckUiState,
    val downloadAddress: Inet4Address? = null,
)

internal fun headUnitCheckReport(
    activity: Activity,
    version: String,
    device: HeadUnitInformation?,
    selectedMethod: ConnectionMethodKey?,
    connection: HostConnectionUiState,
    network: ProjectionNetworkEvidence?,
    downloadAddress: Inet4Address? = null,
    networkMode: WirelessHotspotMode? = null,
    accessoryFailure: HeadUnitUsbAccessoryFailure? = null,
    media: ProjectionMediaEvidence?,
    wirelessPermissionsGranted: Boolean?,
    mixingSupported: Boolean,
    mixing: NavigationAudioPolicy?,
    canOptimizeSmoothness: Boolean = false,
): HeadUnitCheckReport {
    fun text(id: Int, vararg args: Any) = activity.getString(id, *args)
    fun row(id: Int, value: String) = HostDiagnosticRow(text(id), value)
    val unknown = text(HostR.string.host_check_unknown)
    val notSampled = text(HostR.string.host_check_not_sampled)
    fun observed(value: Boolean) = if (value) text(HostR.string.host_check_observed) else unknown
    fun switch(value: Boolean?) = when (value) {
        true -> text(HostR.string.host_check_enabled)
        false -> text(HostR.string.host_check_disabled)
        null -> unknown
    }
    fun granted(value: Boolean) = text(if (value) HostR.string.host_check_granted else HostR.string.host_check_not_granted)
    fun supported(value: Boolean) = text(if (value) HostR.string.host_check_supported else HostR.string.host_check_not_reported)
    val manager = activity.packageManager
    val wifiDirect = manager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)
    val usbHost = manager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)
    val microphone = ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val bluetooth = runCatching {
        (activity.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.isEnabled
    }.getOrNull()
    val wifi = runCatching {
        (activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.isWifiEnabled
    }.getOrNull()
    val method = connection.activeMethod ?: connection.failedMethod ?: selectedMethod
    val capability = method?.let(connection::capability)
    val networkName = networkMode?.let { text(when (it) {
        WirelessHotspotMode.WIFI_P2P -> HostR.string.host_settings_wifi_p2p
        WirelessHotspotMode.LOCAL_ONLY_HOTSPOT -> HostR.string.host_settings_local_only_hotspot
        WirelessHotspotMode.HEAD_UNIT_HOTSPOT -> HostR.string.host_settings_system_hotspot
    }) }
    val identity = listOfNotNull(capability?.connectionDisplayName ?: method?.protocol?.value, networkName)
        .joinToString(" · ").ifBlank { unknown }
    val phase = connection.phase
    val width = device?.windowWidth?.takeIf { it > 0 }
    val height = device?.windowHeight?.takeIf { it > 0 }
    val androidRelease = Build.VERSION.RELEASE
    val apiLevel = device?.build?.apiLevel ?: Build.VERSION.SDK_INT
    val android = "Android $androidRelease · API $apiLevel"
    val profile = device?.profile?.id
    val vehicleIdentity = device?.profile?.takeUnless { it.id == HeadUnitProfiles.STANDARD_ANDROID.id }?.identity
    val vehicle = vehicleIdentity?.let {
        "${it.manufacturer.value} ${it.model.value.uppercase(java.util.Locale.ROOT)} · ${it.platformArchitecture.value.uppercase(java.util.Locale.ROOT)}"
    } ?: text(HostR.string.host_device_generic)
    val window = if (width != null && height != null) "$width × $height" else unknown
    val buildFacts = device?.build?.let { build ->
        // Keep firmware identifiers useful for profile matching, without the full fingerprint or build display string.
        listOf(
            HostR.string.host_check_build_manufacturer to build.manufacturer,
            HostR.string.host_check_build_brand to build.brand,
            HostR.string.host_check_build_model to build.model,
            HostR.string.host_check_build_product to build.product,
            HostR.string.host_check_build_device to build.device,
            HostR.string.host_check_build_namespace to build.fingerprintNamespace.takeIf { '/' in build.fingerprint }.orEmpty(),
        ).filter { (_, value) -> value.isNotBlank() }
    }.orEmpty()
    val displaySize = device?.takeIf { it.screenWidth > 0 && it.screenHeight > 0 }
    val densityDpi = device?.densityDpi?.takeIf { it > 0 }
    val frequency = network?.frequencyMHz
    val channel = network?.channel
    val band = when {
        frequency == null -> text(HostR.string.host_check_unknown_frequency)
        channel != null -> text(HostR.string.host_check_frequency_value, frequency, channel)
        else -> "$frequency MHz"
    }
    val addressFamily = listOfNotNull(
        "IPv4".takeIf { network?.ipv4 != null },
        "IPv6".takeIf { network?.hasIpv6 == true },
    ).joinToString(" / ").ifBlank { unknown }
    val step = connection.step?.let {
        text(when (it) {
            HostConnectionStep.DEVICE -> HostR.string.host_ui_step_device
            HostConnectionStep.NETWORK -> HostR.string.host_ui_step_network
            HostConnectionStep.AUTHENTICATION -> HostR.string.host_ui_step_authentication
            HostConnectionStep.STARTING -> HostR.string.host_ui_step_starting
        })
    }
    val wireless = capability?.kind == ConnectionMethodKind.WIRELESS
    val problemCode = connection.problem?.diagnosticCode
    val usbAuthorizationFailed = capability?.kind == ConnectionMethodKind.USB &&
        problemCode in setOf("usb.permission-denied", "permission.permission-denied", "permission.permission-timeout")
    val accessorySwitchTimedOut = accessoryFailure == HeadUnitUsbAccessoryFailure.SWITCH_TIMEOUT
    val accessoryUnavailable = accessoryFailure == HeadUnitUsbAccessoryFailure.UNAVAILABLE
    val networkFailed = wireless && connection.problem?.category == ProjectionProblemCategory.NETWORK &&
        problemCode != "network.release-failed"
    val directPreparationFailed = wireless && networkMode == WirelessHotspotMode.WIFI_P2P &&
        problemCode in setOf("network.prepare", "network.prepare-timeout")
    val hotspotPreparationFailed = wireless && networkMode == WirelessHotspotMode.HEAD_UNIT_HOTSPOT &&
        problemCode in setOf("network.prepare", "network.prepare-timeout")
    val failedStep = when {
        usbAuthorizationFailed -> text(HostR.string.host_check_usb_auth)
        accessorySwitchTimedOut || accessoryUnavailable -> text(HostR.string.host_check_accessory)
        networkFailed -> text(HostR.string.host_check_network_preparation)
        else -> step
    }
    val reason = when {
        usbAuthorizationFailed -> text(HostR.string.host_check_usb_denied)
        accessorySwitchTimedOut -> text(HostR.string.host_check_accessory_timeout)
        accessoryUnavailable -> text(HostR.string.host_check_accessory_unavailable)
        else -> connection.status.ifBlank { unknown }
    }

    val screen = when (phase) {
        HostConnectionPhase.FAILED -> HostHeadUnitCheckUiState(
            subtitle = text(HostR.string.host_check_last_attempt, identity),
            primary = HostHeadUnitCheckPanel(
                title = when {
                    directPreparationFailed -> text(HostR.string.host_check_direct_prepare_failed)
                    hotspotPreparationFailed -> text(HostR.string.host_check_hotspot_prepare_failed)
                    else -> failedStep?.let { text(HostR.string.host_check_stopped_at, it) } ?: text(HostR.string.host_check_attempt)
                },
                note = when {
                    directPreparationFailed -> text(HostR.string.host_check_direct_prepare_note)
                    accessorySwitchTimedOut -> reason
                    else -> text(HostR.string.host_check_attempt_note)
                },
                rows = buildList {
                    if (directPreparationFailed) {
                        add(row(HostR.string.host_settings_wifi_p2p, supported(wifiDirect)))
                        add(row(HostR.string.host_check_direct_group, text(if (problemCode == "network.prepare-timeout")
                            HostR.string.host_check_direct_timeout else HostR.string.host_check_direct_not_ready)))
                        add(row(HostR.string.host_check_phone_join, text(HostR.string.host_check_not_started)))
                    } else if (accessorySwitchTimedOut) add(row(HostR.string.host_ui_step_device, text(HostR.string.host_check_phone_detected)))
                    else add(row(HostR.string.host_check_reason, reason))
                    if (usbAuthorizationFailed || accessorySwitchTimedOut) {
                        add(row(HostR.string.host_check_usb_auth, granted(accessorySwitchTimedOut)))
                    }
                    if (accessoryFailure != null) {
                        add(row(HostR.string.host_check_accessory, text(HostR.string.host_check_accessory_not_ready)))
                        capability?.let {
                            add(HostDiagnosticRow(text(HostR.string.host_check_handshake, it.protocolDisplayName),
                                if (accessorySwitchTimedOut) text(HostR.string.host_check_not_started) else unknown))
                        }
                    }
                    if (wireless && !directPreparationFailed) {
                        add(row(HostR.string.host_check_network_mode, networkName ?: unknown))
                        add(row(HostR.string.host_check_frequency, band))
                    }
                },
                warningLabel = text(when {
                    directPreparationFailed -> HostR.string.host_check_direct_group
                    accessorySwitchTimedOut -> HostR.string.host_check_accessory
                    else -> HostR.string.host_check_reason
                }),
            ),
            secondary = HostHeadUnitCheckPanel(text(HostR.string.host_check_next), listOf(
                when {
                    accessoryFailure != null -> text(R.string.head_unit_check_carlife_usb_advice)
                    hotspotPreparationFailed -> text(HostR.string.host_check_hotspot_prepare_advice)
                    else -> nextCheckAction(activity, connection.problem?.requiredAction)
                },
                if (networkFailed) text(HostR.string.host_check_network_advice) else text(HostR.string.host_check_attempt_footer),
            ).joinToString("\n\n")),
            details = buildList {
                failedStep?.let { add(row(HostR.string.host_check_stage, it)) }
                problemCode?.let { add(row(HostR.string.host_check_failure_code, it)) }
                if (wireless) add(row(HostR.string.host_check_frequency, band))
                add(row(HostR.string.host_check_address_family, addressFamily))
            },
            showConnectionSettings = networkFailed,
        )
        HostConnectionPhase.CONNECTED -> HostHeadUnitCheckUiState(
            subtitle = text(HostR.string.host_check_session, identity),
            primary = HostHeadUnitCheckPanel(text(HostR.string.host_check_video_audio), text(HostR.string.host_check_session_observations), rows = listOf(
                row(HostR.string.host_check_first_frame, media?.firstFrameMillis?.let { text(HostR.string.host_check_seconds, it / 1000.0) } ?: notSampled),
                row(HostR.string.host_check_decoder_fps,
                    "${media?.videoCodec?.name ?: notSampled} / ${media?.recentFrames?.let { "$it fps" } ?: notSampled}"),
                row(HostR.string.host_check_audio_streams,
                    "${observed(media?.mediaObserved == true)} / ${observed(media?.navigationObserved == true)}"),
                row(HostR.string.host_check_mic_uplink, observed(media?.microphoneStarted == true)),
            )),
            secondary = HostHeadUnitCheckPanel(text(HostR.string.host_check_output), text(HostR.string.host_check_output_note), buildList {
                add(row(HostR.string.host_check_audio_channels, "${media?.mediaChannel ?: unknown} / ${media?.navigationChannel ?: unknown}"))
                add(row(HostR.string.host_check_navigation_focus, media?.navigationFocusHeld?.let {
                    text(if (it) HostR.string.host_check_focus_held else HostR.string.host_check_focus_not_held)
                } ?: unknown))
                if (mixingSupported) add(row(HostR.string.host_check_hardware_mixing, when (mixing) {
                    NavigationAudioPolicy.HARDWARE -> text(HostR.string.host_check_hardware_ducking)
                    NavigationAudioPolicy.MIX -> text(HostR.string.host_check_hardware_mix)
                    else -> unknown
                }))
                add(row(HostR.string.host_check_media_underruns, media?.mediaUnderruns?.let { text(HostR.string.host_check_underrun_value, it) } ?: notSampled))
            }),
            footer = text(HostR.string.host_check_session_footer),
            details = buildList {
                add(row(HostR.string.host_check_decoder, media?.decoderName ?: notSampled))
                add(row(HostR.string.host_check_fps, media?.recentFrames?.toString() ?: notSampled))
                add(row(HostR.string.host_check_media_stream, observed(media?.mediaObserved == true)))
                add(row(HostR.string.host_check_navigation_stream, observed(media?.navigationObserved == true)))
                if (wireless) add(row(HostR.string.host_check_frequency, band))
                add(row(HostR.string.host_check_address_family, addressFamily))
            },
            connected = true,
            showSmoothnessOptimization = canOptimizeSmoothness,
        )
        else -> HostHeadUnitCheckUiState(
            subtitle = text(HostR.string.host_check_local),
            primary = HostHeadUnitCheckPanel(text(HostR.string.host_check_basic), text(HostR.string.host_check_basic_note), rows = listOf(
                row(HostR.string.host_check_app, version.ifBlank { unknown }),
                row(HostR.string.host_check_vehicle, vehicle),
                row(HostR.string.host_check_android, android),
                row(HostR.string.host_check_window, window),
            )),
            secondary = HostHeadUnitCheckPanel(text(HostR.string.host_check_requirements), text(HostR.string.host_check_static_note), buildList {
                add(row(HostR.string.host_check_radios, if (bluetooth == true && wifi == true) text(HostR.string.host_check_radios_on)
                    else "${switch(bluetooth)} / ${switch(wifi)}"))
                add(row(HostR.string.host_settings_wifi_p2p, supported(wifiDirect)))
                add(row(HostR.string.host_check_usb_host, supported(usbHost)))
                add(row(HostR.string.host_check_record_permission, granted(microphone)))
                wirelessPermissionsGranted?.let { add(row(HostR.string.host_check_wireless_permissions, granted(it))) }
                add(row(HostR.string.host_check_usb_auth, text(HostR.string.host_check_connect_phone)))
            }),
            footer = text(HostR.string.host_check_local_footer),
            local = true,
        )
    }
    val deviceDetails = buildList {
        if (!screen.local) {
            add(row(HostR.string.host_check_vehicle, vehicle))
            add(row(HostR.string.host_check_android, android))
            add(row(HostR.string.host_check_window, window))
        }
        profile?.let { add(row(HostR.string.host_check_profile, it.value)) }
        vehicleIdentity?.let {
            add(row(HostR.string.host_device_platform, "${it.platformArchitecture.value} / ${it.systemFamily.value}"))
        }
        displaySize?.let {
            val size = "${it.screenWidth} × ${it.screenHeight}"
            add(row(HostR.string.host_device_screen, densityDpi?.let { dpi -> "$size / $dpi dpi" } ?: size))
        }
        buildFacts.forEach { (label, value) -> add(row(label, value)) }
    }
    return HeadUnitCheckReport(
        screen = screen.copy(details = screen.details + deviceDetails),
        downloadAddress = downloadAddress,
    )
}

private fun nextCheckAction(context: Context, action: RequiredUserAction?): String = context.getString(when (action) {
    RequiredUserAction.UNLOCK_PHONE -> HostR.string.host_ui_action_unlock_phone
    RequiredUserAction.ENABLE_BLUETOOTH -> HostR.string.host_ui_action_enable_bluetooth
    RequiredUserAction.ENABLE_WIFI -> HostR.string.host_ui_action_enable_wifi
    RequiredUserAction.GRANT_PERMISSION -> HostR.string.host_ui_action_grant_permission
    RequiredUserAction.CONNECT_CABLE -> HostR.string.host_ui_action_connect_cable
    RequiredUserAction.OPEN_PHONE_APP -> HostR.string.host_ui_action_open_phone_app
    RequiredUserAction.ACCEPT_ON_PHONE -> HostR.string.host_ui_action_accept_on_phone
    RequiredUserAction.RESTART_APP -> HostR.string.host_ui_action_restart_app
    RequiredUserAction.REPAIR_PROJECTION_CONTROLLER -> HostR.string.host_ui_action_repair_controller
    else -> HostR.string.host_ui_manual_retry_help
})
