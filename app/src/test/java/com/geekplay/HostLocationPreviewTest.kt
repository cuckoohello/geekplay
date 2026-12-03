package com.geekplay

import android.Manifest
import android.content.Context
import android.location.LocationManager
import android.location.Location
import android.os.Looper
import com.geekplay.application.ProjectionPhase
import com.geekplay.platform.android.location.AndroidVehicleLocationSource
import com.geekplay.ui.host.HostLocationStatus
import com.geekplay.ui.host.HostLocationSharingStatus
import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HostLocationPreviewTest {
    @Test fun providingLocationRequiresAFreshFixAndARecentSuccessfulPhoneWrite() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val native = shadowOf(manager)
        native.setProviderEnabled("gps", true)
        val source = AndroidVehicleLocationSource(app)
        val reporting = LocationSharingState()
        val observer = reporting.newObserver()
        val controller = HostSettingsSupportController(app,
            DaytimeRunningLightCoordinator(null, Executor(Runnable::run), Executor(Runnable::run)),
            ProjectionControllerMaintenanceCoordinator(null, Executor(Runnable::run), Executor(Runnable::run)),
            { ProjectionPhase.IDLE }, source, reporting)
        controller.setLocationPageVisible(true, true)
        controller.locationUiState(true, true)
        native.simulateLocation(Location("gps").apply {
            latitude = 30.0; longitude = 120.0; accuracy = 8f
            time = System.currentTimeMillis(); elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtime() * 1_000_000L
        })
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(HostLocationStatus.LOCATED, controller.locationUiState(true, true).status)
        assertEquals(30.0, controller.locationUiState(true, true).latitudeDegrees!!, 0.0)
        assertEquals(120.0, controller.locationUiState(true, true).longitudeDegrees!!, 0.0)
        assertEquals(HostLocationSharingStatus.WAITING_FOR_PHONE, controller.locationUiState(true, true).sharing)
        observer.onReportingRequested(true)
        assertEquals(HostLocationSharingStatus.WAITING_FOR_FIX, controller.locationUiState(true, true).sharing)
        observer.onLocationSent()
        assertEquals(HostLocationSharingStatus.PROVIDING, controller.locationUiState(true, true).sharing)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(31))
        assertEquals(HostLocationStatus.STALE, controller.locationUiState(true, true).status)
        assertEquals(30.0, controller.locationUiState(true, true).latitudeDegrees!!, 0.0)
        assertEquals(120.0, controller.locationUiState(true, true).longitudeDegrees!!, 0.0)
        assertEquals(HostLocationSharingStatus.WAITING_FOR_FIX, controller.locationUiState(true, true).sharing)
        assertNull(controller.locationUiState(false, true).latitudeDegrees)
        assertNull(controller.locationUiState(false, true).longitudeDegrees)
        controller.close()
    }

    @Test fun pagePreviewReleasesOnBackgroundAndKeepsTheProtocolSubscriptionIndependent() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val native = shadowOf(manager)
        native.setProviderEnabled("gps", true)
        val source = AndroidVehicleLocationSource(app)
        val controller = HostSettingsSupportController(app,
            DaytimeRunningLightCoordinator(null, Executor(Runnable::run), Executor(Runnable::run)),
            ProjectionControllerMaintenanceCoordinator(null, Executor(Runnable::run), Executor(Runnable::run)),
            { ProjectionPhase.IDLE }, source)
        controller.setLocationPageVisible(true, true)
        assertEquals(HostLocationStatus.SEARCHING, controller.locationUiState(true, false).status)
        assertEquals(1, native.getLocationUpdateListeners("gps").size)
        controller.setLocationForeground(false)
        controller.locationUiState(true, false)
        assertTrue(native.getLocationUpdateListeners("gps").isEmpty())
        controller.setLocationForeground(true)
        controller.locationUiState(true, false)
        assertEquals(1, native.getLocationUpdateListeners("gps").size)
        val protocol = source.observe {}!!
        controller.setLocationPageVisible(false, false)
        assertEquals(1, native.getLocationUpdateListeners("gps").size)
        protocol.close()
        assertTrue(native.getLocationUpdateListeners("gps").isEmpty())
        controller.close()
    }
}
