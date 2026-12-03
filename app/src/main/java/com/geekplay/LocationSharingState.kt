package com.geekplay

import android.os.SystemClock
import com.geekplay.vehicle.location.LocationReportingObserver

/** Phone requests and completed writes are independent of enabling the user's sharing option. */
internal class LocationSharingState(
    private val elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
) : LocationReportingObserver {
    @Volatile var requested = false
        private set
    @Volatile var lastSentAt: Long? = null
        private set
    private var generation = 0L

    @Synchronized
    fun newObserver(): LocationReportingObserver {
        val owner = ++generation
        requested = false
        lastSentAt = null
        return object : LocationReportingObserver {
            override fun onReportingRequested(requested: Boolean) = synchronized(this@LocationSharingState) {
                if (owner == generation) this@LocationSharingState.onReportingRequested(requested)
            }
            override fun onLocationSent() = synchronized(this@LocationSharingState) {
                if (owner == generation) this@LocationSharingState.onLocationSent()
            }
        }
    }

    override fun onReportingRequested(requested: Boolean) {
        this.requested = requested
        lastSentAt = null
    }

    override fun onLocationSent() { if (requested) lastSentAt = elapsedRealtime() }
}
