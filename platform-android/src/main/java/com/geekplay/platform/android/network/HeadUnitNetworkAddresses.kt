package com.geekplay.platform.android.network

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections

data class ProjectionNetworkEvidence(
    val frequencyMHz: Int?,
    val channel: Int?,
    val ipv4: Inet4Address?,
    val hasIpv6: Boolean,
    val backend: HeadUnitNetworkBackend? = null,
)

fun HeadUnitNetworkEndpoint.projectionEvidence(): ProjectionNetworkEvidence? {
    val addresses = runCatching { headUnitNetworkAddresses(this) }.getOrNull() ?: return null
    val observedFrequency = frequencyMHz?.takeIf { it > 0 }
    return ProjectionNetworkEvidence(
        frequencyMHz = observedFrequency,
        channel = observedFrequency?.let(::wifiFrequencyMhzToChannel),
        ipv4 = addresses.filterIsInstance<Inet4Address>().firstOrNull(),
        hasIpv6 = addresses.any { it is Inet6Address },
        backend = backend,
    )
}

/** Reads only the interface that owns this lease, never the system's default network. */
fun headUnitNetworkAddresses(endpoint: HeadUnitNetworkEndpoint): List<InetAddress> {
    val primary = endpoint.hostAddress ?: throw HeadUnitNetworkException(
        HeadUnitNetworkFailureReason.HOTSPOT_UNAVAILABLE, "Projection network has no host address")
    val networkInterface = (if (endpoint.interfaceName != null) {
        NetworkInterface.getByName(endpoint.interfaceName)
    } else NetworkInterface.getByInetAddress(primary))
        ?: throw HeadUnitNetworkException(HeadUnitNetworkFailureReason.HOTSPOT_UNAVAILABLE,
            "Projection network interface is unavailable")
    return projectionInterfaceAddresses(primary, networkInterface.index,
        Collections.list(networkInterface.inetAddresses))
}

internal fun projectionInterfaceAddresses(
    primary: InetAddress,
    interfaceIndex: Int,
    addresses: List<InetAddress>,
): List<InetAddress> {
    val usable = addresses.filter {
        !it.isAnyLocalAddress && !it.isLoopbackAddress && !it.isMulticastAddress &&
            (it is Inet4Address || it is Inet6Address && it.isLinkLocalAddress)
    }
    if (primary !in usable) throw HeadUnitNetworkException(
        HeadUnitNetworkFailureReason.HOTSPOT_UNAVAILABLE,
        "Projection network host address no longer belongs to its interface")
    return usable.sortedBy { it != primary }.distinctBy { it is Inet6Address }.map { address ->
        if (address is Inet6Address) {
            require(interfaceIndex > 0) { "Projection IPv6 address requires an interface scope" }
            Inet6Address.getByAddress(null, address.address, interfaceIndex)
        } else address
    }
}
