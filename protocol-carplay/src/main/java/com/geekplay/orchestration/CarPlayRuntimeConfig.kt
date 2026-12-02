package com.geekplay.orchestration

import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.transport.Iap2IdentificationConfig
import com.geekplay.transport.UsbDeviceId
import java.net.Inet6Address
import java.net.InetAddress

enum class CarPlayTransport {
    WIRED,
    WIRELESS,
}

/**
 * Deployment-owned constants for one head unit.
 */
class CarPlayRuntimeConfig(
    val iphoneDevices: List<UsbDeviceId> = emptyList(),
    val mfiCertificateAssetPath: String = DEFAULT_MFI_CERTIFICATE_ASSET_PATH,
    val mfiPrivateKeyAssetPath: String = DEFAULT_MFI_PRIVATE_KEY_ASSET_PATH,
    val hostMac: ByteArray = DEFAULT_HOST_MAC,
    val linkLocal: String = "fe80::2",
    val identification: Iap2IdentificationConfig,
    val availableCurrentMilliAmps: Int = 2400,
    val label: String = "geekplay",
    val hostName: String = "geekplay",
    val transport: CarPlayTransport = CarPlayTransport.WIRED,
    val networkRequest: HeadUnitNetworkRequest = HeadUnitNetworkRequest(HeadUnitNetworkMode.WIFI_DIRECT),
    val locationReportingEnabled: Boolean = false,
    val diagnosticLoggingEnabled: Boolean = false,
    val preferredWirelessDeviceAddress: String? = null,
) {
    init {
        require(iphoneDevices.all { it.vendorId == APPLE_VENDOR_ID }) {
            "iPhone USB identities must use Apple vendor ID 0x${APPLE_VENDOR_ID.toString(16)}"
        }
        require(hostMac.size == 6) { "hostMac must be 6 bytes" }
        require(isLinkLocalIpv6(linkLocal)) { "linkLocal must be a link-local IPv6 literal" }
        require(availableCurrentMilliAmps in 0..0xffff) {
            "availableCurrentMilliAmps must be in 0..65535"
        }
        require(label.isNotBlank()) { "label must not be blank" }
        require(hostName.isNotBlank()) { "hostName must not be blank" }
        require(isSafeAssetPath(mfiCertificateAssetPath)) {
            "MFi certificate asset path must be relative and traversal-free"
        }
        require(isSafeAssetPath(mfiPrivateKeyAssetPath)) {
            "MFi private-key asset path must be relative and traversal-free"
        }
    }

    companion object {
        const val APPLE_VENDOR_ID = 0x05ac
        const val DEFAULT_MFI_CERTIFICATE_ASSET_PATH = "offline-mfi/certificate.p7b"
        const val DEFAULT_MFI_PRIVATE_KEY_ASSET_PATH = "offline-mfi/identity.pk8"
        val DEFAULT_HOST_MAC = byteArrayOf(0x02, 0x00, 0x00, 0x00, 0x00, 0x02)

        private fun isSafeAssetPath(value: String): Boolean =
            value.isNotBlank() &&
                !value.startsWith('/') &&
                '\u0000' !in value &&
                value.split('/').none { it.isEmpty() || it == "." || it == ".." }

        private fun isLinkLocalIpv6(value: String): Boolean {
            if (value.contains('%') || '\u0000' in value || !value.contains(':')) return false
            return try {
                val address = InetAddress.getByName(value)
                address is Inet6Address && address.isLinkLocalAddress
            } catch (_: Exception) {
                false
            }
        }
    }
}
