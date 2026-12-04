package com.geekplay

import android.content.pm.PackageManager
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.protocol.carplay.settings.WirelessMicrophoneEncoding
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
        assertEquals(3, app.productSettingsDefaults.audio.outputs.media)
        assertEquals(10, app.productSettingsDefaults.audio.outputs.navigation.channel)
        assertTrue(app.productSettingsDefaults.audio.outputs.navigation.requestFocus)
        assertTrue(app.protocolSettingsDefaults.require(CarPlaySettings.KEY).hevcEnabled)
        val document = app.settingsStore.load()
        assertEquals(3, document.product.audio.outputs.media)
        assertTrue(document.protocol.require(CarPlaySettings.KEY).hevcEnabled)
        assertEquals(WirelessMicrophoneEncoding.PCM_ONLY,
            document.protocol.require(CarPlaySettings.KEY).wirelessMicrophoneEncoding)
        app.settingsStore.save(document.copy(
            product = document.product.copy(audio = document.product.audio.copy(
                outputs = document.product.audio.outputs.copy(media = 4))),
            protocol = document.protocol.with(CarPlaySettings.KEY,
                document.protocol.require(CarPlaySettings.KEY).copy(
                    hevcEnabled = false,
                    wirelessMicrophoneEncoding = WirelessMicrophoneEncoding.AUTOMATIC)),
        ))
        assertEquals(4, app.settingsStore.load().product.audio.outputs.media)
        assertEquals(3, app.productSettingsDefaults.audio.outputs.media)
        assertFalse(app.settingsStore.load().protocol.require(CarPlaySettings.KEY).hevcEnabled)
        assertTrue(app.protocolSettingsDefaults.require(CarPlaySettings.KEY).hevcEnabled)
        assertEquals(WirelessMicrophoneEncoding.AUTOMATIC,
            app.settingsStore.load().protocol.require(CarPlaySettings.KEY).wirelessMicrophoneEncoding)
        assertEquals(WirelessMicrophoneEncoding.PCM_ONLY,
            app.protocolSettingsDefaults.require(CarPlaySettings.KEY).wirelessMicrophoneEncoding)
    }

    @Test
    fun unrecognizedBuildKeepsTheExistingAndroidCodecDefaults() {
        val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
        assertTrue(app.protocolSettingsDefaults.require(CarPlaySettings.KEY).hevcEnabled)
        assertEquals(WirelessMicrophoneEncoding.AUTOMATIC,
            app.protocolSettingsDefaults.require(CarPlaySettings.KEY).wirelessMicrophoneEncoding)
    }
}
