package com.geekplay.network

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import org.junit.Assert.*
import org.junit.Test

class AirPlayControlListenersTest {
    private val ipv4 = InetAddress.getByName("127.0.0.1")
    private val ipv6 = InetAddress.getByName("::1")

    @Test
    fun twoSpecificAddressesShareOnePortAndAcceptTheirOwnFamily() {
        val listeners = AirPlayControlListeners.bind(listOf(ipv4, ipv6), 0)
        try {
            assertEquals(listOf(ipv4, ipv6), listeners.addresses)
            val port = listeners.servers.first().localPort
            assertEquals(listOf(port, port), listeners.servers.map { it.localPort })
            listeners.servers.zip(listeners.addresses).forEach { (server, address) ->
                assertEquals(address, server.inetAddress)
                Socket().use { client ->
                    client.connect(InetSocketAddress(address, port), 1000)
                    server.soTimeout = 1000
                    server.accept().use { accepted -> assertEquals(address, accepted.localAddress) }
                }
            }
        } finally { listeners.close() }
        assertTrue(listeners.servers.all { it.isClosed })
        listeners.close()
    }

    @Test
    fun secondFamilyFailureClosesTheFirstListenerAndNeverChangesPort() {
        ServerSocket().use { occupied ->
            occupied.bind(InetSocketAddress(ipv6, 0))
            val port = occupied.localPort
            val error = assertThrows(IOException::class.java) {
                AirPlayControlListeners.bind(listOf(ipv4, ipv6), port)
            }
            assertTrue(error.message!!.contains(":$port"))
            assertFalse(occupied.isClosed)
            ServerSocket().use { released -> released.bind(InetSocketAddress(ipv4, port)) }
        }
    }

    @Test
    fun singleFamilyAndDuplicateAddressesCreateOnlyOneListener() {
        for (address in listOf(ipv4, ipv6)) {
            AirPlayControlListeners.bind(listOf(address, address), 0).use { listeners ->
                assertEquals(listOf(address), listeners.addresses)
                assertEquals(1, listeners.servers.size)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            AirPlayControlListeners.bind(listOf(InetAddress.getByName("::")), 7749)
        }
    }
}
