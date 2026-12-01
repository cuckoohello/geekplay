package com.geekplay

import android.content.Context
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.SettingsDocument
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.protocol.carplay.settings.CarPlaySettingsRegistration
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.DisplayArea
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23], application = android.app.Application::class)
class AndroidSettingsStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val defaults = SettingsDocument(testProductSettings(), ProtocolSettingsSnapshot.EMPTY.with(CarPlaySettings.KEY, CarPlaySettings()))

    @Test
    fun legacyNamespacesMigrateTogetherAndAreLeftUntouched() {
        val legacy = context.getSharedPreferences("geekplay_v1_product_settings", Context.MODE_PRIVATE)
        legacy.edit().putString("host_ui_id", "xcertplay").putInt("settings_schema_version", 3)
            .putString("host_appearance", "DARK").putBoolean("steering_wheel_mappings_present", true).commit()
        context.getSharedPreferences("geekplay_v1_protocol_settings_carplay", Context.MODE_PRIVATE)
            .edit().putInt("display_scale_tenths", 8).putInt("carplay_settings_schema_version", 1).commit()
        val calibration = mapOf(DisplaySize(1920, 720) to DisplayArea(0, 10, 1920, 700))
        val store = AndroidSettingsStore(context, defaults, listOf(CarPlaySettingsRegistration), migrateLegacy = { document ->
            document.copy(protocol = document.protocol.with(CarPlaySettings.KEY, document.protocol.require(CarPlaySettings.KEY).copy(safeAreas = calibration)))
        })
        val loaded = store.load()
        assertEquals(HostAppearance.DARK, loaded.product.host.appearance)
        assertTrue(loaded.product.steeringWheel.bindings.isEmpty())
        assertEquals(8, loaded.protocol.require(CarPlaySettings.KEY).displayScaleTenths)
        assertEquals(calibration, loaded.protocol.require(CarPlaySettings.KEY).safeAreas)
        assertEquals("xcertplay", legacy.getString("host_ui_id", null))
        assertEquals(loaded, AndroidSettingsStore(context, defaults, listOf(CarPlaySettingsRegistration)).load())
    }

    @Test
    fun incompatibleFieldsAreDroppedWithoutLosingCompatibleValuesAndOriginalIsPreserved() {
        val raw = """{"schemaVersion":9,"product":{"host_appearance":"DARK","display_fps":"bad"},"protocols":{"carplay":{"display_scale_tenths":8}}}"""
        File(context.filesDir, "settings.json").writeText(raw)
        val store = AndroidSettingsStore(context, defaults, listOf(CarPlaySettingsRegistration))
        val loaded = store.load()
        assertEquals(HostAppearance.DARK, loaded.product.host.appearance)
        assertEquals(defaults.product.performance, loaded.product.performance)
        assertEquals(8, loaded.protocol.require(CarPlaySettings.KEY).displayScaleTenths)
        assertEquals(listOf("product.display_fps"), store.discardedPaths)
        assertEquals(raw, File(context.filesDir, "settings.pre-migration.json").readText())
        assertEquals("object", JSONObject(store.schemaJson()).getString("type"))
        assertEquals(loaded, store.load())
    }

    @Test
    fun oversizedDocumentIsPreservedWithoutBlockingStartup() {
        val content = ByteArray(512 * 1_024 + 1) { ' '.code.toByte() }
        File(context.filesDir, "settings.json").writeBytes(content)
        val store = AndroidSettingsStore(context, defaults, listOf(CarPlaySettingsRegistration))
        assertEquals(defaults, store.load())
        val backup = context.filesDir.listFiles()!!.single { it.name.startsWith("settings.oversized-") }
        org.junit.Assert.assertArrayEquals(content, backup.readBytes())
        assertEquals(defaults, store.load())
    }
}
