package com.shilapi.xcertplay.location

internal fun areUsableLocationCoordinates(
    latitudeDegrees: Double,
    longitudeDegrees: Double,
): Boolean =
    latitudeDegrees.isFinite() &&
        latitudeDegrees in -90.0..90.0 &&
        longitudeDegrees.isFinite() &&
        longitudeDegrees in -180.0..180.0 &&
        !(latitudeDegrees == 0.0 && longitudeDegrees == 0.0)

internal fun isUsableLocationAccuracy(accuracyMeters: Double?): Boolean =
    accuracyMeters == null || (accuracyMeters.isFinite() && accuracyMeters > 0.0)
