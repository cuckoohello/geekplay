package com.shilapi.xcertplay.network

import java.net.Inet6Address
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessHostAddressTest {
    @Test
    fun prefersUsableIpv4OnDualStackHotspot() {
        val ipv4 = address("192.168.43.1")

        assertEquals(
            ipv4,
            wirelessHostAddress(
                listOf(address("fe80::1234"), ipv4),
                interfaceIndex = 7,
            ),
        )
    }

    @Test
    fun fallsBackToScopedLinkLocalIpv6WhenIpv4IsMissing() {
        val selected = wirelessHostAddress(
            listOf(address("fe80::1234")),
            interfaceIndex = 8,
        ) as Inet6Address

        assertTrue(selected.isLinkLocalAddress)
        assertEquals(8, selected.scopeId)
    }

    @Test
    fun replacesAnExistingLinkLocalScopeWithTheHotspotInterface() {
        val staleScope = Inet6Address.getByAddress(null, address("fe80::1234").address, 3)

        val selected = wirelessHostAddress(listOf(staleScope), interfaceIndex = 8) as Inet6Address

        assertEquals(8, selected.scopeId)
    }

    @Test
    fun rejectsLoopbackAndInvalidIpv4Candidates() {
        assertNull(
            wirelessHostAddress(
                listOf(address("0.0.0.0"), address("127.0.0.1"), address("224.0.0.251")),
                interfaceIndex = 7,
            ),
        )
    }

    private fun address(value: String): InetAddress = InetAddress.getByName(value)
}
