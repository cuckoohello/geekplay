package com.geekplay

import android.content.Context
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.SettingsDocument
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.protocol.carplay.settings.CarPlaySettingsRegistration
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
    fun bluetoothModePersistsInTheSharedSchemaAndOlderDocumentsDefaultItOff() {
        val file = File(context.filesDir, "settings.json")
        file.writeText("""{"schemaVersion":4,"product":{},"protocols":{"carplay":{"display_scale_tenths":8}}}""")
        val store = AndroidSettingsStore(context, defaults, listOf(CarPlaySettingsRegistration))
        val previous = store.load()
        assertEquals(false, previous.protocol.require(CarPlaySettings.KEY).carBluetoothAudioEnabled)
        assertEquals(8, previous.protocol.require(CarPlaySettings.KEY).displayScaleTenths)
        val enabled = previous.copy(protocol = previous.protocol.with(
            CarPlaySettings.KEY,
            previous.protocol.require(CarPlaySettings.KEY).copy(carBluetoothAudioEnabled = true),
        ))
        store.save(enabled)
        val raw = JSONObject(file.readText())
        assertEquals(com.geekplay.configuration.SettingsDocumentCodec.CURRENT_VERSION, raw.getInt("schemaVersion"))
        assertTrue(raw.getJSONObject("protocols").getJSONObject("carplay").getBoolean("car_bluetooth_audio_enabled"))
        assertEquals(enabled, AndroidSettingsStore(context, defaults, listOf(CarPlaySettingsRegistration)).load())
    }

    @Test
    fun firstReadUsesDefaultsWithoutWritingAFile() {
        val store = AndroidSettingsStore(context, defaults, listOf(CarPlaySettingsRegistration))
        val file = File(context.filesDir, "settings.json")
        assertEquals(defaults, store.load())
        assertTrue(!file.exists())
        store.save(defaults)
        assertEquals(defaults, store.load())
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
        assertEquals(raw, File(context.filesDir, "settings.before-repair.json").readText())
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
