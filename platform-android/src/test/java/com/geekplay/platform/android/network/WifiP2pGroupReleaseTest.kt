package com.geekplay.platform.android.network

import android.content.Context
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowWifiP2pManager
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26], shadows = [WifiP2pGroupReleaseTest.ReleaseShadow::class])
class WifiP2pGroupReleaseTest {
    @Test
    fun missingRemovalCallbackIsSuccessWhenSystemConfirmsGroupIsGone() {
        assertNull(closeGroup(GroupReply.ABSENT, replyToRemoval = false))
    }

    @Test
    fun rejectedRemovalIsReportedWhenGroupStillExists() {
        val failure = requireNotNull(closeGroup(GroupReply.PRESENT))
        assertTrue(failure.message.orEmpty().contains("a group is still present"))
    }

    @Test
    fun missingGroupQueryCallbackIsNotEvidenceOfRelease() {
        val failure = requireNotNull(closeGroup(GroupReply.NO_CALLBACK))
        assertTrue(failure.message.orEmpty().contains("group query timed out"))
    }

    @Test
    fun interruptedCloseStillConfirmsTheGroupWasRemoved() {
        assertNull(closeGroup(GroupReply.ABSENT, interruptBeforeClose = true))
    }

    private fun closeGroup(
        reply: GroupReply,
        replyToRemoval: Boolean = true,
        interruptBeforeClose: Boolean = false,
    ): IOException? {
        val context = RuntimeEnvironment.getApplication()
        val wifiP2p = context.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
        val shadow = shadowOf(wifiP2p) as ReleaseShadow
        shadow.afterRemoval = reply
        shadow.replyToRemoval = replyToRemoval
        val executor = Executors.newSingleThreadExecutor()
        try {
            val failure = executor.submit<IOException?> {
                val manager = WifiP2pGroupManager(context)
                manager.start(timeoutMillis = 2_000)
                if (interruptBeforeClose) Thread.currentThread().interrupt()
                try {
                    manager.close()
                    null
                } catch (error: IOException) {
                    error
                } finally {
                    if (interruptBeforeClose) assertTrue(Thread.interrupted())
                }
            }.get(8, TimeUnit.SECONDS)
            assertEquals(1, shadow.removals)
            assertEquals(1, shadow.releaseQueries)
            return failure
        } finally {
            executor.shutdownNow()
        }
    }

    enum class GroupReply { PRESENT, ABSENT, NO_CALLBACK }

    @Implements(WifiP2pManager::class)
    class ReleaseShadow : ShadowWifiP2pManager() {
        var afterRemoval = GroupReply.PRESENT
        var replyToRemoval = true
        var removals = 0
        var releaseQueries = 0

        @Implementation
        override fun removeGroup(channel: WifiP2pManager.Channel, listener: WifiP2pManager.ActionListener) {
            removals++
            if (replyToRemoval) listener.onFailure(WifiP2pManager.ERROR)
        }

        @Implementation
        override fun requestGroupInfo(channel: WifiP2pManager.Channel, listener: WifiP2pManager.GroupInfoListener) {
            val reply = if (removals == 0) GroupReply.PRESENT else afterRemoval.also { releaseQueries++ }
            when (reply) {
                GroupReply.PRESENT -> {
                    val group = ReflectionHelpers.newInstance(WifiP2pGroup::class.java)
                    shadowOf(group).apply {
                        setIsGroupOwner(true)
                        setNetworkName("DIRECT-test")
                        setPassphrase("test-password")
                    }
                    listener.onGroupInfoAvailable(group)
                }
                GroupReply.ABSENT -> listener.onGroupInfoAvailable(null)
                GroupReply.NO_CALLBACK -> Unit
            }
        }

        @Implementation
        override fun requestConnectionInfo(channel: WifiP2pManager.Channel, listener: WifiP2pManager.ConnectionInfoListener) {
            listener.onConnectionInfoAvailable(WifiP2pInfo().apply {
                groupFormed = true
                groupOwnerAddress = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1))
            })
        }
    }
}
