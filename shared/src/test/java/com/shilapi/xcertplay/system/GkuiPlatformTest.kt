package com.shilapi.xcertplay.system

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GkuiPlatformTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication().applicationContext
        shadowOf(context.packageManager).removePackage(GkuiPlatform.ECARX_BLUETOOTH_PACKAGE)
    }

    @After
    fun tearDown() {
        shadowOf(context.packageManager).removePackage(GkuiPlatform.ECARX_BLUETOOTH_PACKAGE)
    }

    @Test
    fun missingOrUserInstalledPackageDoesNotIdentifyGkui() {
        ShadowBuild.setProduct("GKUI")
        assertFalse(GkuiPlatform.read(context).isGkui)
        assertFalse(GkuiPlatform.allowsWireless(context))
        assertFalse(HeadUnitCapabilityResolver.read(context).gkuiAssistantAudioFocus)

        installPackage(flags = 0)

        assertFalse(GkuiPlatform.read(context).isGkui)
        assertFalse(GkuiPlatform.allowsWireless(context))
    }

    @Test
    fun systemOrUpdatedSystemPackageIdentifiesGkuiEvenWhenDisabled() {
        listOf(
            ApplicationInfo.FLAG_SYSTEM to true,
            ApplicationInfo.FLAG_UPDATED_SYSTEM_APP to true,
            ApplicationInfo.FLAG_SYSTEM to false,
        ).forEach { (flags, enabled) ->
            installPackage(flags, enabled)

            val evidence = GkuiPlatform.read(context)
            assertTrue(evidence.systemEcarxBluetooth)
            assertTrue(evidence.isGkui)
            assertTrue(GkuiPlatform.allowsWireless(context))
            assertTrue(HeadUnitCapabilityResolver.read(context).gkuiAssistantAudioFocus)
        }
    }

    private fun installPackage(flags: Int, enabled: Boolean = true) {
        shadowOf(context.packageManager).removePackage(GkuiPlatform.ECARX_BLUETOOTH_PACKAGE)
        shadowOf(context.packageManager).installPackage(
            PackageInfo().apply {
                packageName = GkuiPlatform.ECARX_BLUETOOTH_PACKAGE
                applicationInfo = ApplicationInfo().apply {
                    packageName = GkuiPlatform.ECARX_BLUETOOTH_PACKAGE
                    this.flags = flags
                    this.enabled = enabled
                }
            },
        )
    }
}
