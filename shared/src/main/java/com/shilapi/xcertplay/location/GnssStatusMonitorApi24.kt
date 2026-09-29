package com.shilapi.xcertplay.location

import android.annotation.TargetApi
import android.location.GnssStatus
import android.location.LocationManager
import android.os.Handler

/** Kept API-24-only so Android 5.1 never needs to load GnssStatus. */
@TargetApi(24)
internal class GnssStatusMonitorApi24(
    private val locationManager: LocationManager,
    private val callbackHandler: Handler,
    private val onEvent: (GpsSatelliteEvent, Int, Int) -> Unit,
) : AutoCloseable {
    private val callback = object : GnssStatus.Callback() {
        override fun onStarted() {
            onEvent(GpsSatelliteEvent.STARTED, 0, 0)
        }

        override fun onStopped() {
            onEvent(GpsSatelliteEvent.STOPPED, 0, 0)
        }

        override fun onFirstFix(ttffMillis: Int) {
            onEvent(GpsSatelliteEvent.FIRST_FIX, 0, 0)
        }

        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var usedInFix = 0
            for (index in 0 until status.satelliteCount) {
                if (status.usedInFix(index)) usedInFix++
            }
            onEvent(
                GpsSatelliteEvent.STATUS_CHANGED,
                status.satelliteCount,
                usedInFix,
            )
        }
    }

    fun start() {
        val registered = try {
            locationManager.registerGnssStatusCallback(callback, callbackHandler)
        } catch (error: SecurityException) {
            throw IllegalStateException("Fine location permission is required for GNSS status", error)
        }
        check(registered) {
            "GNSS satellite status listener was rejected"
        }
    }

    override fun close() {
        locationManager.unregisterGnssStatusCallback(callback)
    }
}
