package com.geekplay

import android.content.pm.PackageManager
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.vehicle.HeadUnitProfiles
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.experimental.LazyApplication
import org.robolectric.annotation.experimental.LazyApplication.LazyLoad
import org.robolectric.shadows.ShadowBuild

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = ProjectionHostApplication::class)
@LazyApplication(LazyLoad.ON)
class E01VideoProfileFallbackTest {
    @Test
    fun e01DefaultsSurviveAMissingBluetoothPackageWithoutOverwritingUserChoices() {
        ShadowBuild.setManufacturer("alps")
        ShadowBuild.setBrand("NEUSOFT")
        ShadowBuild.setModel("E01")
        ShadowBuild.setProduct("ge13")
        ShadowBuild.setDevice("GE13QJ")
        ShadowBuild.setFingerprint("NEUSOFT/ge13/GE13QJ:5.1/build")
        val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
        assertThrows(PackageManager.NameNotFoundException::class.java) {
            app.packageManager.getApplicationInfo("ecarx.bluetooth.service", 0)
        }
        assertEquals("geely.e01.ge13.gkui", app.resolvedHeadUnitProfile.profile.id.value)
        assertEquals(10, app.productSettingsDefaults.audio.outputs.navigation.channel)
        assertTrue(app.productSettingsDefaults.audio.outputs.navigation.requestFocus)
        assertFalse(app.protocolSettingsDefaults.require(CarPlaySettings.KEY).hevcEnabled)
        val document = app.settingsStore.load()
        assertFalse(document.protocol.require(CarPlaySettings.KEY).hevcEnabled)
        app.settingsStore.save(document.copy(protocol = document.protocol.with(CarPlaySettings.KEY,
            document.protocol.require(CarPlaySettings.KEY).copy(hevcEnabled = true))))
        assertTrue(app.settingsStore.load().protocol.require(CarPlaySettings.KEY).hevcEnabled)
        assertFalse(app.protocolSettingsDefaults.require(CarPlaySettings.KEY).hevcEnabled)
    }

    @Test
    fun unrecognizedBuildKeepsTheExistingAndroidCodecDefaults() {
        val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
        assertTrue(app.protocolSettingsDefaults.require(CarPlaySettings.KEY).hevcEnabled)
    }
}
