package com.geekplay

import android.content.Context
import com.geekplay.configuration.ProductSettingsCodec
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ProtocolId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AndroidProductSettingsStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun currentSchemaWithUnregisteredIdentityResetsAtomically() {
        val defaults = testProductSettings()
        val preferences = context.getSharedPreferences(
            "geekplay_v1_product_settings",
            Context.MODE_PRIVATE,
        )
        val unregistered = defaults.copy(
            projection = ProjectionSettings(
                selectedProtocol = ProtocolId("hicar"),
                selectedMethodByProtocol =
                    defaults.projection.selectedMethodByProtocol +
                        (ProtocolId("hicar") to ConnectionMethodId("wireless")),
            ),
        )
        preferences.edit().clear().apply {
            ProductSettingsCodec.encode(unregistered).forEach { (key, value) ->
                when (value) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is String -> putString(key, value)
                }
            }
        }.commit()
        val store = AndroidProductSettingsStore(
            context = context,
            defaults = defaults,
            accepts = { settings ->
                settings.projection.selectedMethodByProtocol.keys.all {
                    it in setOf(ProtocolId("carplay"), ProtocolId("carlife"))
                }
            },
        )

        assertEquals(defaults, store.load())
        assertEquals(
            ProtocolId("carplay").value,
            preferences.getString(ProductSettingsCodec.KEY_SELECTED_PROTOCOL, null),
        )
    }

    @Test
    fun invalidSettingsCannotBePersisted() {
        val defaults = testProductSettings()
        val store = AndroidProductSettingsStore(
            context = context,
            defaults = defaults,
            accepts = { settings ->
                settings.projection.selectedProtocol != ProtocolId("hicar")
            },
        )
        val invalid = defaults.copy(
            projection = ProjectionSettings(
                selectedProtocol = ProtocolId("hicar"),
                selectedMethodByProtocol =
                    defaults.projection.selectedMethodByProtocol +
                        (ProtocolId("hicar") to ConnectionMethodId("wireless")),
            ),
        )

        assertThrows(IllegalArgumentException::class.java) {
            store.save(invalid)
        }
    }
}
