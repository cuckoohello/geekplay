package com.geekplay.orchestration

import com.geekplay.platform.android.network.HeadUnitNetworkBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WirelessStartSessionTimeoutTest {
    @Test
    fun hotspotFirstAttemptWaitsForALatePhoneJoin() {
        for (backend in listOf(
            HeadUnitNetworkBackend.LOCAL_ONLY_HOTSPOT,
            HeadUnitNetworkBackend.MANUAL_HOTSPOT,
            HeadUnitNetworkBackend.OEM_PRIVATE_SOFT_AP,
        )) {
            for (useLearnedIpv4 in listOf(false, true)) {
                for (dualStack in listOf(false, true)) {
                    assertEquals(
                        "$backend learnedIpv4=$useLearnedIpv4 dualStack=$dualStack",
                        60_000L,
                        wirelessStartSessionTimeoutMillis(
                            backend = backend,
                            retriedIpv4 = false,
                            useLearnedIpv4 = useLearnedIpv4,
                            dualStack = dualStack,
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun wifiDirectKeepsTheShorterHandshakeBudget() {
        assertEquals(
            20_000L,
            wirelessStartSessionTimeoutMillis(
                backend = HeadUnitNetworkBackend.WIFI_DIRECT,
                retriedIpv4 = false,
                useLearnedIpv4 = true,
                dualStack = false,
            ),
        )
        assertEquals(
            35_000L,
            wirelessStartSessionTimeoutMillis(
                backend = HeadUnitNetworkBackend.WIFI_DIRECT,
                retriedIpv4 = false,
                useLearnedIpv4 = false,
                dualStack = true,
            ),
        )
        assertNull(
            wirelessStartSessionTimeoutMillis(
                backend = HeadUnitNetworkBackend.WIFI_DIRECT,
                retriedIpv4 = false,
                useLearnedIpv4 = false,
                dualStack = false,
            ),
        )
    }

    @Test
    fun ipv4RetryStaysBoundedOnEveryBackend() {
        for (backend in HeadUnitNetworkBackend.entries) {
            assertEquals(
                backend.name,
                20_000L,
                wirelessStartSessionTimeoutMillis(
                    backend = backend,
                    retriedIpv4 = true,
                    useLearnedIpv4 = true,
                    dualStack = true,
                ),
            )
        }
    }
}
