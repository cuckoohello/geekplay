package com.shilapi.xcertplay.androidlink

sealed class AndroidLinkStatus {
    data object IdentifyingDevice : AndroidLinkStatus()
    data object RequestingUsbPermission : AndroidLinkStatus()
    data object SwitchingUsbMode : AndroidLinkStatus()
    data object WaitingForAccessory : AndroidLinkStatus()
    data object WaitingForPhoneConfirmation : AndroidLinkStatus()
    data object Authenticating : AndroidLinkStatus()
    data object SendingCertificate : AndroidLinkStatus()
    data object PreparingDisplay : AndroidLinkStatus()
    data object Running : AndroidLinkStatus()
    data class Failed(val error: AndroidLinkFailure) : AndroidLinkStatus()
}

data class AndroidLinkFailure(
    val kind: AndroidLinkFailureKind,
    val code: AndroidLinkFailureCode = kind.defaultFailureCode(),
    val detail: String? = null,
    val retryable: Boolean = true,
)

enum class AndroidLinkFailureCode(val value: String) {
    USB_DEVICE_NOT_FOUND("ICCOA-USB-001"),
    USB_PERMISSION_TIMEOUT("ICCOA-USB-002"),
    USB_PERMISSION_DENIED("ICCOA-USB-003"),
    USB_OPEN_FAILED("ICCOA-USB-004"),
    USB_ENDPOINTS_MISSING("ICCOA-USB-005"),
    USB_INTERFACE_CLAIM_FAILED("ICCOA-USB-006"),
    USB_IO_FAILED("ICCOA-USB-007"),
    USB_DEVICE_DETACHED("ICCOA-USB-008"),
    AOA_PROTOCOL_QUERY_FAILED("ICCOA-AOA-001"),
    AOA_PROTOCOL_UNSUPPORTED("ICCOA-AOA-002"),
    AOA_IDENTITY_FAILED("ICCOA-AOA-003"),
    AOA_START_FAILED("ICCOA-AOA-004"),
    AOA_REENUMERATION_TIMEOUT("ICCOA-AOA-005"),
    AOA_BOOTSTRAP_TIMEOUT("ICCOA-AOA-006"),
    AOA_MUX_FAILED("ICCOA-AOA-007"),
    AUTH_TIMEOUT("ICCOA-AUTH-001"),
    AUTH_PROTOCOL_FAILED("ICCOA-AUTH-002"),
    AUTH_CONFIRMATION_TIMEOUT("ICCOA-AUTH-003"),
    CERTIFICATE_LOAD_FAILED("ICCOA-CERT-001"),
    CERTIFICATE_CHANNEL_FAILED("ICCOA-CERT-002"),
    CONTROL_CHANNEL_FAILED("ICCOA-CTRL-001"),
    RTSP_START_FAILED("ICCOA-RTSP-001"),
    RTSP_CONNECT_FAILED("ICCOA-RTSP-002"),
    RTSP_NEGOTIATION_FAILED("ICCOA-RTSP-003"),
    RTSP_SETUP_FAILED("ICCOA-RTSP-004"),
    RTSP_PLAY_FAILED("ICCOA-RTSP-005"),
    RTP_LISTEN_FAILED("ICCOA-RTP-001"),
    RTP_STREAM_FAILED("ICCOA-RTP-002"),
    MEDIA_FIRST_FRAME_TIMEOUT("ICCOA-MEDIA-001"),
    MEDIA_DECODER_FAILED("ICCOA-MEDIA-002"),
    INTERNAL("ICCOA-INTERNAL-001"),
}

enum class AndroidLinkFailureKind {
    USB_PERMISSION_DENIED,
    AOA_UNSUPPORTED,
    AOA_SWITCH_FAILED,
    PHONE_CONFIRMATION_TIMEOUT,
    AUTHENTICATION_FAILED,
    CERTIFICATE_MISSING,
    CERTIFICATE_REJECTED,
    RTSP_TIMEOUT,
    DEVICE_DETACHED,
    USB_IO,
    MEDIA_CHANNEL_START_FAILED,
    INTERNAL,
}

internal fun AndroidLinkFailureKind.defaultFailureCode(): AndroidLinkFailureCode = when (this) {
    AndroidLinkFailureKind.USB_PERMISSION_DENIED ->
        AndroidLinkFailureCode.USB_PERMISSION_DENIED
    AndroidLinkFailureKind.AOA_UNSUPPORTED ->
        AndroidLinkFailureCode.AOA_PROTOCOL_UNSUPPORTED
    AndroidLinkFailureKind.AOA_SWITCH_FAILED ->
        AndroidLinkFailureCode.AOA_START_FAILED
    AndroidLinkFailureKind.PHONE_CONFIRMATION_TIMEOUT ->
        AndroidLinkFailureCode.AUTH_CONFIRMATION_TIMEOUT
    AndroidLinkFailureKind.AUTHENTICATION_FAILED ->
        AndroidLinkFailureCode.AUTH_PROTOCOL_FAILED
    AndroidLinkFailureKind.CERTIFICATE_MISSING ->
        AndroidLinkFailureCode.CERTIFICATE_LOAD_FAILED
    AndroidLinkFailureKind.CERTIFICATE_REJECTED ->
        AndroidLinkFailureCode.CERTIFICATE_CHANNEL_FAILED
    AndroidLinkFailureKind.RTSP_TIMEOUT ->
        AndroidLinkFailureCode.RTSP_NEGOTIATION_FAILED
    AndroidLinkFailureKind.DEVICE_DETACHED ->
        AndroidLinkFailureCode.USB_DEVICE_DETACHED
    AndroidLinkFailureKind.USB_IO ->
        AndroidLinkFailureCode.USB_IO_FAILED
    AndroidLinkFailureKind.MEDIA_CHANNEL_START_FAILED ->
        AndroidLinkFailureCode.RTSP_START_FAILED
    AndroidLinkFailureKind.INTERNAL ->
        AndroidLinkFailureCode.INTERNAL
}
