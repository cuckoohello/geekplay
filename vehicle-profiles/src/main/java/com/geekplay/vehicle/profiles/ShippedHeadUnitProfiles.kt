package com.geekplay.vehicle.profiles

import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.ProductHeadUnitProfileCatalog

/** Product-owned model data, independent of the adapter used to implement each capability. */
object ShippedHeadUnitProfiles {
    val catalog: ProductHeadUnitProfileCatalog
        get() = GeneratedHeadUnitProfileIndex.catalog

    fun profileFor(buildIdentity: HeadUnitBuildIdentity): HeadUnitProfile? =
        GeneratedHeadUnitProfileIndex.profileFor(buildIdentity)
}
