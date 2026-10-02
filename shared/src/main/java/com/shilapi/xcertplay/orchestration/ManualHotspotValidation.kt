package com.shilapi.xcertplay.orchestration

enum class ManualHotspotValidationIssue {
    SSID_REQUIRED,
    SSID_TOO_LONG,
    INVALID_CHARACTER,
    PASSPHRASE_LENGTH,
}

/** Rules an existing (car) hotspot must meet before CarPlay can hand its credentials to the iPhone. */
object ManualHotspotValidation {
    /** Security implied by the password: the car hotspot UI only offers open or WPA2 networks. */
    fun securityFor(passphrase: String): ManualHotspotSecurity =
        if (passphrase.isEmpty()) ManualHotspotSecurity.OPEN else ManualHotspotSecurity.WPA2

    fun issue(ssid: String, passphrase: String): ManualHotspotValidationIssue? = when {
        ssid.isBlank() -> ManualHotspotValidationIssue.SSID_REQUIRED
        ssid.encodeToByteArray().size > 32 -> ManualHotspotValidationIssue.SSID_TOO_LONG
        '\u0000' in ssid || '\u0000' in passphrase ->
            ManualHotspotValidationIssue.INVALID_CHARACTER
        passphrase.isNotEmpty() && passphrase.length !in 8..63 ->
            ManualHotspotValidationIssue.PASSPHRASE_LENGTH
        else -> null
    }

    /** Returns a message for the user, or null when the name and password can be used. */
    fun validate(ssid: String, passphrase: String): String? = when (issue(ssid, passphrase)) {
        ManualHotspotValidationIssue.SSID_REQUIRED -> "Enter the car hotspot name"
        ManualHotspotValidationIssue.SSID_TOO_LONG ->
            "The hotspot name must be at most 32 bytes"
        ManualHotspotValidationIssue.INVALID_CHARACTER ->
            "The name or password contains an invalid character"
        ManualHotspotValidationIssue.PASSPHRASE_LENGTH ->
            "The hotspot password must be 8–63 characters"
        null -> null
    }
}
