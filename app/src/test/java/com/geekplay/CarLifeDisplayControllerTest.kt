package com.geekplay

import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeDisplayControllerTest {
    private var settingsOpen = false
    private var activeSessionSize: DisplaySize? = null
    private val changes = mutableListOf<CarLifeDisplayChange>()
    private val controller = CarLifeDisplayController(
        settingsOpen = { settingsOpen },
        activeSessionSize = { activeSessionSize },
        onChanged = changes::add,
    )

    @Test
    fun firstMeasurementPublishesLaunchSizeWithoutRestart() {
        controller.measure(1_280, 720)

        assertEquals(DisplaySize(1_280, 720), controller.size)
        assertFalse(changes.single().shouldRestartSession)
    }

    @Test
    fun orientationChangeRequestsCarLifeRenegotiation() {
        controller.attach(DisplaySize(1_280, 720))
        activeSessionSize = DisplaySize(1_280, 720)

        controller.measure(720, 1_280)

        assertEquals(DisplaySize(720, 1_280), controller.size)
        assertTrue(changes.single().shouldRestartSession)
    }

    @Test
    fun sameOrientationResizeDoesNotRestartActiveSession() {
        controller.attach(DisplaySize(1_920, 1_080))
        activeSessionSize = DisplaySize(1_920, 1_080)

        controller.measure(1_280, 720)

        assertFalse(changes.single().shouldRestartSession)
    }

    @Test
    fun settingsViewportCannotReplaceProjectionSize() {
        controller.attach(DisplaySize(1_280, 720))
        settingsOpen = true

        controller.measure(1_000, 650)

        assertEquals(DisplaySize(1_280, 720), controller.size)
        assertTrue(changes.isEmpty())
    }
}
