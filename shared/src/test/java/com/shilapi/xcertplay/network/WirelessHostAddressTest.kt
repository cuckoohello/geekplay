package com.shilapi.xcertplay.network

import java.net.Inet6Address
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessHostAddressTest {
    @Test
    fun prefersScopedLinkLocalIpv6WhenTheHotspotProvidesOne() {
        val selected = wirelessHostAddress(
            listOf(address("192.168.43.1"), address("fe80::1234")),
            interfaceIndex = 7,
        ) as Inet6Address

        assertTrue(selected.isLinkLocalAddress)
        assertEquals(7, selected.scopeId)
    }

    @Test
    fun replacesAnExistingLinkLocalScopeWithTheHotspotInterface() {
        val staleScope = Inet6Address.getByAddress(null, address("fe80::1234").address, 3)

        val selected = wirelessHostAddress(listOf(staleScope), interfaceIndex = 8) as Inet6Address

        assertEquals(8, selected.scopeId)
    }

    @Test
    fun fallsBackToUsableIpv4ForTheE01ApInterface() {
        val ipv4 = address("192.168.43.1")

        assertEquals(
            ipv4,
            wirelessHostAddress(
                listOf(address("::1"), address("2001:db8::1"), ipv4),
                interfaceIndex = 7,
            ),
        )
        assertEquals(
            ipv4,
            wirelessHostAddress(listOf(address("fe80::1234"), ipv4), interfaceIndex = 0),
        )
        assertNull(
            wirelessHostAddress(
                listOf(address("0.0.0.0"), address("127.0.0.1"), address("224.0.0.251")),
                interfaceIndex = 7,
            ),
        )
    }

    private fun address(value: String): InetAddress = InetAddress.getByName(value)
}
