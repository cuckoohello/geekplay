package com.geekplay.orchestration

import com.geekplay.platform.android.network.HeadUnitWifiCredentials
import com.geekplay.platform.android.network.HeadUnitWifiSecurity
import java.security.MessageDigest

internal fun iap2WifiDirectCredentials(certificate: ByteArray): HeadUnitWifiCredentials {
    require(certificate.isNotEmpty()) { "MFi certificate must not be empty" }
    val digest = MessageDigest.getInstance("SHA-1").digest(certificate)
    val digestHex = buildString(digest.size * 2) {
        for (byte in digest) {
            val value = byte.toInt() and 0xff
            append(HEX_DIGITS[value ushr 4])
            append(HEX_DIGITS[value and 0x0f])
        }
    }
    return HeadUnitWifiCredentials(
        ssid = WIFI_P2P_SSID_PREFIX + digestHex.take(MFI_CERTIFICATE_SSID_SUFFIX_LENGTH),
        passphrase = digestHex.takeLast(MFI_CERTIFICATE_PASSPHRASE_LENGTH),
        security = HeadUnitWifiSecurity.WPA2,
    )
}

private const val WIFI_P2P_SSID_PREFIX = "DIRECT-geekplay"
private const val MFI_CERTIFICATE_SSID_SUFFIX_LENGTH = 4
private const val MFI_CERTIFICATE_PASSPHRASE_LENGTH = 8
private const val HEX_DIGITS = "0123456789abcdef"
