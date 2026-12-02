package com.geekplay.platform.android.network

import java.net.Inet6Address
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class HeadUnitNetworkAddressesTest {
    private val ipv4 = InetAddress.getByName("192.168.49.1")
    private val ipv6 = InetAddress.getByName("fe80::1")

    @Test
    fun keepsThePrimaryAddressAndOneAddressPerFamilyFromTheSameInterface() {
        val selected = projectionInterfaceAddresses(ipv4, 7, listOf(
            InetAddress.getByName("::"), InetAddress.getByName("::1"),
            InetAddress.getByName("ff02::fb"), ipv6, ipv4,
            InetAddress.getByName("192.168.49.2"), InetAddress.getByName("2001:db8::1"),
        ))
        assertEquals(2, selected.size)
        assertEquals(ipv4, selected.first())
        assertEquals(ipv6, selected.last())
        assertEquals(7, (selected.last() as Inet6Address).scopeId)
    }

    @Test
    fun ipv6PrimaryAndSingleFamilyNetworksRemainSupported() {
        val selected = projectionInterfaceAddresses(ipv6, 9, listOf(ipv4, ipv6))
        assertEquals(ipv6, selected.first())
        assertEquals(9, (selected.first() as Inet6Address).scopeId)
        assertEquals(ipv4, selected.last())
        assertEquals(listOf(ipv4), projectionInterfaceAddresses(ipv4, 0, listOf(ipv4)))
        val onlyIpv6 = projectionInterfaceAddresses(ipv6, 9, listOf(ipv6))
        assertEquals(1, onlyIpv6.size)
        assertEquals(9, (onlyIpv6.single() as Inet6Address).scopeId)
    }

    @Test
    fun disappearedPrimaryOrUnscopedIpv6DoesNotPublishAnInventedAddress() {
        val error = assertThrows(HeadUnitNetworkException::class.java) {
            projectionInterfaceAddresses(ipv4, 3, listOf(ipv6))
        }
        assertEquals(HeadUnitNetworkFailureReason.HOTSPOT_UNAVAILABLE, error.reason)
        assertThrows(IllegalArgumentException::class.java) {
            projectionInterfaceAddresses(ipv6, 0, listOf(ipv6))
        }
    }
}
