package com.geekplay

import android.app.Application
import com.geekplay.platform.byd.BydHeadUnitPlatformRegistration
import com.geekplay.platform.gkui.GkuiHeadUnitPlatformRegistration
import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.platform.host.HeadUnitPlatformRouter
import com.geekplay.vehicle.HeadUnitProfiles
import com.geekplay.vehicle.profiles.ShippedHeadUnitProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ShippedHeadUnitRoutingTest {
    private val router = HeadUnitPlatformRouter(
        registrations = listOf(BydHeadUnitPlatformRegistration, GkuiHeadUnitPlatformRegistration),
        profileFor = ShippedHeadUnitProfiles::profileFor,
    )

    @Test
    fun realBydRegistrationUsesTheProductCatalogDisplayProfile() {
        val resolved = router.resolve(
            RuntimeEnvironment.getApplication(),
            HeadUnitBuildIdentity(
                manufacturer = "BYD",
                brand = "BYD",
                model = "Tang DM-i",
                product = "DiLink5.0",
                device = "IVI",
                fingerprint = "BYD-AUTO/IVI/IVI:13/build:user/release-keys",
                display = "DiLink 5.0",
                apiLevel = 33,
            ),
        )

        assertSame(BydHeadUnitPlatformRegistration, resolved.registration)
        assertEquals("byd.tang-2024.dilink-5", resolved.profile.profile.id.value)
    }

    @Test
    fun exactE01ProfileSelectsGkuiWithoutAnOemBluetoothPackagePrecheck() {
        val resolved = router.resolve(
            RuntimeEnvironment.getApplication(),
            HeadUnitBuildIdentity(
                manufacturer = "alps",
                brand = "NEUSOFT",
                model = "E01",
                product = "ge13",
                device = "GE13QJ",
                fingerprint = "NEUSOFT/ge13/GE13QJ:5.1/build",
                display = "test-build",
                apiLevel = 22,
            ),
        )

        assertEquals("geely.e01.ge13.gkui", resolved.profile.profile.id.value)
        assertSame(GkuiHeadUnitPlatformRegistration, resolved.registration)
        assertEquals(10, resolved.profile.profile.audio.navigation.channel)
    }
}
