package com.geekplay.location

import com.geekplay.vehicle.location.VehicleLocationFix
import com.geekplay.vehicle.location.VehicleLocationSource
import com.geekplay.vehicle.location.LocationReportingObserver
import java.io.Closeable
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AndroidCarPlayLocationProviderTest {
    @Test fun adaptsOneSharedSubscriptionAndReportsOnlyExplicitPhoneEvents() {
        var starts = 0; var stops = 0; var phoneRequested = false; var sends = 0
        var callback: ((VehicleLocationFix) -> Unit)? = null
        val source = VehicleLocationSource { observer ->
            callback = observer
            starts++
            observer(VehicleLocationFix(30.0, 120.0, null, null, null, 8.0, System.currentTimeMillis(), android.os.SystemClock.elapsedRealtime()))
            Closeable { stops++ }
        }
        val provider = AndroidCarPlayLocationProvider(RuntimeEnvironment.getApplication(), source = source,
            reportingObserver = object : LocationReportingObserver {
                override fun onReportingRequested(requested: Boolean) { phoneRequested = requested }
                override fun onLocationSent() { sends++ }
            })
        assertTrue(provider.start()); assertTrue(provider.start())
        assertEquals(1, starts); assertFalse(phoneRequested)
        assertTrue(provider.latestNmea()!!.contains("GPGGA")); assertEquals(0, sends)
        provider.onReportingRequested(true); provider.onLocationSent()
        assertTrue(phoneRequested); assertEquals(1, sends)
        provider.stop(); provider.stop()
        assertEquals(1, stops); assertFalse(phoneRequested)
        callback!!(VehicleLocationFix(31.0, 121.0, null, null, null, 8.0, System.currentTimeMillis(), android.os.SystemClock.elapsedRealtime()))
        assertNull(provider.latestNmea())
    }
}
