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
    val detail: String? = null,
    val retryable: Boolean = true,
)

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
