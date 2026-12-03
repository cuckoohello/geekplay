package com.geekplay.platform.android.location

import android.location.Location
import android.location.LocationManager
import android.content.Context
import android.Manifest
import android.os.Looper
import org.robolectric.Shadows.shadowOf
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
    fun uiAndProtocolObserversShareOneSubscriptionAndReleaseItAfterTheLastObserver() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val locationManager = shadowOf(manager)
        locationManager.setProviderEnabled("gps", true)
        val source = AndroidVehicleLocationSource(app)
        var first = 0
        var second = 0
        val a = source.observe { first++ }!!
        val b = source.observe { second++ }!!
        assertEquals(1, locationManager.getLocationUpdateListeners("gps").size)
        fun update() {
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(1))
            locationManager.simulateLocation(Location("gps").apply {
                latitude = 30.0; longitude = 120.0; time = System.currentTimeMillis()
                elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtime() * 1_000_000L
            })
            shadowOf(Looper.getMainLooper()).idle()
        }
        update()
        assertEquals(1, first)
        assertEquals(1, second)
        a.close()
        update()
        assertEquals(1, first)
        assertEquals(2, second)
        b.close()
        assertTrue(locationManager.getLocationUpdateListeners("gps").isEmpty())
    }

    @Test
    fun reportsPermissionAndDisabledLocationInsteadOfPretendingToHaveAFix() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val source = AndroidVehicleLocationSource(app)
        assertEquals(AndroidLocationAvailability.PERMISSION_REQUIRED, source.snapshot().availability)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val locationManager = shadowOf(manager)
        manager.allProviders.forEach { locationManager.setProviderEnabled(it, false) }
        assertEquals(AndroidLocationAvailability.LOCATION_DISABLED, source.snapshot().availability)
    }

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
