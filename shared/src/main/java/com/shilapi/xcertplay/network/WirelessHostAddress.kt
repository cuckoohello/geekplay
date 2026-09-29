package com.shilapi.xcertplay.network

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Chooses the address advertised to an iPhone for a wireless CarPlay access point.
 *
 * Prefer a usable IPv4 address on dual-stack hotspots so IPv4-only clients can reach AirPlay.
 * A scoped IPv6 link-local address remains the fallback for IPv6-only interfaces.
 */
internal fun wirelessHostAddress(
    addresses: List<InetAddress>,
    interfaceIndex: Int,
): InetAddress? {
    addresses.firstOrNull {
        it is Inet4Address &&
            !it.isLoopbackAddress &&
            !it.isLinkLocalAddress &&
            !it.isAnyLocalAddress &&
            !it.isMulticastAddress
    }?.let { return it }
    if (interfaceIndex > 0) {
        addresses.filterIsInstance<Inet6Address>().firstOrNull { it.isLinkLocalAddress }?.let {
            return Inet6Address.getByAddress(null, it.address, interfaceIndex)
        }
    }
    return null
}
