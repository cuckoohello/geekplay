package com.geekplay.orchestration

import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.platform.android.network.HeadUnitNetworkFailureReason
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProjectionControllerFailure
import com.geekplay.projection.ProjectionControllerFailurePoint
import java.io.IOException

enum class CarPlayFailureStage {
    MFI_AUTHENTICATION,
    WIRELESS_BLUETOOTH_DISCOVERY,
    WIRELESS_BLUETOOTH_TRANSPORT,
    WIRELESS_IAP2_READY,
    WIRELESS_NETWORK,
    WIRELESS_CONTROL,
    WIRELESS_TUNNEL,
    WIRED_USB_PERMISSION,
    WIRED_USB_TRANSPORT,
    WIRED_CONTROL,
    AIRPLAY_TRANSPORT,
    VIDEO_STARTUP,
    RUNTIME_RECOVERY,
}

enum class CarPlayFailureKind {
    ASSET_LOAD,
    BACKEND_UNAVAILABLE,
    DEVICE_DISCOVERY,
    PERMISSION_DENIED,
    PERMISSION_TIMEOUT,
    TRANSPORT_CONNECT,
    IAP2_READY,
    NETWORK_SETUP,
    NETWORK_RELEASE,
    AIRPLAY_START_TIMEOUT,
    AIRPLAY_IPV4_FAILED,
    VIDEO_DECODER_FAILED,
    VIDEO_FRAME_TIMEOUT,
    CHANNEL_CLOSED,
    SERVICE_DISCONNECTED,
    PROTOCOL,
    IO,
    RUNTIME_STOP,
    RUNTIME_CREATE,
    RUNTIME_START,
    UNKNOWN,
}

data class CarPlayFailure(
    val stage: CarPlayFailureStage,
    val kind: CarPlayFailureKind,
    val detail: String,
    val wirelessBackend: WirelessBluetoothBackendType? = null,
    val causeType: String? = null,
    val networkReason: HeadUnitNetworkFailureReason? = null,
) {
    init {
        require(detail.isNotBlank()) { "CarPlay failure detail must not be blank" }
    }

    val requiresUserAction: Boolean
        get() = when {
            stage == CarPlayFailureStage.WIRELESS_NETWORK &&
                kind == CarPlayFailureKind.NETWORK_SETUP -> true
            kind == CarPlayFailureKind.NETWORK_RELEASE -> true
            kind == CarPlayFailureKind.AIRPLAY_START_TIMEOUT ||
                kind == CarPlayFailureKind.AIRPLAY_IPV4_FAILED -> true
            stage == CarPlayFailureStage.VIDEO_STARTUP -> true
            kind == CarPlayFailureKind.ASSET_LOAD -> true
            kind == CarPlayFailureKind.BACKEND_UNAVAILABLE -> true
            kind == CarPlayFailureKind.DEVICE_DISCOVERY -> true
            kind == CarPlayFailureKind.PERMISSION_DENIED -> true
            kind == CarPlayFailureKind.PERMISSION_TIMEOUT -> true
            // The phone accepted the Bluetooth channel but never started iAP2. That is actionable
            // on every head unit: retry, or repair the controller when one is registered.
            kind == CarPlayFailureKind.IAP2_READY -> true
            else -> false
        }

    fun toProjectionControllerFailure(
        connectionMethod: ConnectionMethodKey,
    ): ProjectionControllerFailure =
        ProjectionControllerFailure(
            connectionMethod = connectionMethod,
            point = when {
                stage == CarPlayFailureStage.WIRELESS_BLUETOOTH_TRANSPORT &&
                    kind == CarPlayFailureKind.TRANSPORT_CONNECT ->
                    ProjectionControllerFailurePoint.TRANSPORT_CONNECT
                stage == CarPlayFailureStage.WIRELESS_IAP2_READY &&
                    kind == CarPlayFailureKind.IAP2_READY ->
                    ProjectionControllerFailurePoint.PROTOCOL_READY
                else -> ProjectionControllerFailurePoint.OTHER
            },
            runtimeBackendId = wirelessBackend?.runtimeId,
            code = kind.name,
        )
}

internal class CarPlayFailureException(
    val failure: CarPlayFailure,
    cause: Throwable? = null,
) : IOException(failure.detail, cause)
