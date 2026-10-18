package com.geekplay.airplay

import org.junit.Assert.assertEquals
import org.junit.Test

class AirPlayInitialAppearanceTest {
    @Test
    fun everyAdvertisedDisplayStartsWithAutomaticUiAndMapAppearance() {
        val config = AirPlayConfig(
            deviceName = "GeekPlay",
            deviceId = "00:11:22:33:44:55",
            btMac = "00:11:22:33:44:55",
            sourceVersion = "1",
            main = AirPlayDisplayConfig(1_280, 720),
            cluster = AirPlayDisplayConfig(800, 480),
        )

        val displays = AirPlayInfoPlist.build(config)["displays"] as List<*>

        assertEquals(2, displays.size)
        displays.forEach { display ->
            val fields = display as Map<*, *>
            listOf(
                "uiAppearanceMode",
                "uiAppearanceSetting",
                "mapAppearanceMode",
                "mapAppearanceSetting",
            ).forEach { key ->
                assertEquals(key, 0, fields[key])
            }
        }
    }
}
