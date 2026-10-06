package com.shilapi.xcertplay.carlife

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeUsbTransitionTest {
    private val context
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearMarker() {
        CarLifeUsbTransition.clear(context)
    }

    @Test
    fun markerAllowsOnlyTheShortAoaReenumerationWindow() {
        CarLifeUsbTransition.markExpected(context, nowMillis = 1_000L)

        assertTrue(CarLifeUsbTransition.isExpected(context, nowMillis = 20_000L))
        assertFalse(CarLifeUsbTransition.isExpected(context, nowMillis = 31_001L))
        assertFalse(CarLifeUsbTransition.isExpected(context, nowMillis = 31_002L))
    }

    @Test
    fun clearEndsTheWindowImmediately() {
        CarLifeUsbTransition.markExpected(context, nowMillis = 1_000L)
        CarLifeUsbTransition.clear(context)

        assertFalse(CarLifeUsbTransition.isExpected(context, nowMillis = 1_001L))
    }
}
