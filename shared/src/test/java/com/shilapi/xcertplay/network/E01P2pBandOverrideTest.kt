package com.shilapi.xcertplay.network

import com.shilapi.xcertplay.system.E01RootBridge
import com.shilapi.xcertplay.system.GkuiPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class E01P2pBandOverrideTest {
    @Before
    fun removeGkuiPackage() {
        shadowOf(RuntimeEnvironment.getApplication().packageManager)
            .removePackage(GkuiPlatform.ECARX_BLUETOOTH_PACKAGE)
    }

    @Test
    fun applyFiveGhzOnNonGkuiReturnsFalse() {
        val override = E01P2pBandOverride(
            context = RuntimeEnvironment.getApplication(),
            executor = { throw IllegalStateException("executor should not run") },
        )
        assertFalse(override.applyFiveGhz())
    }

    @Test
    fun closeOnNonGkuiIsNoOp() {
        val override = E01P2pBandOverride(
            context = RuntimeEnvironment.getApplication(),
            executor = { throw IllegalStateException("executor should not run") },
        )
        override.close()
    }

    @Test
    fun applyFiveGhzIssuesThreeExpectedP2pSetCommands() {
        val gkuiContext = installGkuiPackage()
        val recorded = mutableListOf<String>()
        val executor: (String) -> E01RootBridge.Result = { command ->
            recorded += command
            E01RootBridge.Result.Success("OK")
        }
        val override = E01P2pBandOverride(context = gkuiContext, executor = executor)
        assertTrue(override.applyFiveGhz())
        assertEquals(3, recorded.size)
        val prefix = E01P2pBandOverride.WPA_CLI_PREFIX
        assertEquals("$prefix P2P_SET country CN", recorded[0])
        assertEquals("$prefix P2P_SET disallow_freq 2412-2484,5250-6000", recorded[1])
        assertEquals("$prefix P2P_SET listen_channel 1", recorded[2])
    }

    @Test
    fun closeAfterApplyIssuesRevertCommand() {
        val gkuiContext = installGkuiPackage()
        val recorded = mutableListOf<String>()
        val executor: (String) -> E01RootBridge.Result = { command ->
            recorded += command
            E01RootBridge.Result.Success("OK")
        }
        val override = E01P2pBandOverride(context = gkuiContext, executor = executor)
        override.applyFiveGhz()
        recorded.clear()
        override.close()
        assertEquals(1, recorded.size)
        assertEquals(
            "${E01P2pBandOverride.WPA_CLI_PREFIX} ${E01P2pBandOverride.REVERT_COMMAND}",
            recorded.single(),
        )
    }

    @Test
    fun partialFailureStopsCommandChain() {
        val gkuiContext = installGkuiPackage()
        val recorded = mutableListOf<String>()
        val executor: (String) -> E01RootBridge.Result = { command ->
            recorded += command
            if (recorded.size == 2) E01RootBridge.Result.CommandFailed(1, "FAIL")
            else E01RootBridge.Result.Success("OK")
        }
        val override = E01P2pBandOverride(context = gkuiContext, executor = executor)
        assertFalse(override.applyFiveGhz())
        assertEquals(2, recorded.size)
    }

    private fun installGkuiPackage(): android.content.Context {
        val context = RuntimeEnvironment.getApplication()
        val packageInfo = android.content.pm.PackageInfo().apply {
            packageName = GkuiPlatform.ECARX_BLUETOOTH_PACKAGE
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                this.packageName = GkuiPlatform.ECARX_BLUETOOTH_PACKAGE
                flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM
            }
        }
        shadowOf(context.packageManager).installPackage(packageInfo)
        return context
    }
}
