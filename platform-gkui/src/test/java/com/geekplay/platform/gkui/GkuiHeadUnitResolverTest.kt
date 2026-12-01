package com.geekplay.platform.gkui

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.vehicle.HeadUnitCapability
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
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
class GkuiHeadUnitResolverTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication().applicationContext
        removeEcarxPackage()
    }

    @After
    fun tearDown() {
        removeEcarxPackage()
    }

    @Test
    fun userInstalledPackageFailsTrustedGkuiVerification() {
        installEcarxPackage(flags = 0)

        val resolved = GkuiHeadUnitResolver.verifyAndResolve(
            context,
            buildIdentity(),
        )

        assertTrue(resolved == null)
    }

    @Test
    fun systemPackageAndExactE01IdentitySelectTheRegisteredProfile() {
        listOf(
            ApplicationInfo.FLAG_SYSTEM,
            ApplicationInfo.FLAG_UPDATED_SYSTEM_APP,
        ).forEach { flags ->
            installEcarxPackage(flags)

            val resolved = requireNotNull(
                GkuiHeadUnitResolver.verifyAndResolve(
                    context,
                    buildIdentity(),
                ),
            )

            assertSame(GkuiHeadUnitProfiles.GEELY_E01, resolved.profile)
            assertTrue(resolved.isAvailable(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH))
            assertTrue(
                resolved.declares(HeadUnitCapability.CENTER_CONSOLE_MEDIA_INPUT),
            )
            assertFalse(
                resolved.isAvailable(
                    HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_RECOVERY,
                ),
            )
        }
    }

    @Test
    fun systemPackageCannotClaimAnUnregisteredModel() {
        installEcarxPackage(ApplicationInfo.FLAG_SYSTEM)

        val resolved = GkuiHeadUnitResolver.verifyAndResolve(
            context,
            buildIdentity(
                model = "unknown",
                device = "unknown",
            ),
        )

        assertTrue(resolved == null)
    }

    @Test
    fun exactE01IdentitySelectsModelProfile() {
        val resolved = GkuiHeadUnitResolver.resolve(
            evidence(
                model = "E01",
                device = "GE13QJ",
            ),
        )

        assertSame(GkuiHeadUnitProfiles.GEELY_E01, resolved.profile)
        assertTrue(resolved.declares(HeadUnitCapability.CENTER_CONSOLE_MEDIA_INPUT))
        assertTrue(resolved.profile.vehicleStatus != null)
        assertTrue(
            resolved.declares(HeadUnitCapability.DAYTIME_RUNNING_LIGHT_CONTROL),
        )
        assertTrue(resolved.declares(HeadUnitCapability.OEM_NAVIGATION_MIXING))
    }

    @Test
    fun softApAutomationRequiresPlatformAndIndependentMethodEvidence() {
        val supported = GkuiHeadUnitResolver.resolve(
            evidence(
                softApReflectionAvailable = true,
            ),
        )

        assertTrue(supported.isAvailable(HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL))
        assertTrue(GkuiHeadUnitResolver.hasPrivateSoftApMethods(PrivateWifiManager::class.java))
        assertFalse(
            GkuiHeadUnitResolver.hasPrivateSoftApMethods(IncompleteWifiManager::class.java),
        )
    }

    @Test
    fun navigationMixingRequiresBothTheExactProfileAndWritePermission() {
        val e01WithoutPermission = GkuiHeadUnitResolver.resolve(
            evidence(),
        )
        val supported = GkuiHeadUnitResolver.resolve(
            evidence(
                systemSettingsWritable = true,
            ),
        )

        assertFalse(
            e01WithoutPermission.isAvailable(
                HeadUnitCapability.OEM_NAVIGATION_MIXING,
            ),
        )
        assertTrue(supported.isAvailable(HeadUnitCapability.OEM_NAVIGATION_MIXING))
    }

    @Test
    fun vehicleRpcCapabilitiesRequireTheExactProfileAndLiveService() {
        val e01WithoutRpc = GkuiHeadUnitResolver.resolve(
            evidence(),
        )
        val supported = GkuiHeadUnitResolver.resolve(
            evidence(
                rpcServiceAvailable = true,
            ),
        )

        assertFalse(e01WithoutRpc.isAvailable(HeadUnitCapability.VEHICLE_STATUS))
        assertFalse(
            e01WithoutRpc.isAvailable(
                HeadUnitCapability.DAYTIME_RUNNING_LIGHT_CONTROL,
            ),
        )
        assertTrue(supported.isAvailable(HeadUnitCapability.VEHICLE_STATUS))
        assertTrue(
            supported.isAvailable(
                HeadUnitCapability.DAYTIME_RUNNING_LIGHT_CONTROL,
            ),
        )
    }

    @Test
    fun controllerRecoveryRequiresTheExactProfileAndLiveRootBridge() {
        val unavailable = GkuiHeadUnitResolver.resolve(evidence())
        val supported = GkuiHeadUnitResolver.resolve(
            evidence(extraUtilsServiceAvailable = true),
        )

        assertFalse(
            unavailable.isAvailable(
                HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_RECOVERY,
            ),
        )
        assertTrue(
            supported.isAvailable(
                HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_RECOVERY,
            ),
        )
    }

    private fun evidence(
        model: String = "E01",
        product: String = "ge13",
        device: String = "GE13QJ",
        firmwareDisplay: String = "test-build",
        softApReflectionAvailable: Boolean = false,
        systemSettingsWritable: Boolean = false,
        rpcServiceAvailable: Boolean = false,
        extraUtilsServiceAvailable: Boolean = false,
    ) = GkuiHeadUnitEvidence(
        buildIdentity = buildIdentity(
            model = model,
            product = product,
            device = device,
            display = firmwareDisplay,
        ),
        softApReflectionAvailable = softApReflectionAvailable,
        systemSettingsWritable = systemSettingsWritable,
        rpcServiceAvailable = rpcServiceAvailable,
        extraUtilsServiceAvailable = extraUtilsServiceAvailable,
    )

    private fun buildIdentity(
        model: String = "E01",
        product: String = "ge13",
        device: String = "GE13QJ",
        display: String = "test-build",
    ) = HeadUnitBuildIdentity(
        manufacturer = "alps",
        brand = "NEUSOFT",
        model = model,
        product = product,
        device = device,
        fingerprint = "NEUSOFT/$product/$device:5.1/build",
        display = display,
        apiLevel = 28,
    )

    private fun installEcarxPackage(flags: Int) {
        removeEcarxPackage()
        shadowOf(context.packageManager).installPackage(
            PackageInfo().apply {
                packageName = GkuiHeadUnitResolver.ECARX_BLUETOOTH_PACKAGE
                applicationInfo = ApplicationInfo().apply {
                    packageName = GkuiHeadUnitResolver.ECARX_BLUETOOTH_PACKAGE
                    this.flags = flags
                }
            },
        )
    }

    private fun removeEcarxPackage() {
        shadowOf(context.packageManager)
            .removePackage(GkuiHeadUnitResolver.ECARX_BLUETOOTH_PACKAGE)
    }

    @Suppress("unused")
    private class PrivateWifiManager {
        fun getWifiApState(): Int = 13
        fun getWifiApConfiguration(): Any = Any()
        fun setWifiApEnabled(configuration: Any?, enabled: Boolean): Boolean =
            configuration != null || enabled
    }

    @Suppress("unused")
    private class IncompleteWifiManager {
        fun getWifiApState(): Int = 13
    }
}
