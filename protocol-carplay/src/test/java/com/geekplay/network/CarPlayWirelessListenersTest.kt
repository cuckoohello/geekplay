package com.geekplay.network

import com.geekplay.airplay.AirPlayConfig
import com.geekplay.airplay.AirPlayDisplayConfig
import com.geekplay.airplay.AirPlayIdentity
import com.geekplay.airplay.AirPlayMediaHandler
import com.geekplay.airplay.AirPlaySessionListener
import com.geekplay.airplay.PairingStore
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class CarPlayWirelessListenersTest {
    private val ipv4 = InetAddress.getByName("127.0.0.1")
    private val ipv6 = InetAddress.getByName("::1")

    @Test
    fun attachmentOwnsBothListenerFamiliesAndDetachReleasesBoth() {
        val service = Robolectric.buildService(CarPlayVpnService::class.java).create().get()
        val port = freePort()
        val priorThreads = Thread.getAllStackTraces().keys
        try {
            assertEquals(CarPlayVpnService.AttachResult.Started, attach(service, port))
            val acceptors = Thread.getAllStackTraces().keys.filter {
                it.name == "airplay-accept" && it !in priorThreads
            }
            assertEquals(2, acceptors.size)
            assertTrue(service.isAttached())
            for (address in listOf(ipv4, ipv6)) {
                assertThrows(java.io.IOException::class.java) {
                    ServerSocket().use { it.bind(InetSocketAddress(address, port)) }
                }
            }
            service.detach()
            assertFalse(service.isAttached())
            // Linux keeps the listening FD until its blocked accept call has unwound.
            acceptors.forEach { thread ->
                thread.join(1_000)
                assertFalse("Detached listener thread must exit", thread.isAlive)
            }
            for (address in listOf(ipv4, ipv6)) {
                ServerSocket().use { it.bind(InetSocketAddress(address, port)) }
            }
        } finally { service.detach() }
    }

    @Test
    fun partialBindFailureDoesNotLeaveAnAttachedListenerOrPublishReady() {
        val service = Robolectric.buildService(CarPlayVpnService::class.java).create().get()
        ServerSocket().use { occupied ->
            occupied.bind(InetSocketAddress(ipv6, 0))
            val port = occupied.localPort
            val result = attach(service, port)
            assertTrue(result is CarPlayVpnService.AttachResult.Failed)
            assertFalse(service.isAttached())
            ServerSocket().use { it.bind(InetSocketAddress(ipv4, port)) }
        }
        service.detach()
    }

    private fun attach(service: CarPlayVpnService, port: Int) = service.attachWireless(
        bindAddresses = listOf(ipv4, ipv6),
        config = AirPlayConfig("test", "02:00:00:00:00:02", "02:00:00:00:00:01", "950.7.1",
            AirPlayDisplayConfig(1920, 720), port = port),
        identity = AirPlayIdentity(ByteArray(32), ByteArray(32), "test"),
        pairings = PairingStore(),
        mfi = null,
        listener = object : AirPlaySessionListener {},
        media = object : AirPlayMediaHandler {},
    )

    private fun freePort(): Int = AirPlayControlListeners.bind(listOf(ipv4, ipv6), 0).use {
        it.servers.first().localPort
    }
}
