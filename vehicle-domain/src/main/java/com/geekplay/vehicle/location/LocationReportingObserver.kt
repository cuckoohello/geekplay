package com.geekplay.vehicle.location

interface LocationReportingObserver {
    fun onReportingRequested(requested: Boolean)
    fun onLocationSent()
}
