package com.geekplay.platform.android.location

import android.location.Location
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AndroidVehicleLocationSourceTest {
    @Test
    fun rejectsStaleLastKnownFixesBeforePublishing() {
        val location = Location("gps").apply {
            latitude = 30.0
            longitude = 120.0
            time = System.currentTimeMillis() - 120_000L
        }
        val source = AndroidVehicleLocationSource(RuntimeEnvironment.getApplication())

        assertFalse(source.isFreshLastKnownLocation(location))
    }

    @Test
    fun acceptsFreshLastKnownFixesAndKeepsTheirCoordinates() {
        val location = Location("gps").apply {
            latitude = 30.0
            longitude = 120.0
            time = System.currentTimeMillis() - 1_000L
        }
        val source = AndroidVehicleLocationSource(RuntimeEnvironment.getApplication())

        assertTrue(source.isFreshLastKnownLocation(location))
        val fix = source.run { location.toVehicleLocationFix() }!!

        assertEquals(30.0, fix.latitudeDegrees, 0.0)
        assertEquals(120.0, fix.longitudeDegrees, 0.0)
    }
}
