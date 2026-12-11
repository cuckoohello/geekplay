package com.geekplay.platform.gkui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GkuiBluetoothProfileReleaseTest {
    @Test
    fun selectedPhoneMayOwnEitherAudioProfileBeforeGlobalDisconnect() {
        for (profiles in listOf(
            GkuiAudioProfileSnapshot(
                mediaAddresses = setOf(ADDRESS),
                phoneAddresses = emptySet(),
            ),
            GkuiAudioProfileSnapshot(
                mediaAddresses = emptySet(),
                phoneAddresses = setOf(ADDRESS),
            ),
        )) {
            val control = FakeControl()
            val result = GkuiBluetoothProfileRelease(control).release(ADDRESS, profiles)

            assertEquals(GkuiProfileReleaseResult.Completed("0"), result)
            assertEquals(listOf("ready", "disconnect-all"), control.calls)
        }
    }

    @Test
    fun selectedPhoneWithoutAnAudioProfileSkipsGlobalDisconnect() {
        val control = FakeControl()
        val result = GkuiBluetoothProfileRelease(control).release(
            selectedAddress = ADDRESS,
            profiles = GkuiAudioProfileSnapshot(
                mediaAddresses = emptySet(),
                phoneAddresses = emptySet(),
            ),
        )

        assertEquals(
            GkuiProfileReleaseResult.Skipped("selected_profiles_unavailable"),
            result,
        )
        assertTrue(control.calls.isEmpty())
    }

    @Test
    fun anotherPhoneDoesNotAuthorizeGlobalDisconnect() {
        val control = FakeControl()
        val result = GkuiBluetoothProfileRelease(control).release(
            selectedAddress = ADDRESS,
            profiles = GkuiAudioProfileSnapshot(
                mediaAddresses = setOf(OTHER_ADDRESS),
                phoneAddresses = setOf(OTHER_ADDRESS),
            ),
        )

        assertEquals(
            GkuiProfileReleaseResult.Skipped("selected_profiles_unavailable"),
            result,
        )
        assertTrue(control.calls.isEmpty())
    }

    @Test
    fun commandInvocationCountsAsCompletedRegardlessOfVendorReplyValue() {
        listOf(0, false, null).forEach { reply ->
            val control = FakeControl(reply = reply)
            val result = GkuiBluetoothProfileRelease(control).release(
                selectedAddress = ADDRESS.lowercase(),
                profiles = bothProfiles(),
            )

            assertEquals(
                GkuiProfileReleaseResult.Completed(reply?.toString() ?: "null"),
                result,
            )
            assertEquals(listOf("ready", "disconnect-all"), control.calls)
        }
    }

    @Test
    fun unavailableServiceSkipsDisconnect() {
        val control = FakeControl(ready = false)

        val result = GkuiBluetoothProfileRelease(control).release(ADDRESS, bothProfiles())

        assertEquals(GkuiProfileReleaseResult.Skipped("service_unavailable"), result)
        assertEquals(listOf("ready"), control.calls)
    }

    @Test
    fun cancellationAfterReadinessPreventsLateGlobalDisconnect() {
        val control = FakeControl()
        var cancellationChecks = 0

        val result = GkuiBluetoothProfileRelease(control).release(
            selectedAddress = ADDRESS,
            profiles = bothProfiles(),
            isCancelled = {
                cancellationChecks += 1
                cancellationChecks >= 2
            },
        )

        assertEquals(GkuiProfileReleaseResult.Skipped("cancelled"), result)
        assertEquals(listOf("ready"), control.calls)
    }

    @Test
    fun reflectionBridgeUsesOnlyPublicEcarxMethods() {
        val settings = FakeSettings()
        val control = ReflectiveEcarxBluetoothProfileControl(
            createBt = { FakeBt(settings) },
        )

        assertTrue(control.awaitBluetoothServiceReady(0))
        assertEquals(0, control.disconnectAllProfiles())
        assertEquals(1, settings.readyChecks)
        assertEquals(1, settings.disconnectCalls)
    }

    private fun bothProfiles() = GkuiAudioProfileSnapshot(
        mediaAddresses = setOf(ADDRESS),
        phoneAddresses = setOf(ADDRESS),
    )

    private class FakeControl(
        private val ready: Boolean = true,
        private val reply: Any? = 0,
    ) : GkuiBluetoothProfileControl {
        val calls = mutableListOf<String>()

        override fun awaitBluetoothServiceReady(timeoutMillis: Long): Boolean {
            calls += "ready"
            return ready
        }

        override fun disconnectAllProfiles(): Any? {
            calls += "disconnect-all"
            return reply
        }
    }

    class FakeBt(
        private val settings: FakeSettings,
    ) {
        fun getBtSettings(): FakeSettings = settings
    }

    class FakeSettings {
        var readyChecks = 0
        var disconnectCalls = 0

        fun isBluetoothServiceReady(): Boolean {
            readyChecks += 1
            return true
        }

        fun reqBtDisconnectAll(): Int {
            disconnectCalls += 1
            return 0
        }
    }

    private companion object {
        const val ADDRESS = "AA:BB:CC:DD:EE:01"
        const val OTHER_ADDRESS = "AA:BB:CC:DD:EE:02"
    }
}
