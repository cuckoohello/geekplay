package com.geekplay.network

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket

/** One attachment owns all specific-address listeners on one control port. */
internal class AirPlayControlListeners private constructor(
    val addresses: List<InetAddress>,
    val servers: List<ServerSocket>,
) : Closeable {
    override fun close() {
        var failure: IOException? = null
        servers.forEach { server ->
            try { server.close() } catch (error: IOException) {
                if (failure == null) failure = error else failure!!.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }

    companion object {
        fun bind(addresses: List<InetAddress>, port: Int): AirPlayControlListeners {
            require(addresses.isNotEmpty()) { "AirPlay needs at least one listener address" }
            require(port in 0..65535) { "Invalid AirPlay listener port" }
            val selected = addresses.distinct()
            require(selected.none { it.isAnyLocalAddress || it.isMulticastAddress }) {
                "AirPlay listener addresses must be specific unicast addresses"
            }
            val servers = mutableListOf<ServerSocket>()
            try {
                selected.forEach { address ->
                    val server = ServerSocket()
                    val sharedPort = servers.firstOrNull()?.localPort ?: port
                    try {
                        server.bind(InetSocketAddress(address, sharedPort))
                    } catch (error: Throwable) {
                        runCatching { server.close() }.onFailure(error::addSuppressed)
                        if (error is IOException) throw IOException(
                            "Could not bind AirPlay listener ${address.hostAddress}:$sharedPort", error)
                        throw error
                    }
                    servers += server
                }
                return AirPlayControlListeners(selected.toList(), servers.toList())
            } catch (error: Throwable) {
                servers.forEach { server -> runCatching { server.close() }.onFailure(error::addSuppressed) }
                throw error
            }
        }
    }
}
