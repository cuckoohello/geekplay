package com.geekplay.platform.gkui

import com.geekplay.platform.android.network.HeadUnitNetworkAdapter
import com.geekplay.platform.android.network.HeadUnitNetworkBackend
import com.geekplay.platform.android.network.HeadUnitNetworkDeadline
import com.geekplay.platform.android.network.HeadUnitNetworkEndpoint
import com.geekplay.platform.android.network.HeadUnitNetworkException
import com.geekplay.platform.android.network.HeadUnitNetworkLease
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkReadiness
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.platform.android.network.HeadUnitNetworkResource
import com.geekplay.platform.android.network.HeadUnitNetworkRestoreOutcome
import com.geekplay.platform.android.network.HeadUnitWifiBand
import com.geekplay.platform.android.network.HeadUnitWifiCredentials
import com.geekplay.platform.android.network.HeadUnitWifiSecurity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GkuiHeadUnitNetworkAdapterTest {
    @Test
    fun wifiDirectRestoresOnlyChangedRadiosInReverseOrder() {
        val events = mutableListOf<String>()
        val radio = FakeRadio(
            events = events,
            wifi = GkuiRadioState.DISABLED,
            softAp = GkuiRadioState.ENABLED,
        )
        val delegate = FakeNetworkAdapter(events)
        val adapter = GkuiHeadUnitNetworkAdapter(delegate, radio)

        val lease = adapter.acquire(wifiDirectRequest(), deadline())

        assertEquals(
            listOf("softap:false", "wifi:true", "delegate:acquire"),
            events,
        )
        events.clear()

        val first = lease.close()
        val second = lease.close()

        assertSame(first, second)
        assertTrue(first.completed)
        assertEquals(
            setOf(
                HeadUnitNetworkResource.NETWORK_BACKEND,
                HeadUnitNetworkResource.WIFI_STATION,
                HeadUnitNetworkResource.OEM_PRIVATE_SOFT_AP,
            ),
            first.releasedResources,
        )
        assertEquals(
            listOf("delegate:close", "wifi:false", "softap:true"),
            events,
        )
    }

    @Test
    fun alreadySuitableWifiDirectStateIsLeftUntouched() {
        val events = mutableListOf<String>()
        val radio = FakeRadio(
            events = events,
            wifi = GkuiRadioState.ENABLED,
            softAp = GkuiRadioState.DISABLED,
        )
        val adapter = GkuiHeadUnitNetworkAdapter(FakeNetworkAdapter(events), radio)

        val lease = adapter.acquire(wifiDirectRequest(), deadline())
        lease.close()

        assertEquals(listOf("delegate:acquire", "delegate:close"), events)
    }

    @Test
    fun wifiDirectRestoresSoftApWithoutChangingInitiallyEnabledWifi() {
        val events = mutableListOf<String>()
        val radio = FakeRadio(
            events = events,
            wifi = GkuiRadioState.ENABLED,
            softAp = GkuiRadioState.ENABLED,
        )
        val adapter = GkuiHeadUnitNetworkAdapter(FakeNetworkAdapter(events), radio)

        val lease = adapter.acquire(wifiDirectRequest(), deadline())
        lease.close()

        assertEquals(
            listOf(
                "softap:false",
                "delegate:acquire",
                "delegate:close",
                "softap:true",
            ),
            events,
        )
    }

    @Test
    fun manualModeUsesDetectedSoftApCredentialsAndRestoresStationMode() {
        val events = mutableListOf<String>()
        val detected = GkuiSoftApConfiguration(
            credentials = credentials("GKUI-Auto", "87654321"),
            band = HeadUnitWifiBand.GHZ_2_4,
            channel = 6,
        )
        val radio = FakeRadio(
            events = events,
            wifi = GkuiRadioState.ENABLED,
            softAp = GkuiRadioState.DISABLED,
            configuration = detected,
        )
        val delegate = FakeNetworkAdapter(events)
        val adapter = GkuiHeadUnitNetworkAdapter(delegate, radio)
        val fallback = HeadUnitNetworkRequest(
            mode = HeadUnitNetworkMode.MANUAL_HOTSPOT,
            credentials = credentials("Fallback", "12345678"),
        )

        val lease = adapter.acquire(fallback, deadline())

        assertEquals("GKUI-Auto", delegate.lastRequest?.credentials?.ssid)
        assertEquals(6, delegate.lastRequest?.channel)
        assertEquals(HeadUnitNetworkBackend.OEM_PRIVATE_SOFT_AP, lease.endpoint.backend)
        assertEquals(
            listOf("wifi:false", "softap:true", "delegate:acquire"),
            events,
        )
        events.clear()

        lease.close()

        assertEquals(
            listOf("delegate:close", "softap:false", "wifi:true"),
            events,
        )
    }

    @Test
    fun preExistingManualSoftApIsNotToggled() {
        val events = mutableListOf<String>()
        val detected = GkuiSoftApConfiguration(
            credentials = credentials("GKUI-Auto", "87654321"),
            band = HeadUnitWifiBand.GHZ_2_4,
            channel = 0,
        )
        val adapter = GkuiHeadUnitNetworkAdapter(
            delegate = FakeNetworkAdapter(events),
            radio = FakeRadio(
                events = events,
                wifi = GkuiRadioState.DISABLED,
                softAp = GkuiRadioState.ENABLED,
                configuration = detected,
            ),
        )
        val request = HeadUnitNetworkRequest(
            mode = HeadUnitNetworkMode.MANUAL_HOTSPOT,
            credentials = credentials("Fallback", "12345678"),
        )

        adapter.acquire(request, deadline()).close()

        assertEquals(listOf("delegate:acquire", "delegate:close"), events)
    }

    @Test
    fun leaseDelegatesReuseValidationUntilClosed() {
        val events = mutableListOf<String>()
        val adapter = GkuiHeadUnitNetworkAdapter(
            delegate = FakeNetworkAdapter(events, reusable = true),
            radio = FakeRadio(
                events = events,
                wifi = GkuiRadioState.ENABLED,
                softAp = GkuiRadioState.DISABLED,
            ),
        )

        val lease = adapter.acquire(wifiDirectRequest(), deadline())

        assertTrue(lease.isValidForReuse(deadline()))
        lease.close()
        assertFalse(lease.isValidForReuse(deadline()))
    }

    @Test
    fun leaseDelegatesPeerChecksUntilClosed() {
        val events = mutableListOf<String>()
        val adapter = GkuiHeadUnitNetworkAdapter(
            delegate = FakeNetworkAdapter(events, peerConnected = true),
            radio = FakeRadio(
                events = events,
                wifi = GkuiRadioState.ENABLED,
                softAp = GkuiRadioState.DISABLED,
            ),
        )

        val lease = adapter.acquire(wifiDirectRequest(), deadline())

        assertTrue(lease.hasConnectedPeer(deadline()))
        lease.close()
        assertFalse(lease.hasConnectedPeer(deadline()))
    }

    @Test
    fun delegateFailureRollsBackRadioBeforePropagating() {
        val events = mutableListOf<String>()
        val radio = FakeRadio(
            events = events,
            wifi = GkuiRadioState.DISABLED,
            softAp = GkuiRadioState.ENABLED,
        )
        val delegate = FakeNetworkAdapter(events, acquireFailure = true)
        val adapter = GkuiHeadUnitNetworkAdapter(delegate, radio)

        assertThrows(IllegalStateException::class.java) {
            adapter.acquire(wifiDirectRequest(), deadline())
        }

        assertEquals(
            listOf(
                "softap:false",
                "wifi:true",
                "delegate:acquire",
                "wifi:false",
                "softap:true",
            ),
            events,
        )
    }

    @Test
    fun failedSecondTransitionRollsBackOnlyTheFirstMutation() {
        val events = mutableListOf<String>()
        val radio = FakeRadio(
            events = events,
            wifi = GkuiRadioState.DISABLED,
            softAp = GkuiRadioState.ENABLED,
            failedTransitions = setOf("wifi:true"),
        )
        val adapter = GkuiHeadUnitNetworkAdapter(FakeNetworkAdapter(events), radio)

        assertThrows(HeadUnitNetworkException::class.java) {
            adapter.acquire(wifiDirectRequest(), deadline())
        }

        assertEquals(
            listOf("softap:false", "wifi:true", "softap:true"),
            events,
        )
    }

    @Test
    fun unknownRadioStatePreventsAnyMutation() {
        val events = mutableListOf<String>()
        val adapter = GkuiHeadUnitNetworkAdapter(
            delegate = FakeNetworkAdapter(events),
            radio = FakeRadio(
                events = events,
                wifi = GkuiRadioState.UNKNOWN,
                softAp = GkuiRadioState.DISABLED,
            ),
        )

        assertThrows(HeadUnitNetworkException::class.java) {
            adapter.acquire(wifiDirectRequest(), deadline())
        }

        assertTrue(events.isEmpty())
    }

    @Test
    fun failedRestoreIsReturnedAsStructuredOutcome() {
        val events = mutableListOf<String>()
        val radio = FakeRadio(
            events = events,
            wifi = GkuiRadioState.DISABLED,
            softAp = GkuiRadioState.DISABLED,
            failedTransitions = setOf("wifi:false"),
        )
        val adapter = GkuiHeadUnitNetworkAdapter(FakeNetworkAdapter(events), radio)

        val outcome = adapter.acquire(wifiDirectRequest(), deadline()).close()

        assertFalse(outcome.completed)
        assertEquals(1, outcome.failures.size)
        assertEquals(HeadUnitNetworkResource.WIFI_STATION, outcome.failures.single().resource)
    }

    private fun wifiDirectRequest() = HeadUnitNetworkRequest(
        mode = HeadUnitNetworkMode.WIFI_DIRECT,
        credentials = credentials("DIRECT-Test", "12345678"),
    )

    private fun credentials(ssid: String, passphrase: String) =
        HeadUnitWifiCredentials(ssid, passphrase, HeadUnitWifiSecurity.WPA2)

    private fun deadline() = HeadUnitNetworkDeadline.afterMillis(10_000)

    private class FakeNetworkAdapter(
        private val events: MutableList<String>,
        private val acquireFailure: Boolean = false,
        private val reusable: Boolean = false,
        private val peerConnected: Boolean = false,
    ) : HeadUnitNetworkAdapter {
        override val label = "fake"

        var lastRequest: HeadUnitNetworkRequest? = null

        override fun readiness(mode: HeadUnitNetworkMode) = HeadUnitNetworkReadiness.READY

        override fun acquire(
            request: HeadUnitNetworkRequest,
            deadline: HeadUnitNetworkDeadline,
        ): HeadUnitNetworkLease {
            events += "delegate:acquire"
            lastRequest = request
            if (acquireFailure) error("delegate failed")
            val credentials = requireNotNull(request.credentials)
            return object : HeadUnitNetworkLease {
                override val endpoint = HeadUnitNetworkEndpoint(
                    credentials = credentials,
                    channel = request.channel,
                    frequencyMHz = null,
                    bssid = null,
                    interfaceName = "test0",
                    hostAddress = null,
                    bandLabel = "test",
                    backend = HeadUnitNetworkBackend.MANUAL_HOTSPOT,
                )

                override fun isValidForReuse(deadline: HeadUnitNetworkDeadline): Boolean =
                    reusable

                override fun hasConnectedPeer(deadline: HeadUnitNetworkDeadline): Boolean =
                    peerConnected

                override fun close(): HeadUnitNetworkRestoreOutcome {
                    events += "delegate:close"
                    return HeadUnitNetworkRestoreOutcome(
                        releasedResources = setOf(HeadUnitNetworkResource.NETWORK_BACKEND),
                    )
                }
            }
        }
    }

    private class FakeRadio(
        private val events: MutableList<String>,
        private var wifi: GkuiRadioState,
        private var softAp: GkuiRadioState,
        private val configuration: GkuiSoftApConfiguration? = null,
        private val failedTransitions: Set<String> = emptySet(),
    ) : GkuiRadioControl {
        override fun wifiState() = wifi

        override fun softApState() = softAp

        override fun readSoftApConfiguration() = configuration

        override fun setWifiEnabled(
            enabled: Boolean,
            deadline: HeadUnitNetworkDeadline,
        ): Boolean {
            val event = "wifi:$enabled"
            events += event
            if (event in failedTransitions) return false
            wifi = if (enabled) GkuiRadioState.ENABLED else GkuiRadioState.DISABLED
            return true
        }

        override fun setSoftApEnabled(
            enabled: Boolean,
            deadline: HeadUnitNetworkDeadline,
        ): Boolean {
            val event = "softap:$enabled"
            events += event
            if (event in failedTransitions) return false
            softAp = if (enabled) GkuiRadioState.ENABLED else GkuiRadioState.DISABLED
            return true
        }
    }
}
