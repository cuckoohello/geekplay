package com.geekplay.platform.android.network

import java.net.InetSocketAddress
import org.junit.Assert.*
import org.junit.Test

class SharedMdnsSocketTest {
    @Test
    fun multicastInstancesCanShareTheSamePortAndCloseIndependently() {
        SharedMdnsSocket.open(InetSocketAddress(0)).use { first ->
            SharedMdnsSocket.open(InetSocketAddress(first.localPort)).use { second ->
                assertTrue(first.reuseAddress)
                assertTrue(second.reuseAddress)
                assertEquals(first.localPort, second.localPort)
            }
            assertFalse(first.isClosed)
        }
    }
}
