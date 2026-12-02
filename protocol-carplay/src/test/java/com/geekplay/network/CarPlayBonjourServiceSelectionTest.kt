package com.geekplay.network

import android.content.Context
import android.content.ContextWrapper
import com.geekplay.airplay.AirPlayConfig
import com.geekplay.airplay.AirPlayDisplayConfig
import com.geekplay.airplay.AirPlayIdentity
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class CarPlayBonjourServiceSelectionTest {
    @Test
    fun interfaceModeDoesNotStartTheCompetingSystemNsdService() {
        var nsdRequests = 0
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getApplicationContext(): Context = this
            override fun getSystemService(name: String): Any? {
                if (name == Context.NSD_SERVICE) nsdRequests++
                return super.getSystemService(name)
            }
        }
        val bonjour = CarPlayBonjour(
            context = context,
            config = AirPlayConfig("test", "02:00:00:00:00:02", "02:00:00:00:00:01", "950.7.1",
                AirPlayDisplayConfig(1920, 720), port = 7749),
            identity = AirPlayIdentity(ByteArray(32), ByteArray(32), "test"),
            advertisedHost = "192.168.49.1",
            useInterfaceMdns = true,
            additionalAddresses = listOf(InetAddress.getByName("192.168.49.2")),
        )
        bonjour.close()
        assertEquals(0, nsdRequests)
    }
}
