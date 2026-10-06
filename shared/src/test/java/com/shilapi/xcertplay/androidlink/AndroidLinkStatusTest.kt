package com.shilapi.xcertplay.androidlink

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidLinkStatusTest {
    @Test
    fun failureCodeValuesAreUnique() {
        val values = AndroidLinkFailureCode.entries.map(AndroidLinkFailureCode::value)

        assertEquals(values.size, values.toSet().size)
    }

    @Test
    fun legacyFailureKindsRetainStableDefaultCodes() {
        val expected = mapOf(
            AndroidLinkFailureKind.USB_PERMISSION_DENIED to
                AndroidLinkFailureCode.USB_PERMISSION_DENIED,
            AndroidLinkFailureKind.AOA_UNSUPPORTED to
                AndroidLinkFailureCode.AOA_PROTOCOL_UNSUPPORTED,
            AndroidLinkFailureKind.AOA_SWITCH_FAILED to
                AndroidLinkFailureCode.AOA_START_FAILED,
            AndroidLinkFailureKind.PHONE_CONFIRMATION_TIMEOUT to
                AndroidLinkFailureCode.AUTH_CONFIRMATION_TIMEOUT,
            AndroidLinkFailureKind.AUTHENTICATION_FAILED to
                AndroidLinkFailureCode.AUTH_PROTOCOL_FAILED,
            AndroidLinkFailureKind.CERTIFICATE_MISSING to
                AndroidLinkFailureCode.CERTIFICATE_LOAD_FAILED,
            AndroidLinkFailureKind.CERTIFICATE_REJECTED to
                AndroidLinkFailureCode.CERTIFICATE_CHANNEL_FAILED,
            AndroidLinkFailureKind.RTSP_TIMEOUT to
                AndroidLinkFailureCode.RTSP_NEGOTIATION_FAILED,
            AndroidLinkFailureKind.DEVICE_DETACHED to
                AndroidLinkFailureCode.USB_DEVICE_DETACHED,
            AndroidLinkFailureKind.USB_IO to
                AndroidLinkFailureCode.USB_IO_FAILED,
            AndroidLinkFailureKind.MEDIA_CHANNEL_START_FAILED to
                AndroidLinkFailureCode.RTSP_START_FAILED,
            AndroidLinkFailureKind.INTERNAL to
                AndroidLinkFailureCode.INTERNAL,
        )

        assertEquals(AndroidLinkFailureKind.entries.toSet(), expected.keys)
        expected.forEach { (kind, code) ->
            assertEquals(code, AndroidLinkFailure(kind).code)
        }
    }
}
