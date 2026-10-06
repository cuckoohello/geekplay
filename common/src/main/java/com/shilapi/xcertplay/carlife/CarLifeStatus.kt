package com.shilapi.xcertplay.carlife

sealed interface CarLifeStatus {
    data object IdentifyingDevice : CarLifeStatus
    data object PreparingHotspot : CarLifeStatus
    data object LoadingSdk : CarLifeStatus
    data object WaitingForWirelessPhone : CarLifeStatus
    data object RequestingUsbPermission : CarLifeStatus
    data object SwitchingUsbMode : CarLifeStatus
    data class NegotiatingProtocol(val progressPercent: Int) : CarLifeStatus
    data object Authenticating : CarLifeStatus
    data object PreparingDisplay : CarLifeStatus
    data object Running : CarLifeStatus
    data class Failed(val error: CarLifeFailure) : CarLifeStatus
}

enum class CarLifeFailureKind(
    val code: String,
    val retryable: Boolean,
) {
    SDK_MISSING("CL-001", false),
    SDK_INTEGRITY("CL-002", false),
    SDK_LOAD("CL-003", false),
    USB_PERMISSION_DENIED("CL-101", true),
    AOA_UNSUPPORTED("CL-102", true),
    AOA_SWITCH_TIMEOUT("CL-103", true),
    HOTSPOT_UNAVAILABLE("CL-104", true),
    PROTOCOL_TIMEOUT("CL-201", true),
    VERSION_UNSUPPORTED("CL-202", false),
    AUTHENTICATION_FAILED("CL-203", false),
    PHONE_UNSUPPORTED("CL-204", false),
    SCREEN_PERMISSION_REQUIRED("CL-205", true),
    WIRELESS_DISCOVERY_TIMEOUT("CL-206", true),
    DEVICE_DETACHED("CL-301", true),
    HEARTBEAT_TIMEOUT("CL-302", true),
    NETWORK_DISCONNECTED("CL-303", true),
    MEDIA_START_FAILED("CL-401", true),
    INTERNAL("CL-900", true),
}

data class CarLifeFailure(
    val kind: CarLifeFailureKind,
    val detail: String? = null,
) {
    val code: String
        get() = kind.code
    val retryable: Boolean
        get() = kind.retryable
}
