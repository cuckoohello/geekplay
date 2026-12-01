package com.geekplay.protocol.carlife

import android.content.res.Configuration
import com.geekplay.configuration.HostAppearance
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeThemePublisherTest {
    @Test
    fun themeProtocolCanEncodeOnlyDayAndNight() {
        assertEquals(setOf(0, 1), CarLifeThemeState.entries.map { it.protocolValue }.toSet())
        assertArrayEquals(
            byteArrayOf(0x08, 0x00),
            CarLifeProtoCodec.encode(CarLifeThemeChange(CarLifeThemeState.DAY)),
        )
        assertArrayEquals(
            byteArrayOf(0x08, 0x01),
            CarLifeProtoCodec.encode(CarLifeThemeChange(CarLifeThemeState.NIGHT)),
        )
    }

    @Test
    fun automaticAndForcedAppearanceResolveWithoutProtocolValueTwo() {
        assertEquals(
            CarLifeThemeState.DAY,
            resolveCarLifeThemeState(HostAppearance.AUTO, Configuration.UI_MODE_NIGHT_NO),
        )
        assertEquals(
            CarLifeThemeState.NIGHT,
            resolveCarLifeThemeState(HostAppearance.AUTO, Configuration.UI_MODE_NIGHT_YES),
        )
        assertEquals(
            CarLifeThemeState.DAY,
            resolveCarLifeThemeState(HostAppearance.LIGHT, Configuration.UI_MODE_NIGHT_YES),
        )
        assertEquals(
            CarLifeThemeState.NIGHT,
            resolveCarLifeThemeState(HostAppearance.DARK, Configuration.UI_MODE_NIGHT_NO),
        )
    }

    @Test
    fun synchronizerSendsInitialStateAndOnlyEffectiveChanges() {
        val sent = mutableListOf<CarLifeFrame>()
        val synchronizer = CarLifeThemeSynchronizer { frame -> sent += frame; true }

        assertFalse(synchronizer.onStateChanged(CarLifeThemeState.DAY))
        assertTrue(synchronizer.onEstablished(CarLifeThemeState.DAY))
        assertFalse(synchronizer.onStateChanged(CarLifeThemeState.DAY))
        assertTrue(synchronizer.onStateChanged(CarLifeThemeState.NIGHT))
        assertFalse(synchronizer.onStateChanged(CarLifeThemeState.NIGHT))

        assertEquals(2, sent.size)
        assertArrayEquals(byteArrayOf(0x08, 0x00), sent[0].payload)
        assertArrayEquals(byteArrayOf(0x08, 0x01), sent[1].payload)
    }
}
