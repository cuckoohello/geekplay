package com.geekplay.ui.host

data class HostHeadUnitInfo(
    val profileId: String,
    val vehicleManufacturer: String,
    val platform: String,
    val vehicleModel: String,
    val systemFamily: String,
    val buildManufacturer: String,
    val buildBrand: String,
    val buildModel: String,
    val buildProduct: String,
    val buildDevice: String,
    val buildFingerprint: String,
    val buildDisplay: String,
    val androidVersion: String,
    val apiLevel: Int,
    val screenWidth: Int,
    val screenHeight: Int,
    val densityDpi: Int,
    val windowWidth: Int,
    val windowHeight: Int,
)

enum class HostHevcTestStatus { NOT_TESTED, RUNNING, PASSED, FAILED }

enum class HostLocationStatus { DISABLED, PERMISSION_REQUIRED, LOCATION_DISABLED, UNAVAILABLE, SEARCHING, LOCATED, STALE }
enum class HostLocationSharingStatus { DISABLED, NOT_CONNECTED, WAITING_FOR_PHONE, WAITING_FOR_FIX, PROVIDING }
typealias HostLocationProvider = com.geekplay.vehicle.location.VehicleLocationProvider

data class HostLocationUiState(
    val status: HostLocationStatus = HostLocationStatus.DISABLED,
    val provider: HostLocationProvider = HostLocationProvider.UNKNOWN,
    val accuracyMeters: Double? = null,
    val ageSeconds: Long? = null,
    val sharing: HostLocationSharingStatus = HostLocationSharingStatus.DISABLED,
    val sharingSupported: Boolean = true,
    val latitudeDegrees: Double? = null,
    val longitudeDegrees: Double? = null,
)
