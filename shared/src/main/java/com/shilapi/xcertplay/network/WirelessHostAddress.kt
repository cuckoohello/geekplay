package com.shilapi.xcertplay.network

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Chooses the address advertised to an iPhone for a wireless CarPlay access point.
 *
 * A scoped IPv6 link-local address is preferred when the interface exposes one. The E01 `ap0`
 * hotspot currently has IPv4, so a usable non-link-local IPv4 address remains the fallback.
 */
internal fun wirelessHostAddress(
    addresses: List<InetAddress>,
    interfaceIndex: Int,
): InetAddress? {
    if (interfaceIndex > 0) {
        addresses.filterIsInstance<Inet6Address>().firstOrNull { it.isLinkLocalAddress }?.let {
            return Inet6Address.getByAddress(null, it.address, interfaceIndex)
        }
    }
    return addresses.firstOrNull {
        it is Inet4Address &&
            !it.isLoopbackAddress &&
            !it.isLinkLocalAddress &&
            !it.isAnyLocalAddress &&
            !it.isMulticastAddress
    }
}
