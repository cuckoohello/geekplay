package com.shilapi.xcertplay.network

import com.shilapi.xcertplay.system.E01RootBridge
import com.shilapi.xcertplay.system.GkuiPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class E01SoftApBandOverrideTest {
    @Before
    fun removeGkuiPackage() {
        shadowOf(RuntimeEnvironment.getApplication().packageManager)
            .removePackage(GkuiPlatform.ECARX_BLUETOOTH_PACKAGE)
    }

    @Test
    fun parseChannelReturnsNullForMissingChannel() {
        assertNull(
            E01SoftApBandOverride.parseChannel(
                """
                ssid=TestNet
                hw_mode=g
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun parseChannelParsesWithinKnownFiveGhzLine() {
        assertEquals(
            36,
            E01SoftApBandOverride.parseChannel(
                """
                ssid=TestNet
                hw_mode=a
                channel=36
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun parseChannelSkipsComments() {
        assertEquals(
            6,
            E01SoftApBandOverride.parseChannel(
                """
                # channel=11
                channel=6
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun applyFiveGhzOnNonGkuiShortCircuitsToSkipped() {
        val override = E01SoftApBandOverride(
            context = RuntimeEnvironment.getApplication(),
            executor = { throw IllegalStateException("executor should not run") },
        )
        val apControl = WifiApConfigurationLookup(RuntimeEnvironment.getApplication())
        assertEquals(E01SoftApBandOverride.BandResult.Skipped, override.applyFiveGhz(apControl))
    }

    @Test
    fun closeOnNonGkuiIsNoOp() {
        val override = E01SoftApBandOverride(
            context = RuntimeEnvironment.getApplication(),
            executor = { throw IllegalStateException("executor should not run") },
        )
        override.close()
    }

    @Test
    fun writePropertyFailureReturnsFailedResult() {
        val gkuiContext = installGkuiPackage()
        val recorded = mutableListOf<String>()
        val executor: (String) -> E01RootBridge.Result = { command ->
            recorded += command
            when {
                command.startsWith("/system/bin/getprop") -> E01RootBridge.Result.Success("")
                command.startsWith("/system/bin/cat") -> E01RootBridge.Result.CommandFailed(1, "no file")
                command.startsWith("/system/bin/setprop") -> E01RootBridge.Result.CommandFailed(1, "")
                else -> throw IllegalStateException("unexpected command: $command")
            }
        }
        val override = E01SoftApBandOverride(context = gkuiContext, executor = executor)
        val apControl = WifiApConfigurationLookup(gkuiContext)
        val result = override.applyFiveGhz(apControl)
        assertEquals(
            E01SoftApBandOverride.BandResult.Failed("setprop wifi.tethering.channel failed"),
            result,
        )
    }

    @Test
    fun disabledApOnlyWritesProperty() {
        val gkuiContext = installGkuiPackage()
        val recorded = mutableListOf<String>()
        val executor: (String) -> E01RootBridge.Result = { command ->
            recorded += command
            when {
                command.startsWith("/system/bin/getprop") -> E01RootBridge.Result.Success("")
                command.startsWith("/system/bin/cat") -> E01RootBridge.Result.CommandFailed(1, "no file")
                command.startsWith("/system/bin/setprop") -> E01RootBridge.Result.Success("")
                else -> throw IllegalStateException("unexpected command: $command")
            }
        }
        val override = E01SoftApBandOverride(context = gkuiContext, executor = executor)
        val apControl = WifiApConfigurationLookup(gkuiContext)
        assertEquals(
            E01SoftApBandOverride.BandResult.AppliedWithoutRestart,
            override.applyFiveGhz(apControl),
        )
        val setprop = recorded.firstOrNull { it.startsWith("/system/bin/setprop") }
        assertEquals(
            "/system/bin/setprop ${E01SoftApBandOverride.PROPERTY_NAME} ${E01SoftApBandOverride.TARGET_CHANNEL_FIVE_GHZ}",
            setprop,
        )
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
