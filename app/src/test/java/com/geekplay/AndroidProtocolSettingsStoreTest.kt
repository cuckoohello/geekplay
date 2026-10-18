package com.geekplay

import android.content.Context
import com.geekplay.configuration.ProtocolSettingsDecodeResult
import com.geekplay.configuration.ProtocolSettingsRegistration
import com.geekplay.configuration.ProductIdentity
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsKey
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.projection.ProtocolSettingsValue
import com.geekplay.vehicle.HeadUnitProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class AndroidProtocolSettingsStoreTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearStorage() {
        context.getSharedPreferences(
            "geekplay_v1_protocol_settings_${TestRegistration.protocolId.value}",
            Context.MODE_PRIVATE,
        ).edit().clear().commit()
    }

    @Test
    fun missingSchemaResetsAndWritesOnlyTheOwnerCodecNamespace() {
        val defaults = ProtocolSettingsSnapshot.EMPTY.with(
            TestRegistration.key,
            TestSettings(enabled = true, quality = 4),
        )
        val store = AndroidProtocolSettingsStore(context, listOf(TestRegistration))

        val loaded = store.load(defaults)
        val stored = context.getSharedPreferences(
            "geekplay_v1_protocol_settings_${TestRegistration.protocolId.value}",
            Context.MODE_PRIVATE,
        ).all

        assertEquals(defaults, loaded)
        assertEquals(1, stored["schema"])
        assertEquals(true, stored["enabled"])
        assertEquals(4, stored["quality"])
        assertTrue(stored.keys.none { it.contains(TestRegistration.protocolId.value) })
    }

    @Test
    fun typedSnapshotRoundTripsThroughItsRegisteredCodec() {
        val defaults = ProtocolSettingsSnapshot.EMPTY.with(
            TestRegistration.key,
            TestSettings(),
        )
        val expected = defaults.with(
            TestRegistration.key,
            TestSettings(enabled = true, quality = 8),
        )
        val store = AndroidProtocolSettingsStore(context, listOf(TestRegistration))

        store.save(expected)
        val loaded = store.load(defaults)

        assertEquals(expected, loaded)
        assertEquals(
            TestSettings(enabled = true, quality = 8),
            loaded.require(TestRegistration.key),
        )
    }

    private data class TestSettings(
        val enabled: Boolean = false,
        val quality: Int = 1,
    ) : ProtocolSettingsValue

    private object TestRegistration : ProtocolSettingsRegistration<TestSettings> {
        override val key = ProtocolSettingsKey(
            ProtocolId("test-protocol"),
            TestSettings::class.java,
        )

        override fun freshInstallDefaults(
            profile: HeadUnitProfile,
            productIdentity: ProductIdentity,
        ): TestSettings = TestSettings()

        override fun decode(
            values: Map<String, *>,
            defaults: TestSettings,
        ): ProtocolSettingsDecodeResult<TestSettings> {
            if ((values["schema"] as? Number)?.toInt() != 1) {
                return ProtocolSettingsDecodeResult.Reset(defaults)
            }
            return ProtocolSettingsDecodeResult.Current(
                TestSettings(
                    enabled = values["enabled"] as? Boolean ?: defaults.enabled,
                    quality = (values["quality"] as? Number)?.toInt() ?: defaults.quality,
                ),
            )
        }

        override fun encode(value: TestSettings): Map<String, Any> = mapOf(
            "schema" to 1,
            "enabled" to value.enabled,
            "quality" to value.quality,
        )
    }
}
