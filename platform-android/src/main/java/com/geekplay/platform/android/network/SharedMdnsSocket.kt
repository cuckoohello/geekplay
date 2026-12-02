package com.geekplay.platform.android.network

import java.net.MulticastSocket
import java.net.SocketAddress

/** Called by the build-patched JmDNS constructor; API 21/22 need reuse enabled before bind. */
object SharedMdnsSocket {
    @JvmStatic
    fun open(address: SocketAddress): MulticastSocket {
        val socket = MulticastSocket(null)
        try {
            socket.reuseAddress = true
            socket.bind(address)
            return socket
        } catch (error: Throwable) {
            socket.close()
            throw error
        }
    }
}
