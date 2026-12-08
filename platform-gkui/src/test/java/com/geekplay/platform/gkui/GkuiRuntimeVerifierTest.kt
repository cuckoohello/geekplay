package com.geekplay.platform.gkui

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import com.geekplay.vehicle.HeadUnitRuntimeCapabilities
import com.geekplay.vehicle.HeadUnitProfiles
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import com.geekplay.vehicle.HeadUnitCapability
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GkuiRuntimeVerifierTest {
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
    fun userInstalledBluetoothPackageDoesNotInvalidateTheMatchedProfile() {
        installEcarxPackage(flags = 0)

        val resolved = GkuiRuntimeVerifier.verifyRuntime(
            context,
            e01Profile,
        )

        assertTrue(requireNotNull(resolved).availableCapabilities.contains(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH))
    }

    @Test
    fun missingBluetoothPackageDoesNotInvalidateE01AudioDefaultsOrCapabilities() {
        val evidence = requireNotNull(GkuiRuntimeVerifier.verifyRuntime(context, e01Profile))
        val resolved = ResolvedHeadUnitProfile(e01Profile, HeadUnitRuntimeCapabilities(evidence))
        assertTrue(resolved.isAvailable(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH))
        assertTrue(resolved.isAvailable(HeadUnitCapability.OEM_NAVIGATION_MIXING))
        assertTrue(resolved.profile.audio.navigation.requestFocus)
        assertTrue(resolved.profile.audio.phone.requestFocus)
        assertTrue(resolved.profile.audio.assistant.requestFocus)
    }

    @Test
    fun trustedSystemPackageEnablesTheDeclaredBluetoothCapability() {
        listOf(
            ApplicationInfo.FLAG_SYSTEM,
            ApplicationInfo.FLAG_UPDATED_SYSTEM_APP,
        ).forEach { flags ->
            installEcarxPackage(flags)

            val evidence = requireNotNull(GkuiRuntimeVerifier.verifyRuntime(context, e01Profile))
            val resolved = ResolvedHeadUnitProfile(e01Profile, HeadUnitRuntimeCapabilities(evidence))
            assertTrue(resolved.isAvailable(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH))
            assertTrue(
                resolved.declares(HeadUnitCapability.PLATFORM_MEDIA_INPUT_SOURCE),
            )
            assertFalse(
                resolved.isAvailable(
                    HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_MAINTENANCE,
                ),
            )
        }
    }

    @Test
    fun systemPackageCannotClaimAnUnrelatedProfile() {
        installEcarxPackage(ApplicationInfo.FLAG_SYSTEM)

        val resolved = GkuiRuntimeVerifier.verifyRuntime(
            context,
            HeadUnitProfiles.STANDARD_ANDROID,
        )

        assertTrue(resolved == null)
    }

    @Test
    fun softApAutomationRequiresPlatformAndIndependentMethodEvidence() {
        val supported = resolve(
            evidence(
                softApReflectionAvailable = true,
            ),
        )

        assertTrue(supported.isAvailable(HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL))
        assertTrue(GkuiRuntimeVerifier.hasPrivateSoftApMethods(PrivateWifiManager::class.java))
        assertFalse(
            GkuiRuntimeVerifier.hasPrivateSoftApMethods(IncompleteWifiManager::class.java),
        )
    }

    @Test
    fun navigationMixingIsSelectedByProfileAndActualWritesAreCheckedByTheAdapter() {
        val supported = resolve(evidence())
        assertTrue(supported.isAvailable(HeadUnitCapability.OEM_NAVIGATION_MIXING))
    }

    @Test
    fun vehicleRpcCapabilitiesRequireTheExactProfileAndLiveService() {
        val e01WithoutRpc = resolve(
            evidence(),
        )
        val supported = resolve(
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
        val unavailable = resolve(evidence())
        val supported = resolve(
            evidence(extraUtilsServiceAvailable = true),
        )

        assertFalse(
            unavailable.isAvailable(
                HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_MAINTENANCE,
            ),
        )
        assertTrue(
            supported.isAvailable(
                HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_MAINTENANCE,
            ),
        )
    }

    private fun resolve(evidence: GkuiHeadUnitEvidence): ResolvedHeadUnitProfile =
        ResolvedHeadUnitProfile(
            e01Profile,
            HeadUnitRuntimeCapabilities(GkuiRuntimeVerifier.runtimeEvidence(e01Profile, evidence)),
        )

    private fun evidence(
        softApReflectionAvailable: Boolean = false,
        rpcServiceAvailable: Boolean = false,
        extraUtilsServiceAvailable: Boolean = false,
    ) = GkuiHeadUnitEvidence(
        softApReflectionAvailable = softApReflectionAvailable,
        rpcServiceAvailable = rpcServiceAvailable,
        extraUtilsServiceAvailable = extraUtilsServiceAvailable,
    )

    private fun installEcarxPackage(flags: Int) {
        removeEcarxPackage()
        shadowOf(context.packageManager).installPackage(
            PackageInfo().apply {
                packageName = GkuiRuntimeVerifier.ECARX_BLUETOOTH_PACKAGE
                applicationInfo = ApplicationInfo().apply {
                    packageName = GkuiRuntimeVerifier.ECARX_BLUETOOTH_PACKAGE
                    this.flags = flags
                }
            },
        )
    }

    private fun removeEcarxPackage() {
        shadowOf(context.packageManager)
            .removePackage(GkuiRuntimeVerifier.ECARX_BLUETOOTH_PACKAGE)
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
