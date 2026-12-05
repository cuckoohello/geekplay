package com.geekplay.protocol.carlife

import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.platform.android.network.HeadUnitNetworkFailureReason
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProjectionControllerFailure
import com.geekplay.projection.ProjectionControllerFailurePoint

enum class CarLifeFailureKind(
    val code: String,
    val retryable: Boolean,
) {
    PROTOCOL_INITIALIZATION("CL-001", true),
    USB_PERMISSION_DENIED("CL-101", true),
    AOA_UNSUPPORTED("CL-102", true),
    AOA_SWITCH_TIMEOUT("CL-103", true),
    WIRELESS_NETWORK_UNAVAILABLE("CL-110", true),
    WIRELESS_DEVICE_REQUIRED("CL-111", true),
    WIRELESS_BOOTSTRAP_FAILED("CL-112", true),
    WIRELESS_DISCOVERY_TIMEOUT("CL-113", true),
    WIRELESS_CHANNEL_UNAVAILABLE("CL-114", true),
    NETWORK_RELEASE_FAILED("CL-115", false),
    PROTOCOL_TIMEOUT("CL-201", true),
    VERSION_UNSUPPORTED("CL-202", false),
    AUTHENTICATION_FAILED("CL-203", false),
    PHONE_UNSUPPORTED("CL-204", false),
    CONTENT_ENCRYPTION_FAILED("CL-205", false),
    MICROPHONE_PERMISSION_REQUIRED("CL-209", true),
    DEVICE_DETACHED("CL-301", true),
    HEARTBEAT_TIMEOUT("CL-302", true),
    MEDIA_START_FAILED("CL-401", true),
    INTERNAL("CL-900", true),
}

data class CarLifeFailure(
    val kind: CarLifeFailureKind,
    val detail: String? = null,
    val wirelessBackend: WirelessBluetoothBackendType? = null,
    val networkReason: HeadUnitNetworkFailureReason? = null,
) {
    val code: String
        get() = kind.code

    val retryable: Boolean
        get() = kind.retryable

    fun toProjectionControllerFailure(
        connectionMethod: ConnectionMethodKey,
    ): ProjectionControllerFailure =
        ProjectionControllerFailure(
            connectionMethod = connectionMethod,
            point = when (kind) {
                CarLifeFailureKind.WIRELESS_BOOTSTRAP_FAILED ->
                    ProjectionControllerFailurePoint.TRANSPORT_CONNECT
                else -> ProjectionControllerFailurePoint.OTHER
            },
            runtimeBackendId = wirelessBackend?.runtimeId,
            code = kind.code,
        )
}

class CarLifeConnectionException(
    val failureKind: CarLifeFailureKind,
    message: String,
    cause: Throwable? = null,
    val wirelessBackend: WirelessBluetoothBackendType? = null,
) : Exception(message, cause)
