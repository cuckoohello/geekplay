package com.shilapi.xcertplay.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GkuiBluetoothProfileReleaseTest {
    @Test
    fun policyMapsAllEffectiveAudioRouteCombinations() {
        assertEquals(
            GkuiBluetoothProfileReleaseAction.HFP_AND_A2DP,
            GkuiBluetoothProfileReleasePolicy.resolve(
                mediaUsesCarPlay = true,
                phoneUsesCarPlay = true,
            ),
        )
        assertEquals(
            GkuiBluetoothProfileReleaseAction.UNSUPPORTED_HFP_ONLY,
            GkuiBluetoothProfileReleasePolicy.resolve(
                mediaUsesCarPlay = false,
                phoneUsesCarPlay = true,
            ),
        )
        assertEquals(
            GkuiBluetoothProfileReleaseAction.A2DP_ONLY,
            GkuiBluetoothProfileReleasePolicy.resolve(
                mediaUsesCarPlay = true,
                phoneUsesCarPlay = false,
            ),
        )
        assertEquals(
            GkuiBluetoothProfileReleaseAction.NONE,
            GkuiBluetoothProfileReleasePolicy.resolve(
                mediaUsesCarPlay = false,
                phoneUsesCarPlay = false,
            ),
        )
    }

    @Test
    fun releaseAllRequiresBothProfilesOnTheSelectedPhone() {
        val control = FakeControl()
        val result = GkuiBluetoothProfileReleaseExecutor(control).execute(
            action = GkuiBluetoothProfileReleaseAction.HFP_AND_A2DP,
            selectedAddress = ADDRESS,
            profiles = profiles(media = setOf(ADDRESS), phone = setOf(ADDRESS)),
        )

        assertEquals(
            GkuiBluetoothProfileReleaseResult.CommandInvoked(
                GkuiBluetoothProfileReleaseAction.HFP_AND_A2DP,
                "0",
            ),
            result,
        )
        assertEquals(listOf("ready", "all"), control.calls)
    }

    @Test
    fun a2dpReleaseTreatsVendorFalseReplyAsAnInvokedCommand() {
        val control = FakeControl(a2dpReply = false)
        val result = GkuiBluetoothProfileReleaseExecutor(control).execute(
            action = GkuiBluetoothProfileReleaseAction.A2DP_ONLY,
            selectedAddress = ADDRESS.lowercase(),
            profiles = profiles(media = setOf(ADDRESS)),
        )

        assertEquals(
            GkuiBluetoothProfileReleaseResult.CommandInvoked(
                GkuiBluetoothProfileReleaseAction.A2DP_ONLY,
                "false",
            ),
            result,
        )
        assertEquals(listOf("ready", "a2dp:$ADDRESS"), control.calls)
    }

    @Test
    fun missingSelectedProfileDoesNotIssueAGlobalDisconnect() {
        val control = FakeControl()
        val result = GkuiBluetoothProfileReleaseExecutor(control).execute(
            action = GkuiBluetoothProfileReleaseAction.HFP_AND_A2DP,
            selectedAddress = ADDRESS,
            profiles = profiles(media = setOf(ADDRESS), phone = emptySet()),
        )

        assertEquals(
            GkuiBluetoothProfileReleaseResult.TargetProfileUnavailable(
                GkuiBluetoothProfileReleaseAction.HFP_AND_A2DP,
                ADDRESS,
            ),
            result,
        )
        assertTrue(control.calls.isEmpty())
    }

    @Test
    fun hfpOnlyIsRecordedAsAGapWithoutTouchingTheVendorApi() {
        val control = FakeControl()
        val result = GkuiBluetoothProfileReleaseExecutor(control).execute(
            action = GkuiBluetoothProfileReleaseAction.UNSUPPORTED_HFP_ONLY,
            selectedAddress = ADDRESS,
            profiles = profiles(media = setOf(ADDRESS), phone = setOf(ADDRESS)),
        )

        assertEquals(GkuiBluetoothProfileReleaseResult.UnsupportedHfpOnly, result)
        assertEquals("unsupported_hfp_only", result.diagnosticSummary())
        assertTrue(control.calls.isEmpty())
    }

    @Test
    fun unavailableVendorServiceDoesNotIssueACommand() {
        val control = FakeControl(ready = false)
        val result = GkuiBluetoothProfileReleaseExecutor(control).execute(
            action = GkuiBluetoothProfileReleaseAction.A2DP_ONLY,
            selectedAddress = ADDRESS,
            profiles = profiles(media = setOf(ADDRESS)),
        )

        assertEquals(
            GkuiBluetoothProfileReleaseResult.ServiceUnavailable(
                GkuiBluetoothProfileReleaseAction.A2DP_ONLY,
            ),
            result,
        )
        assertEquals(listOf("ready"), control.calls)
    }

    @Test
    fun reflectionBridgeCallsOnlyThePublicEcarxMethods() {
        val settings = FakeSettings()
        val a2dp = FakeA2dp()
        val control = ReflectiveEcarxBluetoothProfileControl(
            createBt = { FakeBt(settings, a2dp) },
        )

        assertTrue(control.awaitBluetoothServiceReady(0))
        assertEquals(0, control.disconnectAllProfiles())
        assertFalse(control.disconnectA2dp(ADDRESS) as Boolean)
        assertEquals(1, settings.readyChecks)
        assertEquals(1, settings.disconnectAllCalls)
        assertEquals(listOf(ADDRESS), a2dp.disconnectedAddresses)
    }

    private fun profiles(
        media: Set<String> = emptySet(),
        phone: Set<String> = emptySet(),
    ) = BluetoothAudioProfileSnapshot(
        backend = WirelessBluetoothBackendType.GOC,
        mediaAddresses = media,
        phoneAddresses = phone,
    )

    class FakeControl(
        private val ready: Boolean = true,
        private val allReply: Any? = 0,
        private val a2dpReply: Any? = true,
    ) : EcarxBluetoothProfileControl {
        val calls = mutableListOf<String>()

        override fun awaitBluetoothServiceReady(timeoutMillis: Long): Boolean {
            calls += "ready"
            return ready
        }

        override fun disconnectAllProfiles(): Any? {
            calls += "all"
            return allReply
        }

        override fun disconnectA2dp(address: String): Any? {
            calls += "a2dp:$address"
            return a2dpReply
        }
    }

    class FakeBt(
        private val settings: FakeSettings,
        private val a2dp: FakeA2dp,
    ) {
        fun getBtSettings(): FakeSettings = settings

        fun getA2dp(): FakeA2dp = a2dp
    }

    class FakeSettings {
        var readyChecks = 0
        var disconnectAllCalls = 0

        fun isBluetoothServiceReady(): Boolean {
            readyChecks += 1
            return true
        }

        fun reqBtDisconnectAll(): Int {
            disconnectAllCalls += 1
            return 0
        }
    }

    class FakeA2dp {
        val disconnectedAddresses = mutableListOf<String>()

        fun reqA2dpDisconnect(address: String): Boolean {
            disconnectedAddresses += address
            return false
        }
    }

    private companion object {
        const val ADDRESS = "AA:BB:CC:DD:EE:01"
    }
}
