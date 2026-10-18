package com.geekplay.airplay

import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Test

class SafeAreaTest {
    @Test
    fun activityMappingIsScaledIntoNegotiatedDisplaySpace() {
        val mapping = DisplayArea(left = 10, top = 20, right = 1910, bottom = 1060)

        val insets = AirPlaySafeArea.toInsets(
            mapping = mapping,
            activitySize = DisplaySize(1920, 1080),
            displaySize = DisplaySize(960, 540),
        )

        assertEquals(5, insets.left)
        assertEquals(10, insets.top)
        assertEquals(5, insets.right)
        assertEquals(10, insets.bottom)
    }

    @Test
    fun missingMappingResolvesToFullDisplay() {
        val insets = AirPlaySafeArea.toInsets(
            mapping = null,
            activitySize = DisplaySize(1920, 1080),
            displaySize = DisplaySize(576, 324),
        )

        assertEquals(AirPlayInsets(), insets)
    }

    @Test
    fun safeAreaDimensionsAreAlignedToEvenPixelsAfterActivityMapping() {
        val insets = AirPlaySafeArea.toInsets(
            mapping = DisplayArea(left = 0, top = 0, right = 1920, bottom = 975),
            activitySize = DisplaySize(1920, 1080),
            displaySize = DisplaySize(1920, 1080),
        )

        assertEquals(AirPlayInsets(bottom = 104), insets)
    }

    @Test
    fun alreadyEvenSafeAreaDimensionsAreUnchanged() {
        val insets = AirPlaySafeArea.toInsets(
            mapping = DisplayArea(left = 34, top = 75, right = 734, bottom = 725),
            activitySize = DisplaySize(768, 800),
            displaySize = DisplaySize(768, 800),
        )

        assertEquals(AirPlayInsets(top = 75, bottom = 75, left = 34, right = 34), insets)
    }

    @Test
    fun activity978MapsThroughEvenAlignedDisplayDimensions() {
        val native = AirPlayDisplayConfig(widthPixels = 1920, heightPixels = 978)
        val display = CarPlayDisplayScale.apply(native, 7)

        val full = AirPlaySafeArea.toInsets(
            mapping = null,
            activitySize = DisplaySize(1920, 978),
            displaySize = DisplaySize(display.widthPixels, display.heightPixels),
        )
        val custom = AirPlaySafeArea.toInsets(
            mapping = DisplayArea(left = 100, top = 50, right = 1800, bottom = 900),
            activitySize = DisplaySize(1920, 978),
            displaySize = DisplaySize(display.widthPixels, display.heightPixels),
        )

        assertEquals(1344, display.widthPixels)
        assertEquals(686, display.heightPixels)
        assertEquals(AirPlayInsets(), full)
        assertEquals(70, custom.left)
        assertEquals(35, custom.top)
        assertEquals(84, custom.right)
        assertEquals(55, custom.bottom)
    }
}
