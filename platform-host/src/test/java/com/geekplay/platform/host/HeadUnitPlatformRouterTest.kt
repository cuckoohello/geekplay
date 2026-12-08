package com.geekplay.platform.host

import android.app.Application
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitIdentity
import com.geekplay.vehicle.HeadUnitManufacturerId
import com.geekplay.vehicle.HeadUnitModelId
import com.geekplay.vehicle.HeadUnitPlatformArchitectureId
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.HeadUnitProfileId
import com.geekplay.vehicle.HeadUnitProfiles
import com.geekplay.vehicle.HeadUnitRuntimeEvidence
import com.geekplay.vehicle.HeadUnitSystemFamilyId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HeadUnitPlatformRouterTest {
    private val application: Application
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun unknownRouteUsesStandardAndroidWithoutInvokingAnyRegistration() {
        val first = FakeRegistration("first", key("first"))
        val second = FakeRegistration("second", key("second"))
        val router = HeadUnitPlatformRouter(listOf(first, second)) { null }

        val resolved = router.resolve(application, build("unknown"))

        assertSame(HeadUnitProfiles.STANDARD_ANDROID, resolved.profile.profile)
        assertNull(resolved.registration)
        assertEquals(0, first.verifyCalls)
        assertEquals(0, second.verifyCalls)
    }

    @Test
    fun indexedRouteInvokesOnlyTheSelectedRegistration() {
        val first = FakeRegistration("first", key("first"))
        val selectedProfile = profile("second")
        val second = FakeRegistration(
            id = "second",
            routeKey = key("second"),
            evidence = HeadUnitRuntimeEvidence(),
        )
        val third = FakeRegistration("third", key("third"))
        val router = HeadUnitPlatformRouter(listOf(first, second, third)) { identity ->
            assertEquals(build("second"), identity)
            selectedProfile
        }

        val resolved = router.resolve(application, build("second"))

        assertSame(selectedProfile, resolved.profile.profile)
        assertSame(selectedProfile, second.verifiedProfile)
        assertSame(second, resolved.registration)
        assertEquals(0, first.verifyCalls)
        assertEquals(1, second.verifyCalls)
        assertEquals(0, third.verifyCalls)
    }

    @Test
    fun failedTrustedVerificationFallsBackWithoutTryingAnotherPlatform() {
        val selected = FakeRegistration("selected", key("selected"))
        val other = FakeRegistration(
            id = "other",
            routeKey = key("other"),
            evidence = HeadUnitRuntimeEvidence(),
        )
        val matched = profile("selected").copy(audio = com.geekplay.vehicle.audio.AudioOutputSettings(
            navigation = com.geekplay.vehicle.audio.AudioOutputRoute(10, true)))
        val router = HeadUnitPlatformRouter(listOf(selected, other)) { matched }

        val resolved = router.resolve(application, build("selected"))

        assertSame(matched, resolved.profile.profile)
        assertNull(resolved.registration)
        assertEquals(emptySet<HeadUnitCapability>(), compileHeadUnitPlatformPlan(resolved.profile, resolved.registration).enabledCapabilities)
        assertEquals(1, selected.verifyCalls)
        assertEquals(0, other.verifyCalls)
    }

    @Test
    fun missingPlatformImplementationPreservesMatchedProfileWithoutEnablingPrivateCapabilities() {
        val matched = profile("unregistered")
        val router = HeadUnitPlatformRouter(emptyList()) { matched }
        val resolved = router.resolve(application, build("unregistered"))
        assertSame(matched, resolved.profile.profile)
        assertNull(resolved.registration)
        assertEquals(emptySet<HeadUnitCapability>(), compileHeadUnitPlatformPlan(resolved.profile, null).enabledCapabilities)
    }

    @Test
    fun knownPlatformWithNoExactVehicleMatchDoesNotProbePrivateCapabilities() {
        val selected = FakeRegistration("selected", key("selected"), HeadUnitRuntimeEvidence())
        val router = HeadUnitPlatformRouter(listOf(selected)) { null }

        val resolved = router.resolve(application, build("selected"))

        assertSame(HeadUnitProfiles.STANDARD_ANDROID, resolved.profile.profile)
        assertNull(resolved.registration)
        assertEquals(0, selected.verifyCalls)
    }

    @Test
    fun duplicateIdsAndRouteKeysAreRejectedAtConstruction() {
        assertThrows(IllegalArgumentException::class.java) {
            HeadUnitPlatformRouter(
                listOf(
                    FakeRegistration("same", key("one")),
                    FakeRegistration("same", key("two")),
                ),
            ) { null }
        }
        assertThrows(IllegalArgumentException::class.java) {
            HeadUnitPlatformRouter(
                listOf(
                    FakeRegistration("one", key("same")),
                    FakeRegistration("two", key("same")),
                ),
            ) { null }
        }
    }

    private class FakeRegistration(
        override val id: String,
        routeKey: HeadUnitPlatformRouteKey,
        private val evidence: HeadUnitRuntimeEvidence? = null,
    ) : HeadUnitPlatformRegistration {
        override val routeKeys: Set<HeadUnitPlatformRouteKey> = setOf(routeKey)
        var verifyCalls: Int = 0
            private set

        var verifiedProfile: HeadUnitProfile? = null
            private set

        override fun verifyRuntime(
            application: Application,
            profile: HeadUnitProfile,
        ): HeadUnitRuntimeEvidence? {
            verifyCalls += 1
            verifiedProfile = profile
            return evidence
        }

        override fun supports(
            profile: HeadUnitProfile,
            capability: HeadUnitCapability,
        ): Boolean = false

        override fun materialize(
            application: Application,
            plan: HeadUnitPlatformPlan,
            maintenanceSupports: com.geekplay.maintenance.ProjectionControllerProtocolSupportCatalog,
        ): HeadUnitPlatformComposition = error("not materialized")
    }

    private fun build(route: String) = HeadUnitBuildIdentity(
        manufacturer = "manufacturer",
        brand = route,
        model = "model",
        product = "product",
        device = "device",
        fingerprint = "$route/product/device:1/build",
        display = "display",
        apiLevel = 28,
    )

    private fun key(route: String): HeadUnitPlatformRouteKey =
        HeadUnitPlatformRouteKey.require(route, route)

    private fun profile(id: String) = HeadUnitProfile(
        id = HeadUnitProfileId(id),
        identity = HeadUnitIdentity(
            manufacturer = HeadUnitManufacturerId(id),
            platformArchitecture = HeadUnitPlatformArchitectureId(id),
            model = HeadUnitModelId(id),
            systemFamily = HeadUnitSystemFamilyId(id),
        ),
    )
}
